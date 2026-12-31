package com.huddle.core

import com.huddle.core.model.DeliveryStatus.FAILED
import com.huddle.core.model.DeliveryStatus.PENDING
import com.huddle.core.model.DeliveryStatus.RECEIVED
import com.huddle.core.model.DeliveryStatus.SENT
import com.huddle.core.model.DeliverySummary
import com.huddle.core.model.Member
import com.huddle.core.model.MemberState
import com.huddle.core.model.Role
import com.huddle.core.model.Room
import com.huddle.core.protocol.Frame
import com.huddle.core.protocol.ProofType
import com.huddle.core.protocol.RejectReason
import com.huddle.core.protocol.Secrets
import com.huddle.core.rules.DeliveryRules
import com.huddle.core.rules.FileRules
import com.huddle.core.rules.JoinDecision
import com.huddle.core.rules.JoinPolicy
import com.huddle.core.rules.ReconnectPolicy
import com.huddle.core.rules.Validation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RulesTest {
    private val token = byteArrayOf(5, 5, 5)
    private val room = Room("RMQ7RMQ7", "Physics", "Mr Khan", Role.HOST, "K7MPQ2", "Mr Khan", null, 0, 1000)
    private val member = Member(room.id, "device-1", "Ali", MemberState.APPROVED, "resume-token", 0, 0)

    private fun decide(
        type: ProofType,
        secret: String? = null,
        known: Member? = null,
        auto: Boolean = false,
        now: Long = 10,
        name: String = "Ali",
    ) = JoinPolicy.decide(
        Frame.JoinRequest(
            1, "device-1", name, type,
            secret?.let { Secrets.proof(it, Secrets.SIDE_STUDENT, token) } ?: ByteArray(0),
        ),
        room, known, token, auto, now,
    )

    @Test
    fun joinPolicy() {
        assertEquals(JoinDecision.AskTeacher(null), decide(ProofType.NONE, auto = true))
        assertEquals(JoinDecision.AskTeacher("K7MPQ2"), decide(ProofType.CODE, "K7MPQ2"))
        assertEquals(JoinDecision.Admit("K7MPQ2"), decide(ProofType.CODE, "K7MPQ2", auto = true))
        assertEquals(JoinDecision.Reject(RejectReason.BAD_CODE), decide(ProofType.CODE, "K7MPQ3", auto = true))
        assertEquals(JoinDecision.Admit("resume-token"), decide(ProofType.RESUME, "resume-token", member))
        assertEquals(JoinDecision.Reject(RejectReason.RESUME_INVALID), decide(ProofType.RESUME, "guess", member))
        assertEquals(JoinDecision.Reject(RejectReason.RESUME_INVALID), decide(ProofType.RESUME, "resume-token"))
        assertEquals(JoinDecision.Reject(RejectReason.EXPIRED), decide(ProofType.CODE, "K7MPQ2", now = 1000))
        assertEquals(JoinDecision.Reject(RejectReason.INVALID), decide(ProofType.NONE, name = " "))
        assertEquals(
            JoinDecision.Reject(RejectReason.REMOVED),
            decide(ProofType.RESUME, "resume-token", member.copy(state = MemberState.REMOVED)),
        )
        // Knowing someone's device id is not enough to become them.
        assertEquals(JoinDecision.AskTeacher("K7MPQ2"), decide(ProofType.CODE, "K7MPQ2", member, auto = true))
    }

    @Test
    fun deliveryOnlyMovesForward() {
        assertEquals(RECEIVED, DeliveryRules.next(RECEIVED, SENT))
        assertEquals(RECEIVED, DeliveryRules.next(RECEIVED, FAILED))
        assertEquals(RECEIVED, DeliveryRules.next(PENDING, RECEIVED))
        assertEquals(SENT, DeliveryRules.next(SENT, PENDING))
        assertEquals(PENDING, DeliveryRules.next(FAILED, PENDING))
    }

    @Test
    fun summaryNeverOverstatesDelivery() {
        assertEquals(PENDING, DeliverySummary.of(emptyList()).overall)
        assertEquals(PENDING, DeliverySummary.of(listOf(RECEIVED, PENDING)).overall)
        assertEquals(SENT, DeliverySummary.of(listOf(RECEIVED, SENT)).overall)
        assertEquals(FAILED, DeliverySummary.of(listOf(RECEIVED, FAILED)).overall)
        assertEquals(RECEIVED, DeliverySummary.of(listOf(RECEIVED, RECEIVED)).overall)
    }

    @Test
    fun namesAndText() {
        assertEquals("Grade 9 B", Validation.roomName("  Grade \n 9   B "))
        assertNull(Validation.roomName("x"))
        assertNull(Validation.personName("a".repeat(31)))
        assertEquals("عبداللہ", Validation.personName("عبداللہ"))
        assertNull(Validation.messageText("a".repeat(2001)))
    }

    @Test
    fun fileRules() {
        assertTrue(FileRules.isAcceptable("Notes.PDF", 10))
        assertFalse(FileRules.isAcceptable("app.apk", 10))
        assertFalse(FileRules.isAcceptable("notes.pdf", 0))
        assertFalse(FileRules.isAcceptable("notes.pdf", FileRules.MAX_BYTES + 1))
        assertEquals("passwd", FileRules.safeName("../../etc/passwd"))
        assertEquals("evil.pdf", FileRules.safeName("C:\\temp\\evil.pdf"))
        assertFalse(FileRules.safeName("a/../b\u0000.pdf").contains("/"))
        assertTrue(FileRules.safeName("n".repeat(300) + ".pdf").endsWith(".pdf"))
    }

    @Test
    fun reconnectBacksOffThenStops() {
        assertEquals(listOf(1000L, 2000L, 4000L, 8000L, 8000L, 8000L, null), (1..7).map(ReconnectPolicy::delayBefore))
    }
}
