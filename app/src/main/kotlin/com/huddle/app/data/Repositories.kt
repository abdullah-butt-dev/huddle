package com.huddle.app.data

import com.huddle.app.data.db.DeliveryEntity
import com.huddle.app.data.db.MemberDao
import com.huddle.app.data.db.MessageDao
import com.huddle.app.data.db.RoomDao
import com.huddle.app.data.db.toEntity
import com.huddle.app.data.db.toModel
import com.huddle.core.model.DeliveryStatus
import com.huddle.core.model.DeliverySummary
import com.huddle.core.model.Member
import com.huddle.core.model.Message
import com.huddle.core.model.Presence
import com.huddle.core.model.Room
import com.huddle.core.port.MemberRepository
import com.huddle.core.port.MessageRepository
import com.huddle.core.port.RoomRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

class LocalRooms(private val dao: RoomDao) : RoomRepository {
    override suspend fun find(id: String) = dao.find(id)?.toModel()
    override suspend fun save(room: Room) = dao.save(room.toEntity())
    override suspend fun markEnded(id: String, at: Long) = dao.markEnded(id, at)

    fun observe(id: String): Flow<Room?> = dao.observe(id).map { it?.toModel() }
    fun observeAll(): Flow<List<Room>> = dao.observeAll().map { rows -> rows.map { it.toModel() } }

    /** Returns the ids that were deleted, so their files can go too. */
    suspend fun deleteFinished(now: Long, keep: String?): List<String> {
        val ids = dao.finishedIds(now).filter { it != keep }
        dao.delete(ids)
        return ids
    }
}

class LocalMembers(private val dao: MemberDao) : MemberRepository {
    override suspend fun find(roomId: String, deviceId: String) = dao.find(roomId, deviceId)?.toModel()
    override suspend fun all(roomId: String) = dao.all(roomId).map { it.toModel() }
    override suspend fun save(member: Member) = dao.save(member.toEntity())
    override suspend fun touch(roomId: String, deviceId: String, at: Long) = dao.touch(roomId, deviceId, at)

    fun observe(roomId: String): Flow<List<Member>> =
        dao.observe(roomId).map { rows -> rows.map { it.toModel() } }

    suspend fun setPresence(roomId: String, deviceId: String, presence: Presence) =
        dao.setPresence(roomId, deviceId, presence)
}

/** [delivery] is null for messages we received. */
data class ChatItem(val message: Message, val delivery: DeliverySummary?)

class LocalMessages(private val dao: MessageDao) : MessageRepository {
    override suspend fun insertIfNew(message: Message) = dao.insertIfNew(message.toEntity()) != -1L
    override suspend fun find(id: String) = dao.find(id)?.toModel()
    override suspend fun setAttachmentPath(messageId: String, path: String) =
        dao.setAttachmentPath(messageId, path)

    override suspend fun addDelivery(messageId: String, recipientId: String) =
        dao.addDelivery(DeliveryEntity(messageId, recipientId, DeliveryStatus.PENDING))

    override suspend fun delivery(messageId: String, recipientId: String) =
        dao.delivery(messageId, recipientId)?.toModel()

    override suspend fun setDelivery(messageId: String, recipientId: String, status: DeliveryStatus) =
        dao.setDelivery(messageId, recipientId, status)

    override suspend fun deliveriesFor(messageId: String) = dao.deliveriesFor(messageId).map { it.toModel() }
    override suspend fun undelivered(roomId: String, recipientId: String) =
        dao.undelivered(roomId, recipientId).map { it.toModel() }

    override suspend fun announcements(roomId: String) = dao.announcements(roomId).map { it.toModel() }

    fun observe(roomId: String): Flow<List<ChatItem>> = dao.observe(roomId).map { rows ->
        rows.map { row ->
            ChatItem(
                message = row.message.toModel(),
                delivery = if (row.message.outgoing) DeliverySummary.of(row.deliveries.map { it.status }) else null,
            )
        }
    }

    fun observeFiles(roomId: String): Flow<List<Message>> =
        dao.observeFiles(roomId).map { rows -> rows.map { it.toModel() } }
}
