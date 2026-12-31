package com.huddle.core

import com.huddle.core.model.DeliveryStatus
import com.huddle.core.model.LocalFile
import com.huddle.core.model.MemberState
import com.huddle.core.model.Role
import com.huddle.core.model.Room
import com.huddle.core.port.Clock
import com.huddle.core.port.TransportEvent
import com.huddle.core.port.TransportProblem
import com.huddle.core.protocol.CloseReason
import com.huddle.core.protocol.Frame
import com.huddle.core.protocol.FrameCodec
import com.huddle.core.protocol.RejectReason
import com.huddle.core.protocol.RoomAdvert
import com.huddle.core.session.HostSession
import com.huddle.core.session.JoinTarget
import com.huddle.core.session.OfflineReason
import com.huddle.core.session.StudentPhase
import com.huddle.core.session.StudentSession
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** Runs the real host and student engines against each other. Only the radio and database are fakes. */
class SessionTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val air = FakeAir()
    private val temp: File = Files.createTempDirectory("huddle").toFile()
    private val code = "K7MPQ2"

    @After
    fun tearDown() {
        scope.cancel()
        temp.deleteRecursively()
    }

    private inner class HostPhone(auto: Boolean = true, lifetime: Long = 60_000) {
        val radio = FakeTransport(air, "teacher")
        val rooms = FakeRooms()
        val members = FakeMembers()
        val messages = FakeMessages()
        val room = Room(
            "RMQ7RMQ7", "Physics", "Mr Khan", Role.HOST, code, "Mr Khan", null,
            System.currentTimeMillis(), System.currentTimeMillis() + lifetime,
        )
        val session = HostSession(
            room, "teacher-device", radio, rooms, members, messages, FakeVault(File(temp, "host")),
            Clock(System::currentTimeMillis), scope,
        ) { auto }

        suspend fun start() = apply {
            rooms.save(room)
            session.start()
        }
    }

    private inner class StudentPhone(val id: String) {
        val radio = FakeTransport(air, "phone-$id")
        val rooms = FakeRooms()
        val messages = FakeMessages()
        val session = StudentSession(
            "device-$id-0000", radio, rooms, messages, FakeVault(File(temp, id)),
            Clock(System::currentTimeMillis), scope,
        )

        suspend fun join(target: JoinTarget = JoinTarget.ByCode(code), name: String = "Student $id") = apply {
            session.join(target, name)
        }

        suspend fun joined() = apply {
            join()
            until("$id connected") { session.phase.value == StudentPhase.Connected }
        }
    }

    private suspend fun until(what: String, timeout: Long = 8_000, check: suspend () -> Boolean) {
        val end = System.currentTimeMillis() + timeout
        while (!check()) {
            if (System.currentTimeMillis() > end) throw AssertionError("Timed out waiting for: $what")
            delay(10)
        }
    }

    private fun file(name: String, bytes: ByteArray): LocalFile {
        val file = File(temp, "source-$name").apply { writeBytes(bytes) }
        return LocalFile(file.path, name, "application/pdf", bytes.size.toLong(), sha256(bytes))
    }

    @Test
    fun codeJoinAnnouncementAndStudentMessage() = runBlocking {
        val host = HostPhone().start()
        val a = StudentPhone("a").joined()
        val b = StudentPhone("b").joined()

        val announcement = host.session.announce("Open page 40")!!
        until("both acked") {
            host.messages.deliveriesFor(announcement.id).let { d ->
                d.size == 2 && d.all { it.status == DeliveryStatus.RECEIVED }
            }
        }
        val question = a.session.send("I am lost", anonymous = true)!!
        until("teacher has it") { host.messages.find(question.id) != null }
        until("student sees received") {
            a.messages.delivery(question.id, StudentSession.HOST_ID)?.status == DeliveryStatus.RECEIVED
        }
        val atHost = host.messages.find(question.id)!!
        assertTrue(atHost.anonymous)
        assertEquals("Student a", atHost.senderName)
        delay(200)
        assertNull("classmates must never see student messages", b.messages.find(question.id))
        assertEquals(1, b.messages.list().size)
    }

    @Test
    fun teacherApprovesOrDeclines() = runBlocking {
        val host = HostPhone(auto = false).start()
        val a = StudentPhone("a").join(JoinTarget.ByRoom("RMQ7RMQ7"))
        until("a waiting") { a.session.phase.value == StudentPhase.WaitingForTeacher("1234") }
        val ask = host.session.state.value.asks.single()
        assertFalse(ask.hasCode)
        assertEquals("1234", ask.digits)
        assertNull("nothing can be sent before approval", a.session.send("early", false))
        host.session.approve(ask.endpointId)
        until("a in") { a.session.phase.value == StudentPhase.Connected }

        val b = StudentPhone("b").join()
        until("b asks") { host.session.state.value.asks.size == 1 }
        assertTrue(host.session.state.value.asks.single().hasCode)
        host.session.decline(host.session.state.value.asks.single().endpointId)
        until("b declined") { b.session.phase.value == StudentPhase.Rejected(RejectReason.DECLINED) }
    }

    @Test
    fun wrongQrCodeIsRejected() = runBlocking {
        HostPhone().start()
        val a = StudentPhone("a").join(JoinTarget.ByQr("RMQ7RMQ7", "AAAAAA"))
        until("rejected") { a.session.phase.value == StudentPhase.Rejected(RejectReason.BAD_CODE) }
    }

    @Test
    fun impostorHostIsDetected() = runBlocking {
        // Broadcasts the same room id but does not know the code, so it cannot prove itself.
        val fake = FakeTransport(air, "impostor")
        fake.setListener { event ->
            if (event is TransportEvent.BytesReceived && FrameCodec.decode(event.bytes) is Frame.JoinRequest) {
                runBlocking {
                    fake.sendBytes(
                        event.endpointId,
                        FrameCodec.encode(
                            Frame.JoinAccepted("RMQ7RMQ7", "Physics", "Mr Khan", "A", 1000, "t", ByteArray(32)),
                        ),
                    )
                }
            }
        }
        fake.startAdvertising(RoomAdvert.of("RMQ7RMQ7", code, "Physics", "Mr Khan").encode())
        val a = StudentPhone("a").join(JoinTarget.ByQr("RMQ7RMQ7", code))
        until("detected") { a.session.phase.value == StudentPhase.HostUnverified }
        assertTrue(a.rooms.rows.isEmpty())
    }

    @Test
    fun reconnectsAndCatchesUpBothWaysWithoutDuplicates() = runBlocking {
        val host = HostPhone(auto = false).start()
        val a = StudentPhone("a").join()
        until("asks") { host.session.state.value.asks.isNotEmpty() }
        host.session.approve(host.session.state.value.asks.single().endpointId)
        until("in") { a.session.phase.value == StudentPhase.Connected }

        a.radio.loseSignal()
        until("host notices") { host.session.state.value.connectedIds.isEmpty() }
        until("student notices") { a.session.phase.value is StudentPhase.Reconnecting }
        val missed = host.session.announce("Sent while you were away")!!
        val queued = a.session.send("Queued while offline", false)!!
        assertEquals(DeliveryStatus.PENDING, a.messages.delivery(queued.id, "host")!!.status)

        // No second approval: the resume token is enough.
        until("back") { a.session.phase.value == StudentPhase.Connected }
        until("caught up") { a.messages.find(missed.id) != null && host.messages.find(queued.id) != null }
        until("all confirmed") {
            host.messages.deliveriesFor(missed.id).all { it.status == DeliveryStatus.RECEIVED } &&
                a.messages.delivery(queued.id, "host")!!.status == DeliveryStatus.RECEIVED
        }
        assertEquals(1, a.messages.list().count { it.id == missed.id })
        assertEquals(1, host.members.rows.size)
    }

    @Test
    fun lostAcknowledgementStaysSentThenResolvesWithoutDuplicate() = runBlocking {
        val host = HostPhone().start()
        val a = StudentPhone("a").joined()
        air.swallow = { from, bytes -> from == "teacher" && FrameCodec.decode(bytes) is Frame.Ack }
        val message = a.session.send("Did you get this?", false)!!
        until("sent") { a.messages.delivery(message.id, "host")!!.status == DeliveryStatus.SENT }
        delay(200)
        assertEquals("sent must not be shown as received", DeliveryStatus.SENT, a.messages.delivery(message.id, "host")!!.status)

        air.swallow = { _, _ -> false }
        a.radio.loseSignal()
        until("received") { a.messages.delivery(message.id, "host")!!.status == DeliveryStatus.RECEIVED }
        assertEquals(1, host.messages.list().size)
    }

    @Test
    fun filesArriveVerifiedBothWays() = runBlocking {
        val host = HostPhone().start()
        val a = StudentPhone("a").joined()
        val bytes = ByteArray(100_000) { (it * 31).toByte() }
        val down = host.session.announce("", file("worksheet.pdf", bytes))!!
        val up = a.session.send("My homework", false, file("homework.pdf", bytes))!!
        until("student has file") { a.messages.find(down.id)?.attachment?.path != null }
        until("teacher has file") { host.messages.find(up.id)?.attachment?.path != null }
        assertTrue(File(a.messages.find(down.id)!!.attachment!!.path!!).readBytes().contentEquals(bytes))
        until("confirmed") { a.messages.delivery(up.id, "host")!!.status == DeliveryStatus.RECEIVED }
        until("progress cleared") { host.session.transfers.value.isEmpty() }
    }

    @Test
    fun corruptedFileFailsThenRetryWorks() = runBlocking {
        val host = HostPhone().start()
        val a = StudentPhone("a").joined()
        air.corruptFiles = true
        val message = host.session.announce("Notes", file("notes.pdf", ByteArray(5000) { 1 }))!!
        until("failed") { host.messages.deliveriesFor(message.id).single().status == DeliveryStatus.FAILED }
        assertNull(a.messages.find(message.id)!!.attachment!!.path)
        air.corruptFiles = false
        host.session.retry(message.id)
        until("ok") { host.messages.deliveriesFor(message.id).single().status == DeliveryStatus.RECEIVED }
        assertNotNull(a.messages.find(message.id)!!.attachment!!.path)
        assertEquals(1, a.messages.list().size)
    }

    @Test
    fun unsupportedFileTypeIsNeverSent() = runBlocking {
        val host = HostPhone().start()
        assertNull(host.session.announce("", file("game.apk", ByteArray(10))))
        assertNull(host.session.announce("   "))
        assertTrue(host.messages.list().isEmpty())
    }

    @Test
    fun endingTheRoomClosesStudentsAndKeepsHistory() = runBlocking {
        val host = HostPhone().start()
        val a = StudentPhone("a").joined()
        host.session.announce("Last one")
        until("got it") { a.messages.list().size == 1 }
        host.session.close()
        until("closed") { a.session.phase.value == StudentPhase.Closed(CloseReason.ENDED) }
        assertEquals(1, a.messages.list().size)
        assertNotNull(a.rooms.find("RMQ7RMQ7")!!.endedAt)
        assertNull("nothing can be sent to an ended room", a.session.send("hello?", false))
        assertNull(host.session.announce("hello?"))
    }

    @Test
    fun hostVanishingIsReportedAsOfflineNotFaked() = runBlocking {
        val host = HostPhone().start()
        val a = StudentPhone("a").joined()
        host.session.pause()
        until("reconnecting") { a.session.phase.value is StudentPhase.Reconnecting }
        val queued = a.session.send("Anyone there?", false)!!
        delay(300)
        assertEquals(DeliveryStatus.PENDING, a.messages.delivery(queued.id, "host")!!.status)
        assertNull("the room itself is not ended", a.rooms.find("RMQ7RMQ7")!!.endedAt)
    }

    @Test
    fun sessionExpiresOnBothSides() = runBlocking {
        val host = HostPhone(lifetime = 1500).start()
        val a = StudentPhone("a").joined()
        until("host expired") { host.session.state.value.closed == CloseReason.EXPIRED }
        until("student expired") { a.session.phase.value == StudentPhase.Closed(CloseReason.EXPIRED) }
        val late = StudentPhone("b").join()
        delay(300)
        assertFalse(late.session.phase.value == StudentPhase.Connected)
    }

    @Test
    fun removedStudentCannotReturnUntilAllowed() = runBlocking {
        val host = HostPhone().start()
        val a = StudentPhone("a").joined()
        host.session.remove("device-a-0000")
        until("removed") { a.session.phase.value == StudentPhase.Closed(CloseReason.REMOVED) }
        assertEquals(MemberState.REMOVED, host.members.rows.values.single().state)
        a.join()
        until("rejected") { a.session.phase.value == StudentPhase.Rejected(RejectReason.REMOVED) }
        host.session.allowBack("device-a-0000")
        a.joined()
        Unit
    }

    @Test
    fun sameNamesAreToldApartAndLateJoinersCatchUp() = runBlocking {
        val host = HostPhone().start()
        val a = StudentPhone("a").join(name = "Ali")
        until("a in") { a.session.phase.value == StudentPhase.Connected }
        host.session.announce("First")
        val b = StudentPhone("b").join(name = "ali")
        until("b in") { b.session.phase.value == StudentPhase.Connected }
        assertEquals("ali (2)", b.session.room.value!!.selfName)
        until("b caught up") { b.messages.list().size == 1 }
    }

    @Test
    fun radioProblemsAreReported() = runBlocking {
        val host = HostPhone()
        host.radio.problem = TransportProblem.BLUETOOTH_OFF
        host.start()
        assertEquals(TransportProblem.BLUETOOTH_OFF, host.session.state.value.problem)
        assertFalse(host.session.state.value.broadcasting)
        host.radio.problem = null
        host.session.broadcast()
        assertTrue(host.session.state.value.broadcasting)

        val a = StudentPhone("a")
        a.radio.problem = TransportProblem.PERMISSION_MISSING
        a.join()
        until("offline") {
            a.session.phase.value ==
                StudentPhase.Offline(OfflineReason.RADIO_PROBLEM, TransportProblem.PERMISSION_MISSING)
        }
    }

    @Test
    fun savedRoomReconnectsAfterAppRestart() = runBlocking {
        val host = HostPhone(auto = false).start()
        val a = StudentPhone("a").join()
        until("asks") { host.session.state.value.asks.isNotEmpty() }
        host.session.approve(host.session.state.value.asks.single().endpointId)
        until("in") { a.session.phase.value == StudentPhase.Connected }
        a.radio.loseSignal()
        a.radio.setListener(null)

        val restarted = StudentSession(
            "device-a-0000", a.radio, a.rooms, a.messages, FakeVault(temp), Clock(System::currentTimeMillis), scope,
        )
        restarted.resume(a.rooms.find("RMQ7RMQ7")!!)
        until("back without approval") { restarted.phase.value == StudentPhase.Connected }
        assertTrue(host.session.state.value.asks.isEmpty())
    }

    @Test
    fun declinedStudentCanAskAgain() = runBlocking {
        val host = HostPhone(auto = false).start()
        val a = StudentPhone("a").join()
        until("asks") { host.session.state.value.asks.isNotEmpty() }
        host.session.decline(host.session.state.value.asks.single().endpointId)
        until("declined") { a.session.phase.value == StudentPhase.Rejected(RejectReason.DECLINED) }
        a.session.retryConnection()
        until("asks again") { host.session.state.value.asks.isNotEmpty() }
        host.session.approve(host.session.state.value.asks.single().endpointId)
        until("in") { a.session.phase.value == StudentPhase.Connected }
    }

    @Test
    fun removedStudentReopensSavedRoomOnceAllowed() = runBlocking {
        val host = HostPhone().start()
        val a = StudentPhone("a").joined()
        host.session.remove("device-a-0000")
        until("removed") { a.session.phase.value == StudentPhase.Closed(CloseReason.REMOVED) }
        host.session.allowBack("device-a-0000")
        val again = StudentSession(
            "device-a-0000", a.radio, a.rooms, a.messages, FakeVault(temp), Clock(System::currentTimeMillis), scope,
        )
        again.resume(a.rooms.find("RMQ7RMQ7")!!)
        until("back") { again.phase.value == StudentPhase.Connected }
    }
}
