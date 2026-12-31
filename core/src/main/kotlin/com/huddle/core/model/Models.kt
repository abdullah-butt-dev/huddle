package com.huddle.core.model

enum class Role { HOST, STUDENT }

data class Room(
    val id: String,
    val name: String,
    val hostName: String,
    val role: Role,
    /** Known to the host, and to students who joined with a code or QR. Null after a tap-to-join. */
    val code: String?,
    /** The name this device's user goes by in the room. */
    val selfName: String,
    /** Student only. Proves approved membership on reconnect. */
    val resumeToken: String?,
    val createdAt: Long,
    val expiresAt: Long,
    val endedAt: Long? = null,
) {
    fun isLive(now: Long): Boolean = endedAt == null && now < expiresAt
}

enum class MemberState { APPROVED, REMOVED }

/** Set by the teacher by hand. Never derived from connectivity. */
enum class Presence { UNMARKED, PRESENT, ABSENT }

data class Member(
    val roomId: String,
    val deviceId: String,
    val name: String,
    val state: MemberState,
    val resumeToken: String,
    val firstJoinedAt: Long,
    val lastSeenAt: Long,
    val presence: Presence = Presence.UNMARKED,
)

enum class MessageKind { ANNOUNCEMENT, STUDENT_MESSAGE }

/**
 * PENDING: stored here, not yet handed over by the radio layer.
 * SENT: Nearby reports the bytes were transferred. The other app has not confirmed yet.
 * RECEIVED: the other app stored it and replied with an acknowledgement.
 * FAILED: did not get through. Sent again on tap, or on the next reconnect.
 */
enum class DeliveryStatus { PENDING, SENT, RECEIVED, FAILED }

data class Attachment(
    val name: String,
    val mime: String,
    val size: Long,
    val sha256: String,
    /** Absolute path on this device. Null until a received file is verified and saved. */
    val path: String?,
)

data class Message(
    val id: String,
    val roomId: String,
    val kind: MessageKind,
    val outgoing: Boolean,
    val senderId: String,
    val senderName: String,
    val anonymous: Boolean,
    val text: String,
    /** The sender's clock. Shown in the UI. */
    val sentAt: Long,
    /** This device's clock. Used for ordering, because phone clocks disagree. */
    val storedAt: Long,
    val attachment: Attachment? = null,
)

/** One row per recipient of an outgoing message. Students always have exactly one: the host. */
data class Delivery(
    val messageId: String,
    val recipientId: String,
    val status: DeliveryStatus,
)

data class DeliverySummary(val total: Int, val sent: Int, val received: Int, val failed: Int) {
    val overall: DeliveryStatus
        get() = when {
            total > 0 && received == total -> DeliveryStatus.RECEIVED
            failed > 0 -> DeliveryStatus.FAILED
            total > 0 && sent + received == total -> DeliveryStatus.SENT
            else -> DeliveryStatus.PENDING
        }

    companion object {
        fun of(statuses: List<DeliveryStatus>) = DeliverySummary(
            total = statuses.size,
            sent = statuses.count { it == DeliveryStatus.SENT },
            received = statuses.count { it == DeliveryStatus.RECEIVED },
            failed = statuses.count { it == DeliveryStatus.FAILED },
        )
    }
}

/** A file already copied into app storage, ready to send. */
data class LocalFile(
    val path: String,
    val name: String,
    val mime: String,
    val size: Long,
    val sha256: String,
)

data class Transfer(
    val messageId: String,
    val peerId: String,
    val bytes: Long,
    val total: Long,
    val outgoing: Boolean,
) {
    val fraction: Float get() = if (total <= 0) 0f else (bytes.toFloat() / total).coerceIn(0f, 1f)
}
