package com.huddle.core.port

import com.huddle.core.model.Delivery
import com.huddle.core.model.DeliveryStatus
import com.huddle.core.model.Member
import com.huddle.core.model.Message
import com.huddle.core.model.Room
import java.io.File

/** A received file still held by the transport. */
interface IncomingFile {
    /** Copies to [target], removes the original, returns the SHA-256 of what was written. */
    suspend fun saveTo(target: File): String
    suspend fun discard()
}

sealed interface TransportEvent {
    class RoomFound(val endpointId: String, val info: ByteArray) : TransportEvent
    data class RoomLost(val endpointId: String) : TransportEvent

    /** [token] is identical on both ends. [digits] is a short version for people to compare. */
    class Connected(val endpointId: String, val token: ByteArray, val digits: String) : TransportEvent
    data class ConnectFailed(val endpointId: String) : TransportEvent
    data class Disconnected(val endpointId: String) : TransportEvent
    class BytesReceived(val endpointId: String, val bytes: ByteArray) : TransportEvent
    class FileReceived(val endpointId: String, val payloadId: Long, val file: IncomingFile) : TransportEvent
    data class Progress(
        val endpointId: String,
        val payloadId: Long,
        val bytes: Long,
        val total: Long,
        val state: State,
    ) : TransportEvent {
        enum class State { RUNNING, SUCCESS, FAILED }
    }
}

enum class TransportProblem {
    PERMISSION_MISSING, BLUETOOTH_OFF, LOCATION_OFF, PLAY_SERVICES_MISSING, RADIO_ERROR, UNKNOWN
}

class TransportException(val problem: TransportProblem, cause: Throwable? = null) :
    Exception(problem.name, cause)

/** The only door to the radios. The app implements it with Google Nearby Connections. */
interface Transport {
    /** One listener at a time. Called from any thread. */
    fun setListener(listener: ((TransportEvent) -> Unit)?)

    @Throws(TransportException::class)
    suspend fun startAdvertising(info: ByteArray)

    @Throws(TransportException::class)
    suspend fun startDiscovery()
    fun stopAdvertising()
    fun stopDiscovery()

    /** Success only means the request was sent. Wait for Connected or ConnectFailed. */
    @Throws(TransportException::class)
    suspend fun connect(endpointId: String)
    fun disconnect(endpointId: String)
    fun stopAll()

    /** Returns the payload id used in later Progress events. */
    @Throws(TransportException::class)
    suspend fun sendBytes(endpointId: String, bytes: ByteArray): Long

    /** Opens a file and reserves its payload id, so the id can be announced before sending. */
    @Throws(TransportException::class)
    suspend fun prepareFile(file: File): Long

    @Throws(TransportException::class)
    suspend fun sendPrepared(endpointId: String, payloadId: Long)
    fun cancel(payloadId: Long)
}

interface RoomRepository {
    suspend fun find(id: String): Room?
    suspend fun save(room: Room)
    suspend fun markEnded(id: String, at: Long)
}

interface MemberRepository {
    suspend fun find(roomId: String, deviceId: String): Member?
    suspend fun all(roomId: String): List<Member>
    suspend fun save(member: Member)
    suspend fun touch(roomId: String, deviceId: String, at: Long)
}

interface MessageRepository {
    /** Returns false when the id already exists, which is how duplicates are dropped. */
    suspend fun insertIfNew(message: Message): Boolean
    suspend fun find(id: String): Message?
    suspend fun setAttachmentPath(messageId: String, path: String)

    /** Creates a PENDING row unless one already exists. */
    suspend fun addDelivery(messageId: String, recipientId: String)
    suspend fun delivery(messageId: String, recipientId: String): Delivery?
    suspend fun setDelivery(messageId: String, recipientId: String, status: DeliveryStatus)
    suspend fun deliveriesFor(messageId: String): List<Delivery>

    /** Outgoing messages this recipient has not confirmed yet, oldest first. */
    suspend fun undelivered(roomId: String, recipientId: String): List<Message>
    suspend fun announcements(roomId: String): List<Message>
}

interface FileVault {
    /** Where a received file should be saved. The name is already safe. */
    fun incomingTarget(roomId: String, messageId: String, safeName: String): File
}

fun interface Clock {
    fun now(): Long
}
