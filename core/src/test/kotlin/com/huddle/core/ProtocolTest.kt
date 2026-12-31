package com.huddle.core

import com.huddle.core.model.MessageKind
import com.huddle.core.protocol.CloseReason
import com.huddle.core.protocol.FileOffer
import com.huddle.core.protocol.Frame
import com.huddle.core.protocol.FrameCodec
import com.huddle.core.protocol.MalformedFrameException
import com.huddle.core.protocol.ProofType
import com.huddle.core.protocol.QrInvite
import com.huddle.core.protocol.RejectReason
import com.huddle.core.protocol.RoomAdvert
import com.huddle.core.protocol.RoomCode
import com.huddle.core.protocol.Secrets
import com.huddle.core.protocol.truncateUtf8
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class ProtocolTest {
    private fun trip(frame: Frame) = FrameCodec.decode(FrameCodec.encode(frame))

    @Test
    fun simpleFramesSurviveRoundTrip() {
        val frames = listOf(
            Frame.JoinPending,
            Frame.JoinRejected(RejectReason.BAD_CODE),
            Frame.Chat("message-1", MessageKind.ANNOUNCEMENT, "کل ٹیسٹ ہے 📚", false, 42, null),
            Frame.Chat(
                "message-2", MessageKind.STUDENT_MESSAGE, "", true, 43,
                FileOffer(-7, "notes.pdf", "application/pdf", 1234, "ab".repeat(32)),
            ),
            Frame.Ack("message-1"),
            Frame.Nack("message-2"),
            Frame.Leave,
            Frame.RoomClosed(CloseReason.EXPIRED),
        )
        frames.forEach { assertEquals(it, trip(it)) }
    }

    @Test
    fun joinFramesSurviveRoundTrip() {
        val request = trip(Frame.JoinRequest(1, "device-123", "Ayesha", ProofType.CODE, byteArrayOf(1, 2))) as Frame.JoinRequest
        assertEquals("Ayesha", request.name)
        assertEquals(ProofType.CODE, request.proofType)
        assertArrayEquals(byteArrayOf(1, 2), request.proof)

        val accepted = trip(
            Frame.JoinAccepted("ROOM2345", "Physics", "Mr Khan", "Ayesha (2)", 1000, "token", byteArrayOf(9)),
        ) as Frame.JoinAccepted
        assertEquals("Ayesha (2)", accepted.assignedName)
        assertEquals(1000, accepted.remainingMs)
        assertArrayEquals(byteArrayOf(9), accepted.hostProof)
    }

    @Test
    fun damagedBytesOnlyEverThrowMalformedFrame() {
        val good = FrameCodec.encode(Frame.Chat("message-1", MessageKind.ANNOUNCEMENT, "hello", false, 1, null))
        val random = Random(7)
        repeat(20_000) {
            val bad = if (it % 2 == 0) {
                random.nextBytes(random.nextInt(0, 80))
            } else {
                good.copyOf(random.nextInt(0, good.size + 1)).also { copy ->
                    if (copy.isNotEmpty()) copy[random.nextInt(copy.size)] = random.nextInt().toByte()
                }
            }
            try {
                FrameCodec.decode(bad)
            } catch (e: MalformedFrameException) {
                // Expected. Any other exception fails the test.
            }
        }
    }

    @Test
    fun longestAllowedMessageFitsInOneFrame() {
        val text = "ہ".repeat(2000)
        val bytes = FrameCodec.encode(Frame.Chat("x".repeat(36), MessageKind.ANNOUNCEMENT, text, false, 1, null))
        assertTrue(bytes.size < FrameCodec.MAX_FRAME_BYTES)
    }

    @Test
    fun advertFitsNearbyLimitAndNeverContainsTheCode() {
        val advert = RoomAdvert.of("ABCDEFGH", "K7MPQ2", "ف".repeat(40), "Miss | Pipe " + "ی".repeat(30))
        val bytes = advert.encode()
        assertTrue("was ${bytes.size}", bytes.size <= 131)
        assertFalse(String(bytes).contains("K7MPQ2"))
        val parsed = RoomAdvert.parse(bytes)!!
        assertEquals("ABCDEFGH", parsed.roomId)
        assertTrue(parsed.couldMatch("K7MPQ2"))
    }

    @Test
    fun otherAppsAdvertsAreIgnored() {
        assertNull(RoomAdvert.parse("Pixel 8".toByteArray()))
        assertNull(RoomAdvert.parse(ByteArray(0)))
        assertNull(RoomAdvert.parse("H1|short|aa|Room|Host".toByteArray()))
    }

    @Test
    fun truncationKeepsWholeCharacters() {
        assertEquals("a", "a📚b".truncateUtf8(4))
        assertEquals("a📚", "a📚b".truncateUtf8(5))
    }

    @Test
    fun qrSurvivesRoundTripAndRejectsJunk() {
        val invite = QrInvite("ABCDEFGH", "K7MPQ2", "Maths & Stats = fun?")
        assertEquals(invite, QrInvite.parse(invite.encode()))
        assertNull(QrInvite.parse("https://example.com"))
        assertNull(QrInvite.parse("huddle://join?v=1&r=ABCDEFGH&c=bad&n=x"))
        assertNull(QrInvite.parse("huddle://join?v=1&r=ABCDEFGH&c=K7MPQ2&n=%"))
    }

    @Test
    fun roomCodesAreValidAndForgivingToType() {
        repeat(200) { assertTrue(RoomCode.isValid(RoomCode.generate())) }
        assertEquals("K7MPQ2", RoomCode.normalize(" k7m-pq2 "))
        assertFalse(RoomCode.isValid("K7MPQ"))
        assertNotNull(RoomCode.generateRoomId())
    }

    @Test
    fun proofIsBoundToSecretSideAndConnection() {
        val token = byteArrayOf(1, 2, 3)
        val proof = Secrets.proof("K7MPQ2", Secrets.SIDE_STUDENT, token)
        assertTrue(Secrets.matches(proof, Secrets.proof("K7MPQ2", Secrets.SIDE_STUDENT, token)))
        assertFalse(Secrets.matches(proof, Secrets.proof("K7MPQ3", Secrets.SIDE_STUDENT, token)))
        assertFalse(Secrets.matches(proof, Secrets.proof("K7MPQ2", Secrets.SIDE_HOST, token)))
        assertFalse(Secrets.matches(proof, Secrets.proof("K7MPQ2", Secrets.SIDE_STUDENT, byteArrayOf(1, 2, 4))))
    }
}
