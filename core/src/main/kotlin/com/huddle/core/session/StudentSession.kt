package com.huddle.core.session

import com.huddle.core.model.LocalFile
import com.huddle.core.model.Message
import com.huddle.core.model.MessageKind
import com.huddle.core.model.Role
import com.huddle.core.model.Room
import com.huddle.core.model.Transfer
import com.huddle.core.port.Clock
import com.huddle.core.port.FileVault
import com.huddle.core.port.MessageRepository
import com.huddle.core.port.RoomRepository
import com.huddle.core.port.Transport
import com.huddle.core.port.TransportEvent
import com.huddle.core.port.TransportException
import com.huddle.core.port.TransportProblem
import com.huddle.core.protocol.CloseReason
import com.huddle.core.protocol.Frame
import com.huddle.core.protocol.FrameCodec
import com.huddle.core.protocol.MalformedFrameException
import com.huddle.core.protocol.PROTOCOL_VERSION
import com.huddle.core.protocol.ProofType
import com.huddle.core.protocol.RejectReason
import com.huddle.core.protocol.RoomAdvert
import com.huddle.core.protocol.Secrets
import com.huddle.core.rules.ReconnectPolicy
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

data class NearbyRoom(val endpointId: String, val advert: RoomAdvert)

sealed interface JoinTarget {
    /** Tapped in the nearby list, or reopening a saved room. */
    data class ByRoom(val roomId: String) : JoinTarget
    data class ByCode(val code: String) : JoinTarget
    data class ByQr(val roomId: String, val code: String) : JoinTarget
}

enum class OfflineReason { NOT_FOUND, CONNECTION_LOST, RADIO_PROBLEM }

sealed interface StudentPhase {
    data object Idle : StudentPhase
    data object Searching : StudentPhase
    data object Connecting : StudentPhase

    /** [digits] should match the number on the teacher's phone. */
    data class WaitingForTeacher(val digits: String) : StudentPhase
    data object Connected : StudentPhase
    data class Reconnecting(val attempt: Int) : StudentPhase
    data class Offline(val reason: OfflineReason, val problem: TransportProblem? = null) : StudentPhase
    data class Rejected(val reason: RejectReason) : StudentPhase

    /** The other device claimed to be the room but could not prove it knows the code. */
    data object HostUnverified : StudentPhase
    data class Closed(val reason: CloseReason) : StudentPhase
}

/** The student's side. Talks to one host and never to another student. */
class StudentSession(
    private val deviceId: String,
    private val transport: Transport,
    private val rooms: RoomRepository,
    private val messages: MessageRepository,
    private val files: FileVault,
    private val clock: Clock,
    private val scope: CoroutineScope,
) {
    private class Link(val endpointId: String, val advert: RoomAdvert) {
        var token: ByteArray = ByteArray(0)
        var digits = ""
        var secret: String? = null
    }

    private val lock = Mutex()
    private val events = Channel<TransportEvent>(Channel.UNLIMITED)
    private var loop: Job? = null
    private var timer: Job? = null
    private var timerId = 0L
    private var expiry: Job? = null

    private var target: JoinTarget? = null
    private var name = ""
    private var link: Link? = null
    private var attempt = 0
    private var wasConnected = false
    private val excluded = mutableSetOf<String>()

    private val messengerFlow = MutableStateFlow<Messenger?>(null)
    private val _phase = MutableStateFlow<StudentPhase>(StudentPhase.Idle)
    val phase: StateFlow<StudentPhase> = _phase.asStateFlow()
    private val _room = MutableStateFlow<Room?>(null)
    val room: StateFlow<Room?> = _room.asStateFlow()
    private val _nearby = MutableStateFlow<List<NearbyRoom>>(emptyList())
    val nearby: StateFlow<List<NearbyRoom>> = _nearby.asStateFlow()
    private val _browseProblem = MutableStateFlow<TransportProblem?>(null)
    val browseProblem: StateFlow<TransportProblem?> = _browseProblem.asStateFlow()

    @OptIn(ExperimentalCoroutinesApi::class)
    val transfers: Flow<Map<Long, Transfer>> = messengerFlow.flatMapLatest { it?.transfers ?: flowOf(emptyMap()) }

    /** Shows rooms in range without joining any. */
    suspend fun browse() = lock.withLock {
        open()
        transport.stopDiscovery()
        _nearby.value = emptyList()
        _phase.value = StudentPhase.Idle
        try {
            transport.startDiscovery()
            _browseProblem.value = null
        } catch (e: TransportException) {
            _browseProblem.value = e.problem
        }
    }

    suspend fun join(target: JoinTarget, name: String) = lock.withLock {
        open()
        dropLink()
        this.target = target
        this.name = name
        attempt = 0
        wasConnected = false
        excluded.clear()
        // Rooms found while browsing are still valid, so a tap connects straight away.
        search(fresh = false)
    }

    /** Opens a saved room so messages can be queued, then tries to reconnect. */
    suspend fun resume(room: Room) {
        lock.withLock { adopt(room) }
        join(JoinTarget.ByRoom(room.id), room.selfName)
    }

    /** The Retry button. */
    suspend fun retryConnection() = lock.withLock {
        val room = _room.value
        if (target == null || _phase.value is StudentPhase.Closed) return@withLock
        dropLink()
        attempt = 0
        if (room != null) target = JoinTarget.ByRoom(room.id)
        search(fresh = true)
    }

    suspend fun send(text: String, anonymous: Boolean, file: LocalFile? = null): Message? = lock.withLock {
        val room = _room.value?.takeIf { it.isLive(clock.now()) } ?: return@withLock null
        val messenger = messengerFlow.value ?: return@withLock null
        val message = messenger.compose(
            MessageKind.STUDENT_MESSAGE, deviceId, room.selfName, text, anonymous, file,
        ) ?: return@withLock null
        messages.addDelivery(message.id, HOST_ID)
        connectedLink()?.let { messenger.push(message, it.endpointId, HOST_ID) }
        message
    }

    suspend fun retryMessage(messageId: String) = lock.withLock {
        messengerFlow.value?.retry(messageId) { connectedLink()?.endpointId }
        Unit
    }

    /** Leaves politely. The room stays in history and can be reopened. */
    suspend fun leave() {
        val endpointId = lock.withLock { link?.endpointId.also { if (it != null) send(it, Frame.Leave) } }
        if (endpointId != null) delay(HostSession.GOODBYE_MS)
        lock.withLock {
            dropLink()
            shutDown()
            _phase.value = StudentPhase.Idle
        }
    }

    private fun open() {
        transport.setListener { events.trySend(it) }
        if (loop?.isActive != true) {
            loop = scope.launch { for (event in events) lock.withLock { handle(event) } }
        }
    }

    private fun shutDown() {
        transport.setListener(null)
        transport.stopAll()
        cancelTimer()
        expiry?.cancel()
        loop?.cancel()
        _nearby.value = emptyList()
    }

    private suspend fun search(fresh: Boolean) {
        if (fresh) {
            transport.stopDiscovery()
            _nearby.value = emptyList()
        }
        _phase.value = if (wasConnected) StudentPhase.Reconnecting(attempt.coerceAtLeast(1)) else StudentPhase.Searching
        try {
            transport.startDiscovery()
        } catch (e: TransportException) {
            transport.stopDiscovery()
            _phase.value = StudentPhase.Offline(OfflineReason.RADIO_PROBLEM, e.problem)
            return
        }
        startTimer(SEARCH_MS) {
            transport.stopDiscovery()
            if (wasConnected) backOff() else _phase.value = StudentPhase.Offline(OfflineReason.NOT_FOUND)
        }
        connectIfMatched()
    }

    private fun matches(advert: RoomAdvert): Boolean {
        if (advert.roomId in excluded) return false
        return when (val wanted = target) {
            is JoinTarget.ByRoom -> advert.roomId == wanted.roomId
            is JoinTarget.ByQr -> advert.roomId == wanted.roomId
            is JoinTarget.ByCode -> advert.couldMatch(wanted.code)
            null -> false
        }
    }

    private suspend fun connectIfMatched(): Boolean {
        if (link != null) return true
        val phase = _phase.value
        if (phase !is StudentPhase.Searching && phase !is StudentPhase.Reconnecting) return false
        val found = _nearby.value.firstOrNull { matches(it.advert) } ?: return false
        link = Link(found.endpointId, found.advert)
        transport.stopDiscovery()
        if (!wasConnected) _phase.value = StudentPhase.Connecting
        startTimer(CONNECT_MS) { connectionFailed() }
        try {
            transport.connect(found.endpointId)
        } catch (e: TransportException) {
            connectionFailed()
        }
        return true
    }

    private suspend fun connectionFailed() {
        dropLink()
        backOff()
    }

    private suspend fun backOff() {
        attempt++
        val wait = ReconnectPolicy.delayBefore(attempt)
        if (wait == null) {
            cancelTimer()
            _phase.value = StudentPhase.Offline(OfflineReason.CONNECTION_LOST)
            return
        }
        _phase.value = if (wasConnected) StudentPhase.Reconnecting(attempt) else StudentPhase.Searching
        startTimer(wait) { search(fresh = true) }
    }

    private suspend fun handle(event: TransportEvent) {
        val current = link
        when (event) {
            is TransportEvent.RoomFound -> {
                val advert = RoomAdvert.parse(event.info) ?: return
                _nearby.update { list ->
                    // A host that restarted shows up under a new endpoint. Keep only the latest.
                    list.filter { it.endpointId != event.endpointId && it.advert.roomId != advert.roomId } +
                        NearbyRoom(event.endpointId, advert)
                }
                connectIfMatched()
            }
            is TransportEvent.RoomLost ->
                _nearby.update { list -> list.filter { it.endpointId != event.endpointId } }
            is TransportEvent.Connected -> if (event.endpointId == current?.endpointId) introduce(current, event)
            is TransportEvent.ConnectFailed -> if (event.endpointId == current?.endpointId) connectionFailed()
            is TransportEvent.Disconnected -> if (event.endpointId == current?.endpointId) connectionFailed()
            is TransportEvent.BytesReceived -> if (event.endpointId == current?.endpointId) {
                val frame = try {
                    FrameCodec.decode(event.bytes)
                } catch (e: MalformedFrameException) {
                    return
                }
                handle(current, frame)
            }
            is TransportEvent.FileReceived ->
                if (event.endpointId == connectedLink()?.endpointId) {
                    messengerFlow.value?.onFile(event)
                } else {
                    event.file.discard()
                }
            is TransportEvent.Progress ->
                if (event.endpointId == connectedLink()?.endpointId) messengerFlow.value?.onProgress(event, HOST_ID)
        }
    }

    /** Name and identity go over the encrypted connection only, never in the broadcast. */
    private suspend fun introduce(link: Link, event: TransportEvent.Connected) {
        link.token = event.token
        link.digits = event.digits
        val saved = rooms.find(link.advert.roomId)?.takeIf { it.role == Role.STUDENT }
        val resumeToken = saved?.resumeToken
        val code = when (val wanted = target) {
            is JoinTarget.ByCode -> wanted.code
            is JoinTarget.ByQr -> wanted.code
            else -> saved?.code
        }
        val type = when {
            resumeToken != null -> ProofType.RESUME
            code != null -> ProofType.CODE
            else -> ProofType.NONE
        }
        val secret = resumeToken ?: code
        link.secret = secret
        send(
            link.endpointId,
            Frame.JoinRequest(
                version = PROTOCOL_VERSION,
                deviceId = deviceId,
                name = name,
                proofType = type,
                proof = secret?.let { Secrets.proof(it, Secrets.SIDE_STUDENT, link.token) } ?: ByteArray(0),
            ),
        )
        startTimer(REPLY_MS) { connectionFailed() }
    }

    private suspend fun handle(link: Link, frame: Frame) {
        when (frame) {
            Frame.JoinPending -> if (_phase.value != StudentPhase.Connected) {
                cancelTimer()
                _phase.value = StudentPhase.WaitingForTeacher(link.digits)
            }
            is Frame.JoinAccepted -> if (_phase.value != StudentPhase.Connected) onAccepted(link, frame)
            is Frame.JoinRejected -> if (_phase.value != StudentPhase.Connected) onRejected(link, frame.reason)
            is Frame.Chat -> if (_phase.value == StudentPhase.Connected) {
                messengerFlow.value?.onChat(
                    frame, link.endpointId, HOST_ID, _room.value?.hostName.orEmpty(), MessageKind.ANNOUNCEMENT,
                )
            }
            is Frame.Ack -> messengerFlow.value?.onAck(frame.messageId, HOST_ID)
            is Frame.Nack -> messengerFlow.value?.onNack(frame.messageId, HOST_ID)
            is Frame.RoomClosed -> onClosed(frame.reason)
            is Frame.JoinRequest, Frame.Leave -> Unit
        }
    }

    private suspend fun onAccepted(link: Link, frame: Frame.JoinAccepted) {
        val secret = link.secret
        val genuine = frame.roomId == link.advert.roomId && (
            secret == null ||
                Secrets.matches(Secrets.proof(secret, Secrets.SIDE_HOST, link.token), frame.hostProof)
            )
        if (!genuine) {
            stop(StudentPhase.HostUnverified)
            return
        }
        val now = clock.now()
        val saved = rooms.find(frame.roomId)
        val room = Room(
            id = frame.roomId,
            name = frame.roomName,
            hostName = frame.hostName,
            role = Role.STUDENT,
            code = when (val wanted = target) {
                is JoinTarget.ByCode -> wanted.code
                is JoinTarget.ByQr -> wanted.code
                else -> saved?.code
            },
            selfName = frame.assignedName,
            resumeToken = frame.resumeToken,
            createdAt = saved?.createdAt ?: now,
            // Sent as time remaining, so a wrong clock on this phone does not matter.
            expiresAt = now + frame.remainingMs.coerceIn(0, MAX_SESSION_MS),
        )
        rooms.save(room)
        adopt(room)
        cancelTimer()
        attempt = 0
        wasConnected = true
        _phase.value = StudentPhase.Connected
        messengerFlow.value?.flush(link.endpointId, HOST_ID)
    }

    private suspend fun onRejected(link: Link, reason: RejectReason) {
        val roomId = link.advert.roomId
        dropLink()
        if (reason == RejectReason.RESUME_INVALID) {
            // The host no longer knows this token. Ask again as a normal join.
            rooms.find(roomId)?.let { rooms.save(it.copy(resumeToken = null)) }
            search(fresh = true)
            return
        }
        if (reason == RejectReason.BAD_CODE && target is JoinTarget.ByCode) {
            // The one-byte hint can match the wrong room. Try the next candidate, if any.
            excluded += roomId
            _phase.value = StudentPhase.Searching
            if (connectIfMatched()) return
        }
        stop(StudentPhase.Rejected(reason))
    }

    private suspend fun onClosed(reason: CloseReason) {
        _room.value?.let { room ->
            val now = clock.now()
            if (reason != CloseReason.REMOVED) rooms.markEnded(room.id, now)
            _room.value = room.copy(endedAt = now)
        }
        stop(StudentPhase.Closed(reason))
    }

    private suspend fun stop(phase: StudentPhase) {
        dropLink()
        cancelTimer()
        expiry?.cancel()
        transport.stopDiscovery()
        _phase.value = phase
    }

    private fun adopt(room: Room) {
        if (_room.value?.id != room.id) {
            messengerFlow.value = Messenger(room.id, transport, messages, files, clock, scope, lock)
        }
        _room.value = room
        expiry?.cancel()
        expiry = scope.launch {
            delay((room.expiresAt - clock.now()).coerceAtLeast(0))
            // Launched separately, because stop() cancels this job.
            scope.launch { lock.withLock { if (_room.value?.id == room.id) onClosed(CloseReason.EXPIRED) } }
        }
    }

    private suspend fun dropLink() {
        val old = link ?: return
        link = null
        messengerFlow.value?.onEndpointGone(old.endpointId)
        transport.disconnect(old.endpointId)
    }

    private fun connectedLink(): Link? = link.takeIf { _phase.value == StudentPhase.Connected }

    private fun startTimer(ms: Long, action: suspend () -> Unit) {
        cancelTimer()
        val id = timerId
        timer = scope.launch {
            delay(ms)
            // The action may start another timer, so it must not run inside this job. The id check
            // drops an action that was overtaken by an event while it waited for the lock.
            scope.launch { lock.withLock { if (timerId == id) action() } }
        }
    }

    private fun cancelTimer() {
        timer?.cancel()
        timerId++
    }

    private suspend fun send(endpointId: String, frame: Frame) {
        try {
            transport.sendBytes(endpointId, FrameCodec.encode(frame))
        } catch (e: TransportException) {
            // A Disconnected event or the reply timer handles it.
        }
    }

    companion object {
        const val HOST_ID = "host"
        const val SEARCH_MS = 25_000L
        const val CONNECT_MS = 30_000L
        const val REPLY_MS = 15_000L
        const val MAX_SESSION_MS = 24L * 60 * 60 * 1000
    }
}
