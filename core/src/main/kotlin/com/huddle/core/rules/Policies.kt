package com.huddle.core.rules

import com.huddle.core.model.DeliveryStatus
import com.huddle.core.model.Member
import com.huddle.core.model.MemberState
import com.huddle.core.model.Room
import com.huddle.core.protocol.Frame
import com.huddle.core.protocol.PROTOCOL_VERSION
import com.huddle.core.protocol.ProofType
import com.huddle.core.protocol.RejectReason
import com.huddle.core.protocol.Secrets

sealed interface JoinDecision {
    /** [secret] is what the host uses to prove itself back to the student. */
    data class Admit(val secret: String) : JoinDecision
    data class AskTeacher(val secret: String?) : JoinDecision
    data class Reject(val reason: RejectReason) : JoinDecision
}

object JoinPolicy {
    fun decide(
        request: Frame.JoinRequest,
        room: Room,
        member: Member?,
        connectionToken: ByteArray,
        autoApproveWithCode: Boolean,
        now: Long,
    ): JoinDecision {
        if (request.version != PROTOCOL_VERSION) return JoinDecision.Reject(RejectReason.VERSION)
        if (!room.isLive(now)) return JoinDecision.Reject(RejectReason.EXPIRED)
        if (request.deviceId.length !in 8..64 || Validation.personName(request.name) == null) {
            return JoinDecision.Reject(RejectReason.INVALID)
        }
        if (member?.state == MemberState.REMOVED) return JoinDecision.Reject(RejectReason.REMOVED)

        fun proves(secret: String) = Secrets.matches(
            Secrets.proof(secret, Secrets.SIDE_STUDENT, connectionToken),
            request.proof,
        )
        return when (request.proofType) {
            ProofType.RESUME ->
                if (member != null && proves(member.resumeToken)) {
                    JoinDecision.Admit(member.resumeToken)
                } else {
                    JoinDecision.Reject(RejectReason.RESUME_INVALID)
                }
            ProofType.CODE -> {
                val code = room.code
                when {
                    code == null || !proves(code) -> JoinDecision.Reject(RejectReason.BAD_CODE)
                    // A known device without its resume token gets a human check, not a free pass.
                    autoApproveWithCode && member == null -> JoinDecision.Admit(code)
                    else -> JoinDecision.AskTeacher(code)
                }
            }
            ProofType.NONE -> JoinDecision.AskTeacher(null)
        }
    }
}

object DeliveryRules {
    /** Status only moves forward. A late "sent" can never overwrite "received". */
    fun next(current: DeliveryStatus, incoming: DeliveryStatus): DeliveryStatus = when {
        current == DeliveryStatus.RECEIVED -> current
        current == DeliveryStatus.SENT && incoming == DeliveryStatus.PENDING -> current
        else -> incoming
    }
}

object ReconnectPolicy {
    const val MAX_ATTEMPTS = 6

    /** 1s, 2s, 4s, 8s, 8s, 8s. Null means stop and let the person decide. */
    fun delayBefore(attempt: Int): Long? =
        if (attempt > MAX_ATTEMPTS) null else (1000L shl (attempt - 1).coerceAtMost(3))
}
