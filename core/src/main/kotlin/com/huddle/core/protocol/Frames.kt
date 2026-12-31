package com.huddle.core.protocol

import com.huddle.core.model.MessageKind
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException

const val PROTOCOL_VERSION = 1

enum class ProofType { NONE, CODE, RESUME }

enum class RejectReason { DECLINED, BAD_CODE, RESUME_INVALID, REMOVED, EXPIRED, VERSION, INVALID }

enum class CloseReason { ENDED, EXPIRED, REMOVED }

data class FileOffer(
    /** Nearby's payload id, so the file payload can be matched to this message. */
    val payloadId: Long,
    val name: String,
    val mime: String,
    val size: Long,
    val sha256: String,
)

/** Everything Huddle sends as a Nearby BYTES payload. Files travel as separate FILE payloads. */
sealed interface Frame {
    class JoinRequest(
        val version: Int,
        val deviceId: String,
        val name: String,
        val proofType: ProofType,
        val proof: ByteArray,
    ) : Frame

    data object JoinPending : Frame

    class JoinAccepted(
        val roomId: String,
        val roomName: String,
        val hostName: String,
        val assignedName: String,
        val remainingMs: Long,
        val resumeToken: String,
        /** Empty when the student had no shared secret to check it with. */
        val hostProof: ByteArray,
    ) : Frame

    data class JoinRejected(val reason: RejectReason) : Frame

    data class Chat(
        val id: String,
        val kind: MessageKind,
        val text: String,
        val anonymous: Boolean,
        val sentAt: Long,
        val file: FileOffer?,
    ) : Frame

    data class Ack(val messageId: String) : Frame

    data class Nack(val messageId: String) : Frame

    data object Leave : Frame

    data class RoomClosed(val reason: CloseReason) : Frame
}

class MalformedFrameException(message: String, cause: Throwable? = null) : IOException(message, cause)

/** Compact, versioned binary format. Every length is checked before memory is allocated. */
object FrameCodec {
    /** Conservative cap, well inside Nearby's BYTES payload limit. */
    const val MAX_FRAME_BYTES = 30_000
    private const val MAGIC = 0x48 // 'H'

    fun encode(frame: Frame): ByteArray {
        val buffer = ByteArrayOutputStream()
        val out = DataOutputStream(buffer)
        out.writeByte(MAGIC)
        when (frame) {
            is Frame.JoinRequest -> {
                out.writeByte(1)
                out.writeInt(frame.version)
                out.string(frame.deviceId)
                out.string(frame.name)
                out.writeByte(frame.proofType.ordinal)
                out.bytes(frame.proof)
            }
            Frame.JoinPending -> out.writeByte(2)
            is Frame.JoinAccepted -> {
                out.writeByte(3)
                out.string(frame.roomId)
                out.string(frame.roomName)
                out.string(frame.hostName)
                out.string(frame.assignedName)
                out.writeLong(frame.remainingMs)
                out.string(frame.resumeToken)
                out.bytes(frame.hostProof)
            }
            is Frame.JoinRejected -> {
                out.writeByte(4)
                out.writeByte(frame.reason.ordinal)
            }
            is Frame.Chat -> {
                out.writeByte(5)
                out.string(frame.id)
                out.writeByte(frame.kind.ordinal)
                out.string(frame.text)
                out.writeBoolean(frame.anonymous)
                out.writeLong(frame.sentAt)
                out.writeBoolean(frame.file != null)
                frame.file?.let {
                    out.writeLong(it.payloadId)
                    out.string(it.name)
                    out.string(it.mime)
                    out.writeLong(it.size)
                    out.string(it.sha256)
                }
            }
            is Frame.Ack -> {
                out.writeByte(6)
                out.string(frame.messageId)
            }
            is Frame.Nack -> {
                out.writeByte(7)
                out.string(frame.messageId)
            }
            Frame.Leave -> out.writeByte(8)
            is Frame.RoomClosed -> {
                out.writeByte(9)
                out.writeByte(frame.reason.ordinal)
            }
        }
        val bytes = buffer.toByteArray()
        require(bytes.size <= MAX_FRAME_BYTES) { "Frame too large: ${bytes.size}" }
        return bytes
    }

    @Throws(MalformedFrameException::class)
    fun decode(bytes: ByteArray): Frame {
        if (bytes.size > MAX_FRAME_BYTES) throw MalformedFrameException("Frame too large")
        try {
            val input = DataInputStream(ByteArrayInputStream(bytes))
            if (input.readUnsignedByte() != MAGIC) throw MalformedFrameException("Not a Huddle frame")
            val frame = when (val type = input.readUnsignedByte()) {
                1 -> Frame.JoinRequest(
                    version = input.readInt(),
                    deviceId = input.string(),
                    name = input.string(),
                    proofType = input.enumOf(ProofType.entries),
                    proof = input.bytes(),
                )
                2 -> Frame.JoinPending
                3 -> Frame.JoinAccepted(
                    roomId = input.string(),
                    roomName = input.string(),
                    hostName = input.string(),
                    assignedName = input.string(),
                    remainingMs = input.readLong(),
                    resumeToken = input.string(),
                    hostProof = input.bytes(),
                )
                4 -> Frame.JoinRejected(input.enumOf(RejectReason.entries))
                5 -> Frame.Chat(
                    id = input.string(),
                    kind = input.enumOf(MessageKind.entries),
                    text = input.string(),
                    anonymous = input.readBoolean(),
                    sentAt = input.readLong(),
                    file = if (input.readBoolean()) {
                        FileOffer(
                            payloadId = input.readLong(),
                            name = input.string(),
                            mime = input.string(),
                            size = input.readLong(),
                            sha256 = input.string(),
                        )
                    } else {
                        null
                    },
                )
                6 -> Frame.Ack(input.string())
                7 -> Frame.Nack(input.string())
                8 -> Frame.Leave
                9 -> Frame.RoomClosed(input.enumOf(CloseReason.entries))
                else -> throw MalformedFrameException("Unknown frame type $type")
            }
            if (input.available() != 0) throw MalformedFrameException("Trailing bytes")
            return frame
        } catch (e: MalformedFrameException) {
            throw e
        } catch (e: IOException) {
            throw MalformedFrameException("Truncated frame", e)
        }
    }

    private fun DataOutputStream.string(value: String) = bytes(value.toByteArray(Charsets.UTF_8))

    private fun DataOutputStream.bytes(value: ByteArray) {
        writeInt(value.size)
        write(value)
    }

    private fun DataInputStream.string(): String = String(bytes(), Charsets.UTF_8)

    private fun DataInputStream.bytes(): ByteArray {
        val size = readInt()
        if (size < 0 || size > available()) throw MalformedFrameException("Bad length $size")
        return ByteArray(size).also { readFully(it) }
    }

    private fun <T> DataInputStream.enumOf(values: List<T>): T {
        val index = readUnsignedByte()
        return values.getOrNull(index) ?: throw MalformedFrameException("Bad enum value $index")
    }
}
