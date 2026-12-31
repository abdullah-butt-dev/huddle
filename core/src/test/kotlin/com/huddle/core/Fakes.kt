package com.huddle.core

import com.huddle.core.model.Delivery
import com.huddle.core.model.DeliveryStatus
import com.huddle.core.model.Member
import com.huddle.core.model.Message
import com.huddle.core.model.MessageKind
import com.huddle.core.model.Room
import com.huddle.core.port.FileVault
import com.huddle.core.port.IncomingFile
import com.huddle.core.port.MemberRepository
import com.huddle.core.port.MessageRepository
import com.huddle.core.port.RoomRepository
import com.huddle.core.port.Transport
import com.huddle.core.port.TransportEvent
import com.huddle.core.port.TransportException
import com.huddle.core.port.TransportProblem
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/*
 * Test doubles. They live in the test source set only and are never compiled into the app.
 */

fun sha256(bytes: ByteArray): String =
    MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

/** An in-memory room full of radios, with switches for the failures we care about. */
class FakeAir {
    val phones = ConcurrentHashMap<String, FakeTransport>()
    private val ids = AtomicLong(1)
    fun nextId() = ids.getAndIncrement()

    /** Drops bytes frames after reporting them as transferred, so no ack ever comes back. */
    @Volatile var swallow: (from: String, bytes: ByteArray) -> Boolean = { _, _ -> false }

    @Volatile var corruptFiles = false
}

class FakeTransport(private val air: FakeAir, val id: String) : Transport {
    @Volatile private var listener: ((TransportEvent) -> Unit)? = null
    @Volatile var advert: ByteArray? = null
    @Volatile private var discovering = false
    @Volatile var problem: TransportProblem? = null
    val links: MutableSet<String> = ConcurrentHashMap.newKeySet()
    private val prepared = ConcurrentHashMap<Long, File>()

    init {
        air.phones[id] = this
    }

    fun emit(event: TransportEvent) {
        listener?.invoke(event)
    }

    override fun setListener(listener: ((TransportEvent) -> Unit)?) {
        this.listener = listener
    }

    override suspend fun startAdvertising(info: ByteArray) {
        problem?.let { throw TransportException(it) }
        advert = info
        air.phones.values.filter { it.discovering }.forEach { it.emit(TransportEvent.RoomFound(id, info)) }
    }

    override suspend fun startDiscovery() {
        problem?.let { throw TransportException(it) }
        if (discovering) return
        discovering = true
        air.phones.values.forEach { phone -> phone.advert?.let { emit(TransportEvent.RoomFound(phone.id, it)) } }
    }

    override fun stopAdvertising() {
        advert = null
    }

    override fun stopDiscovery() {
        discovering = false
    }

    override suspend fun connect(endpointId: String) {
        val other = air.phones[endpointId]
        if (other?.advert == null) {
            emit(TransportEvent.ConnectFailed(endpointId))
            return
        }
        links += endpointId
        other.links += id
        val token = "$id-$endpointId-${air.nextId()}".toByteArray()
        other.emit(TransportEvent.Connected(id, token, "1234"))
        emit(TransportEvent.Connected(endpointId, token, "1234"))
    }

    override fun disconnect(endpointId: String) {
        if (links.remove(endpointId)) {
            air.phones[endpointId]?.let {
                it.links.remove(id)
                it.emit(TransportEvent.Disconnected(id))
            }
        }
    }

    /** Like walking out of range: both ends notice. */
    fun loseSignal() = links.toList().forEach {
        disconnect(it)
        emit(TransportEvent.Disconnected(it))
    }

    override fun stopAll() {
        advert = null
        discovering = false
        links.toList().forEach(::disconnect)
    }

    override suspend fun sendBytes(endpointId: String, bytes: ByteArray): Long {
        if (endpointId !in links) throw TransportException(TransportProblem.UNKNOWN)
        val payload = air.nextId()
        if (!air.swallow(id, bytes)) air.phones[endpointId]?.emit(TransportEvent.BytesReceived(id, bytes))
        emit(TransportEvent.Progress(endpointId, payload, 1, 1, TransportEvent.Progress.State.SUCCESS))
        return payload
    }

    override suspend fun prepareFile(file: File): Long = air.nextId().also { prepared[it] = file }

    override suspend fun sendPrepared(endpointId: String, payloadId: Long) {
        val file = prepared.remove(payloadId) ?: throw TransportException(TransportProblem.UNKNOWN)
        if (endpointId !in links) throw TransportException(TransportProblem.UNKNOWN)
        val bytes = file.readBytes()
        val other = air.phones.getValue(endpointId)
        val half = TransportEvent.Progress.State.RUNNING
        val total = bytes.size.toLong()
        emit(TransportEvent.Progress(endpointId, payloadId, total / 2, total, half))
        other.emit(TransportEvent.Progress(id, payloadId, total / 2, total, half))
        if (air.corruptFiles) bytes[0] = (bytes[0] + 1).toByte()
        other.emit(TransportEvent.FileReceived(id, payloadId, FakeIncoming(bytes)))
        emit(TransportEvent.Progress(endpointId, payloadId, total, total, TransportEvent.Progress.State.SUCCESS))
        other.emit(TransportEvent.Progress(id, payloadId, total, total, TransportEvent.Progress.State.SUCCESS))
    }

    override fun cancel(payloadId: Long) = Unit
}

private class FakeIncoming(private val bytes: ByteArray) : IncomingFile {
    override suspend fun saveTo(target: File): String {
        target.parentFile.mkdirs()
        target.writeBytes(bytes)
        return sha256(bytes)
    }

    override suspend fun discard() = Unit
}

class FakeRooms : RoomRepository {
    val rows = ConcurrentHashMap<String, Room>()
    override suspend fun find(id: String) = rows[id]
    override suspend fun save(room: Room) {
        rows[room.id] = room
    }

    override suspend fun markEnded(id: String, at: Long) {
        rows.computeIfPresent(id) { _, room -> room.copy(endedAt = at) }
    }
}

class FakeMembers : MemberRepository {
    val rows = ConcurrentHashMap<String, Member>()
    override suspend fun find(roomId: String, deviceId: String) = rows[deviceId]
    override suspend fun all(roomId: String) = rows.values.toList()
    override suspend fun save(member: Member) {
        rows[member.deviceId] = member
    }

    override suspend fun touch(roomId: String, deviceId: String, at: Long) {
        rows.computeIfPresent(deviceId) { _, member -> member.copy(lastSeenAt = at) }
    }
}

class FakeMessages : MessageRepository {
    val rows: MutableMap<String, Message> = java.util.Collections.synchronizedMap(linkedMapOf())
    val deliveries = ConcurrentHashMap<Pair<String, String>, DeliveryStatus>()

    fun list(): List<Message> = synchronized(rows) { rows.values.toList() }

    override suspend fun insertIfNew(message: Message) = rows.putIfAbsent(message.id, message) == null
    override suspend fun find(id: String) = rows[id]
    override suspend fun setAttachmentPath(messageId: String, path: String) {
        val row = rows.getValue(messageId)
        rows[messageId] = row.copy(attachment = row.attachment!!.copy(path = path))
    }

    override suspend fun addDelivery(messageId: String, recipientId: String) {
        deliveries.putIfAbsent(messageId to recipientId, DeliveryStatus.PENDING)
    }

    override suspend fun delivery(messageId: String, recipientId: String) =
        deliveries[messageId to recipientId]?.let { Delivery(messageId, recipientId, it) }

    override suspend fun setDelivery(messageId: String, recipientId: String, status: DeliveryStatus) {
        deliveries[messageId to recipientId] = status
    }

    override suspend fun deliveriesFor(messageId: String) =
        deliveries.filterKeys { it.first == messageId }.map { Delivery(messageId, it.key.second, it.value) }

    override suspend fun undelivered(roomId: String, recipientId: String) =
        list().filter { deliveries[it.id to recipientId].let { s -> s != null && s != DeliveryStatus.RECEIVED } }

    override suspend fun announcements(roomId: String) =
        list().filter { it.kind == MessageKind.ANNOUNCEMENT && it.outgoing }
}

class FakeVault(private val root: File) : FileVault {
    override fun incomingTarget(roomId: String, messageId: String, safeName: String) =
        File(root, "$roomId/$messageId/$safeName")
}
