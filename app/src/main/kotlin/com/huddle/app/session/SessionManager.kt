package com.huddle.app.session

import com.huddle.app.data.LocalMembers
import com.huddle.app.data.LocalMessages
import com.huddle.app.data.LocalRooms
import com.huddle.app.data.settings.SettingsStore
import com.huddle.core.model.LocalFile
import com.huddle.core.model.Message
import com.huddle.core.model.Role
import com.huddle.core.model.Room
import com.huddle.core.model.Transfer
import com.huddle.core.port.Clock
import com.huddle.core.port.FileVault
import com.huddle.core.port.Transport
import com.huddle.core.protocol.RoomCode
import com.huddle.core.session.HostSession
import com.huddle.core.session.HostState
import com.huddle.core.session.StudentPhase
import com.huddle.core.session.StudentSession
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

sealed interface ActiveSession {
    data class Hosting(val session: HostSession) : ActiveSession
    data class Studying(val session: StudentSession) : ActiveSession
}

/** Holds the one live session. It outlives screens and view models, so rotation never drops a room. */
@OptIn(ExperimentalCoroutinesApi::class)
class SessionManager(
    private val transport: Transport,
    private val rooms: LocalRooms,
    private val members: LocalMembers,
    private val messages: LocalMessages,
    private val files: FileVault,
    private val settings: SettingsStore,
    private val clock: Clock,
    private val scope: CoroutineScope,
) {
    private val lock = Mutex()
    private val _active = MutableStateFlow<ActiveSession?>(null)
    val active: StateFlow<ActiveSession?> = _active.asStateFlow()

    private val autoApprove: StateFlow<Boolean> =
        settings.settings.map { it.autoApproveWithCode }.stateIn(scope, SharingStarted.Eagerly, false)

    /** The room that is live on this phone right now, if any. */
    val liveRoom: Flow<Room?> = _active.flatMapLatest { active ->
        when (active) {
            is ActiveSession.Hosting ->
                active.session.state.map { if (it.closed == null) active.session.room else null }
            is ActiveSession.Studying -> combine(active.session.phase, active.session.room) { phase, room ->
                room.takeIf { phase is StudentPhase.Connected || phase is StudentPhase.Reconnecting }
            }
            null -> flowOf(null)
        }
    }.distinctUntilChanged()

    /**
     * The room that needs the foreground service. Hosting counts only while broadcasting, because
     * that proves the Bluetooth permissions Android requires for this service type are granted.
     */
    val roomNeedingService: Flow<Room?> = _active.flatMapLatest { active ->
        if (active is ActiveSession.Hosting) {
            active.session.state.map { if (it.broadcasting) active.session.room else null }
        } else {
            liveRoom
        }
    }.distinctUntilChanged()

    fun hostState(roomId: String): Flow<HostState?> = _active.flatMapLatest { active ->
        if (active is ActiveSession.Hosting && active.session.room.id == roomId) active.session.state else flowOf(null)
    }

    fun studentPhase(roomId: String): Flow<StudentPhase?> = _active.flatMapLatest { active ->
        if (active is ActiveSession.Studying) {
            combine(active.session.phase, active.session.room) { phase, room -> phase.takeIf { room?.id == roomId } }
        } else {
            flowOf(null)
        }
    }

    val transfers: Flow<Collection<Transfer>> = _active.flatMapLatest { active ->
        when (active) {
            is ActiveSession.Hosting -> active.session.transfers
            is ActiveSession.Studying -> active.session.transfers
            null -> flowOf(emptyMap())
        }
    }.map { it.values }

    suspend fun createRoom(name: String, hostName: String): Room = lock.withLock {
        closeCurrent()
        val now = clock.now()
        val hours = settings.settings.first().sessionHours
        val room = Room(
            id = RoomCode.generateRoomId(),
            name = name,
            hostName = hostName,
            role = Role.HOST,
            code = RoomCode.generate(),
            selfName = hostName,
            resumeToken = null,
            createdAt = now,
            expiresAt = now + hours * 60L * 60 * 1000,
        )
        rooms.save(room)
        host(room)
        room
    }

    /** Opens a saved room and brings it back live when it still can be. */
    suspend fun open(roomId: String) = lock.withLock {
        val room = rooms.find(roomId) ?: return@withLock
        if (!room.isLive(clock.now()) || isActive(roomId)) return@withLock
        closeCurrent()
        when (room.role) {
            Role.HOST -> host(room)
            Role.STUDENT -> {
                val session = newStudentSession()
                _active.value = ActiveSession.Studying(session)
                session.resume(room)
            }
        }
    }

    /** A session for the join screen. Replaces whatever was live. */
    suspend fun startJoining(): StudentSession = lock.withLock {
        closeCurrent()
        newStudentSession().also { _active.value = ActiveSession.Studying(it) }
    }

    /** Teacher: ends the room for everyone. Student: leaves it. */
    suspend fun finish() = lock.withLock {
        when (val current = _active.value) {
            is ActiveSession.Hosting -> current.session.close()
            is ActiveSession.Studying -> current.session.leave()
            null -> Unit
        }
        _active.value = null
    }

    /** Called when the join screen closes. Does nothing if [session] made it into a room. */
    suspend fun abandon(session: StudentSession) = lock.withLock {
        val current = _active.value
        if (current is ActiveSession.Studying && current.session === session && session.room.value == null) {
            session.leave()
            _active.value = null
        }
    }

    /** Picks up where things stopped, once Bluetooth, Location or a permission is back. */
    suspend fun recover() {
        when (val current = _active.value) {
            is ActiveSession.Hosting -> current.session.broadcast()
            is ActiveSession.Studying -> when (current.session.phase.value) {
                StudentPhase.Idle -> current.session.browse()
                is StudentPhase.Offline -> current.session.retryConnection()
                else -> Unit
            }
            null -> Unit
        }
    }

    suspend fun retryConnection() {
        when (val current = _active.value) {
            is ActiveSession.Hosting -> current.session.broadcast()
            is ActiveSession.Studying -> current.session.retryConnection()
            null -> Unit
        }
    }

    suspend fun send(roomId: String, text: String, anonymous: Boolean, file: LocalFile?): Message? {
        if (!isActive(roomId)) return null
        return when (val current = _active.value) {
            is ActiveSession.Hosting -> current.session.announce(text, file)
            is ActiveSession.Studying -> current.session.send(text, anonymous, file)
            null -> null
        }
    }

    suspend fun retryMessage(messageId: String) {
        when (val current = _active.value) {
            is ActiveSession.Hosting -> current.session.retry(messageId)
            is ActiveSession.Studying -> current.session.retryMessage(messageId)
            null -> Unit
        }
    }

    /** Runs only while this phone is hosting [roomId]. */
    suspend fun asHost(roomId: String, action: suspend HostSession.() -> Unit) {
        val current = _active.value as? ActiveSession.Hosting ?: return
        if (current.session.room.id == roomId) current.session.action()
    }

    private fun isActive(roomId: String): Boolean = when (val current = _active.value) {
        is ActiveSession.Hosting -> current.session.room.id == roomId && current.session.state.value.closed == null
        // A closed session must not block a fresh try, for example after the teacher allows someone back.
        is ActiveSession.Studying ->
            current.session.room.value?.id == roomId && current.session.phase.value !is StudentPhase.Closed
        null -> false
    }

    private suspend fun host(room: Room) {
        val session = HostSession(
            room, settings.deviceId(), transport, rooms, members, messages, files, clock, scope,
        ) { autoApprove.value }
        _active.value = ActiveSession.Hosting(session)
        session.start()
    }

    private suspend fun newStudentSession() =
        StudentSession(settings.deviceId(), transport, rooms, messages, files, clock, scope)

    /** Hosted rooms are paused, not ended, so they can be reopened from Home. */
    private suspend fun closeCurrent() {
        when (val current = _active.value) {
            is ActiveSession.Hosting -> if (current.session.state.value.closed == null) current.session.pause()
            is ActiveSession.Studying -> current.session.leave()
            null -> Unit
        }
        _active.value = null
    }
}
