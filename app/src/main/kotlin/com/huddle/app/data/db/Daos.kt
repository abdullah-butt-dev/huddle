package com.huddle.app.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import com.huddle.core.model.DeliveryStatus
import com.huddle.core.model.Presence
import kotlinx.coroutines.flow.Flow

@Dao
interface RoomDao {
    @Query("SELECT * FROM rooms WHERE id = :id")
    suspend fun find(id: String): RoomEntity?

    @Query("SELECT * FROM rooms WHERE id = :id")
    fun observe(id: String): Flow<RoomEntity?>

    @Query("SELECT * FROM rooms ORDER BY createdAt DESC LIMIT 50")
    fun observeAll(): Flow<List<RoomEntity>>

    // Upsert, not REPLACE. REPLACE deletes the row first and would cascade to every message.
    @Upsert
    suspend fun save(room: RoomEntity)

    @Query("UPDATE rooms SET endedAt = :at WHERE id = :id AND endedAt IS NULL")
    suspend fun markEnded(id: String, at: Long)

    @Query("SELECT id FROM rooms WHERE endedAt IS NOT NULL OR expiresAt <= :now")
    suspend fun finishedIds(now: Long): List<String>

    @Query("DELETE FROM rooms WHERE id IN (:ids)")
    suspend fun delete(ids: List<String>)
}

@Dao
interface MemberDao {
    @Query("SELECT * FROM members WHERE roomId = :roomId AND deviceId = :deviceId")
    suspend fun find(roomId: String, deviceId: String): MemberEntity?

    @Query("SELECT * FROM members WHERE roomId = :roomId ORDER BY name COLLATE NOCASE")
    suspend fun all(roomId: String): List<MemberEntity>

    @Query("SELECT * FROM members WHERE roomId = :roomId ORDER BY name COLLATE NOCASE")
    fun observe(roomId: String): Flow<List<MemberEntity>>

    @Upsert
    suspend fun save(member: MemberEntity)

    @Query("UPDATE members SET lastSeenAt = :at WHERE roomId = :roomId AND deviceId = :deviceId")
    suspend fun touch(roomId: String, deviceId: String, at: Long)

    @Query("UPDATE members SET presence = :presence WHERE roomId = :roomId AND deviceId = :deviceId")
    suspend fun setPresence(roomId: String, deviceId: String, presence: Presence)
}

@Dao
interface MessageDao {
    /** Returns -1 when the id already exists. */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIfNew(message: MessageEntity): Long

    @Query("SELECT * FROM messages WHERE id = :id")
    suspend fun find(id: String): MessageEntity?

    @Query("UPDATE messages SET file_path = :path WHERE id = :messageId")
    suspend fun setAttachmentPath(messageId: String, path: String)

    @Transaction
    @Query("SELECT * FROM messages WHERE roomId = :roomId ORDER BY storedAt, id")
    fun observe(roomId: String): Flow<List<MessageWithDeliveries>>

    @Query("SELECT * FROM messages WHERE roomId = :roomId AND file_name IS NOT NULL ORDER BY storedAt DESC")
    fun observeFiles(roomId: String): Flow<List<MessageEntity>>

    @Query("SELECT * FROM messages WHERE roomId = :roomId AND kind = 'ANNOUNCEMENT' AND outgoing = 1 ORDER BY storedAt")
    suspend fun announcements(roomId: String): List<MessageEntity>

    @Query(
        """
        SELECT messages.* FROM messages
        INNER JOIN deliveries ON deliveries.messageId = messages.id
        WHERE messages.roomId = :roomId
          AND deliveries.recipientId = :recipientId
          AND deliveries.status != 'RECEIVED'
        ORDER BY messages.storedAt
        """,
    )
    suspend fun undelivered(roomId: String, recipientId: String): List<MessageEntity>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun addDelivery(delivery: DeliveryEntity)

    @Query("SELECT * FROM deliveries WHERE messageId = :messageId AND recipientId = :recipientId")
    suspend fun delivery(messageId: String, recipientId: String): DeliveryEntity?

    @Query("SELECT * FROM deliveries WHERE messageId = :messageId")
    suspend fun deliveriesFor(messageId: String): List<DeliveryEntity>

    @Query("UPDATE deliveries SET status = :status WHERE messageId = :messageId AND recipientId = :recipientId")
    suspend fun setDelivery(messageId: String, recipientId: String, status: DeliveryStatus)
}
