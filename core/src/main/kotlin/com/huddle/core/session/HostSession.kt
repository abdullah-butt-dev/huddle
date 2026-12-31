package com.huddle.core.session

import com.huddle.core.model.LocalFile
import com.huddle.core.model.Member
import com.huddle.core.model.MemberState
import com.huddle.core.model.Message
import com.huddle.core.model.MessageKind
import com.huddle.core.model.Presence
import com.huddle.core.model.Room
import com.huddle.core.model.Transfer
import com.huddle.core.port.Clock
import com.huddle.core.port.FileVault
import com.huddle.core.port.MemberRepository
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
import com.huddle.core.protocol.RejectReason
import com.huddle.core.protocol.RoomAdvert
import com.huddle.core.protocol.Secrets
import com.huddle.core.rules.JoinDecision
import com.huddle.core.rules.JoinPolicy
import com.huddle.core.rules.Validation
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

data class JoinAsk(
    val endpointId: String,
    val deviceId: String,
    val name: String,
    /** Short number shown on both phones, so the teacher can confirm who is asking. */
    val digits: String,
    /** True when the student proved they have the room code. */
    val hasCode: Boolean,
)

data class HostState(
    val broadcasting: Boolean = false,
    val problem: TransportProblem? = null,
    val asks: List<JoinAsk> = emptyList(),
    val connectedIds: Set<String> = emptySet(),
    val closed: CloseReason? = null,
)

/** The teacher's side of a live room. The hub of the star. */
class HostSession(
    val room: Room,
    private val hostId: String,
    private val transport: Transport,
    private val rooms: RoomRepository,
    private val members: MemberRepository,
    private val messages: MessageRepository,
    files: FileVault,
    private val clock: Clock,
    private val scope: CoroutineScope,
    private val autoApproveWithCode: () -> Boolean,
) {
    private enum class Stage { NEW, WAITING, MEMBER }

    private class Peer(val endpointId: String, val token: ByteArray, val digits: String) {
        var stage = Stage.NEW
        var deviceId = ""
        var name = ""
        var secret: String? = null
    }

    private val lock = Mutex()
    private val events = Channel<TransportEvent>(Channel.UNLIMITED)
    private val messenger = Messenger(room.id, transport, messages, files, clock, scope, lock)
    private val peers = linkedMapOf<String, Peer>()
    private val jobs = mutableListOf<Job>()

    private val _state = MutableStateFlow(HostState())
    val state: StateFlow<HostState> = _state.asStateFlow()
    val transfers: StateFlow<Map<Long, Transfer>> get() = messenger.transfers

    suspend fun start() {
        transport.setListener { events.trySend(it) }
        jobs += scope.launch { for (event in events) lock.withLock { handle(event) } }
        jobs += scope.launch {
            delay((room.expiresAt - clock.now()).coerceAtLeast(0))
            // Launched separately, because close() cancels this job.
            scope.launch { close(CloseReason.EXPIRED) }
        }
        broadcast()
    }

    /** Also used to retry after a permission or Bluetooth problem is fixed. */
    suspend fun broadcast() = lock.withLock {
        if (_state.value.closed != null) return@withLock
        transport.stopAdvertising()
        try {
            transport.startAdvertising(
                RoomAdvert.of(room.id, room.code.orEmpty(), room.name, room.hostName).encode(),
            )
            _state.update { it.copy(broadcasting = true, problem = null) }
        } catch (e: TransportException) {
            _state.update { it.copy(broadcasting = false, problem = e.problem) }
        }
    }

    suspend fun approve(endpointId: String) = lock.withLock {
        val peer = peers[endpointId]?.takeIf { it.stage == Stage.WAITING } ?: return@withLock
        admit(peer)
    }

    suspend fun decline(endpointId: String) = lock.withLock {
        val peer = peers[endpointId]?.takeIf { it.stage == Stage.WAITING } ?: return@withLock
        reject(peer, RejectReason.DECLINED)
    }

    suspend fun remove(deviceId: String) = lock.withLock {
        val member = members.find(room.id, deviceId) ?: return@withLock
        members.save(member.copy(state = MemberState.REMOVED, lastSeenAt = clock.now()))
        val peer = memberPeer(deviceId) ?: return@withLock
        send(peer.endpointId, Frame.RoomClosed(CloseReason.REMOVED))
        forget(peer)
        disconnectSoon(peer.endpointId)
    }

    suspend fun allowBack(deviceId: String) = lock.withLock {
        members.find(room.id, deviceId)?.let { members.save(it.copy(state = MemberState.APPROVED)) }
        Unit
    }

    /** Goes to every approved student. Anyone offline gets it when they reconnect. */
    suspend fun announce(text: String, file: LocalFile? = null): Message? = lock.withLock {
        if (_state.value.closed != null) return@withLock null
        val message = messenger.compose(
            MessageKind.ANNOUNCEMENT, hostId, room.hostName, text, anonymous = false, file = file,
        ) ?: return@withLock null
        members.all(room.id).filter { it.state == MemberState.APPROVED }.forEach { member ->
            messages.addDelivery(message.id, member.deviceId)
            memberPeer(member.deviceId)?.let { messenger.push(message, it.endpointId, member.deviceId) }
        }
        message
    }

    suspend fun retry(messageId: String) = lock.withLock {
        messenger.retry(messageId) { memberPeer(it)?.endpointId }
    }

    /** Ends the room for everyone. It cannot be reopened. */
    suspend fun close(reason: CloseReason = CloseReason.ENDED) {
        lock.withLock {
            if (_state.value.closed != null) return
            transport.stopAdvertising()
            peers.values.forEach { send(it.endpointId, Frame.RoomClosed(reason)) }
            rooms.markEnded(room.id, clock.now())
            markAllSeen()
            _state.update { HostState(closed = reason) }
        }
        delay(GOODBYE_MS)
        shutDown()
    }

    /** Stops the radios but leaves the room resumable. Students see a lost connection. */
    suspend fun pause() {
        lock.withLock { markAllSeen() }
        shutDown()
        _state.update { HostState(closed = it.closed) }
    }

    private fun shutDown() {
        transport.setListener(null)
        transport.stopAll()
        jobs.forEach { it.cancel() }
        peers.clear()
    }

    private suspend fun handle(event: TransportEvent) {
        when (event) {
            is TransportEvent.Connected -> {
                val peer = Peer(event.endpointId, event.token, event.digits)
                peers[event.endpointId] = peer
                scope.launch {
                    delay(INTRODUCE_MS)
                    lock.withLock {
                        if (peers[event.endpointId] === peer && peer.stage == Stage.NEW) {
                            forget(peer)
                            transport.disconnect(peer.endpointId)
                        }
                    }
                }
            }
            is TransportEvent.Disconnected -> peers[event.endpointId]?.let { forget(it) }
            is TransportEvent.BytesReceived -> {
                val peer = peers[event.endpointId] ?: return
                val frame = try {
                    FrameCodec.decode(event.bytes)
                } catch (e: MalformedFrameException) {
                    return
                }
                handle(peer, frame)
            }
            is TransportEvent.FileReceived ->
                if (peers[event.endpointId]?.stage == Stage.MEMBER) messenger.onFile(event) else event.file.discard()
            is TransportEvent.Progress -> {
                val peer = peers[event.endpointId]
                if (peer?.stage == Stage.MEMBER) messenger.onProgress(event, peer.deviceId)
            }
            is TransportEvent.ConnectFailed, is TransportEvent.RoomFound, is TransportEvent.RoomLost -> Unit
        }
    }

    private suspend fun handle(peer: Peer, frame: Frame) {
        when (frame) {
            is Frame.JoinRequest -> if (peer.stage == Stage.NEW) onJoinRequest(peer, frame)
            is Frame.Chat -> if (peer.stage == Stage.MEMBER) {
                messenger.onChat(frame, peer.endpointId, peer.deviceId, peer.name, MessageKind.STUDENT_MESSAGE)
            }
            is Frame.Ack -> if (peer.stage == Stage.MEMBER) messenger.onAck(frame.messageId, peer.deviceId)
            is Frame.Nack -> if (peer.stage == Stage.MEMBER) messenger.onNack(frame.messageId, peer.deviceId)
            Frame.Leave -> {
                forget(peer)
                transport.disconnect(peer.endpointId)
            }
            else -> Unit
        }
    }

    private suspend fun onJoinRequest(peer: Peer, request: Frame.JoinRequest) {
        val member = members.find(room.id, request.deviceId)
        val decision = JoinPolicy.decide(
            request, room, member, peer.token, autoApproveWithCode(), clock.now(),
        )
        peer.deviceId = request.deviceId
        peer.name = Validation.personName(request.name).orEmpty()
        when (decision) {
            is JoinDecision.Reject -> reject(peer, decision.reason)
            is JoinDecision.Admit -> {
                peer.secret = decision.secret
                admit(peer)
            }
            is JoinDecision.AskTeacher -> {
                peer.secret = decision.secret
                peer.stage = Stage.WAITING
                send(peer.endpointId, Frame.JoinPending)
                publish()
            }
        }
    }

    private suspend fun admit(peer: Peer) {
        memberPeer(peer.deviceId)?.let { old ->
            forget(old)
            transport.disconnect(old.endpointId)
        }
        val known = members.all(room.id)
        val existing = known.firstOrNull { it.deviceId == peer.deviceId }
        val now = clock.now()
        val resumed = existing != null && peer.secret == existing.resumeToken
        val member = Member(
            roomId = room.id,
            deviceId = peer.deviceId,
            name = existing?.name ?: uniqueName(peer.name, known.map { it.name } + room.hostName),
            state = MemberState.APPROVED,
            // A fresh approval gets a fresh token, which locks out whatever held the old one.
            resumeToken = if (existing != null && resumed) existing.resumeToken else Secrets.newToken(),
            firstJoinedAt = existing?.firstJoinedAt ?: now,
            lastSeenAt = now,
            presence = existing?.presence ?: Presence.UNMARKED,
        )
        members.save(member)
        peer.name = member.name
        peer.stage = Stage.MEMBER
        send(
            peer.endpointId,
            Frame.JoinAccepted(
                roomId = room.id,
                roomName = room.name,
                hostName = room.hostName,
                assignedName = member.name,
                remainingMs = room.expiresAt - now,
                resumeToken = member.resumeToken,
                hostProof = peer.secret?.let { Secrets.proof(it, Secrets.SIDE_HOST, peer.token) } ?: ByteArray(0),
            ),
        )
        publish()
        // Catches up late joiners and anyone who was offline.
        messages.announcements(room.id).forEach { messages.addDelivery(it.id, member.deviceId) }
        messenger.flush(peer.endpointId, member.deviceId)
    }

    private suspend fun reject(peer: Peer, reason: RejectReason) {
        send(peer.endpointId, Frame.JoinRejected(reason))
        forget(peer)
        disconnectSoon(peer.endpointId)
    }

    private suspend fun forget(peer: Peer) {
        peers.remove(peer.endpointId)
        if (peer.stage == Stage.MEMBER) {
            messenger.onEndpointGone(peer.endpointId)
            members.touch(room.id, peer.deviceId, clock.now())
        }
        publish()
    }

    private suspend fun markAllSeen() {
        val now = clock.now()
        peers.values.filter { it.stage == Stage.MEMBER }.forEach {
            messenger.onEndpointGone(it.endpointId)
            members.touch(room.id, it.deviceId, now)
        }
    }

    private fun publish() = _state.update { state ->
        state.copy(
            asks = peers.values.filter { it.stage == Stage.WAITING }
                .map { JoinAsk(it.endpointId, it.deviceId, it.name, it.digits, it.secret != null) },
            connectedIds = peers.values.filter { it.stage == Stage.MEMBER }.map { it.deviceId }.toSet(),
        )
    }

    private fun memberPeer(deviceId: String) =
        peers.values.firstOrNull { it.stage == Stage.MEMBER && it.deviceId == deviceId }

    /** Gives a goodbye frame time to leave before the connection closes. */
    private fun disconnectSoon(endpointId: String) {
        scope.launch {
            delay(GOODBYE_MS)
            transport.disconnect(endpointId)
        }
    }

    private suspend fun send(endpointId: String, frame: Frame) {
        try {
            transport.sendBytes(endpointId, FrameCodec.encode(frame))
        } catch (e: TransportException) {
            // A Disconnected event follows and does the cleanup.
        }
    }

    private fun uniqueName(name: String, taken: List<String>): String {
        if (taken.none { it.equals(name, ignoreCase = true) }) return name
        return generateSequence(2) { it + 1 }.map { "$name ($it)" }
            .first { candidate -> taken.none { it.equals(candidate, ignoreCase = true) } }
    }

    companion object {
        const val GOODBYE_MS = 600L
        const val INTRODUCE_MS = 20_000L
    }
}
