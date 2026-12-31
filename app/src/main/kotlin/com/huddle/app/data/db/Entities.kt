package com.huddle.app.data.db

import androidx.room.ColumnInfo
import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import androidx.room.Relation
import com.huddle.core.model.Attachment
import com.huddle.core.model.Delivery
import com.huddle.core.model.DeliveryStatus
import com.huddle.core.model.Member
import com.huddle.core.model.MemberState
import com.huddle.core.model.Message
import com.huddle.core.model.MessageKind
import com.huddle.core.model.Presence
import com.huddle.core.model.Role
import com.huddle.core.model.Room

@Entity(tableName = "rooms")
data class RoomEntity(
    @PrimaryKey val id: String,
    val name: String,
    val hostName: String,
    val role: Role,
    val code: String?,
    val selfName: String,
    val resumeToken: String?,
    val createdAt: Long,
    val expiresAt: Long,
    val endedAt: Long?,
)

@Entity(
    tableName = "members",
    primaryKeys = ["roomId", "deviceId"],
    foreignKeys = [
        ForeignKey(
            entity = RoomEntity::class,
            parentColumns = ["id"],
            childColumns = ["roomId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
)
data class MemberEntity(
    val roomId: String,
    val deviceId: String,
    val name: String,
    val state: MemberState,
    val resumeToken: String,
    val firstJoinedAt: Long,
    val lastSeenAt: Long,
    val presence: Presence,
)

@Entity(
    tableName = "messages",
    foreignKeys = [
        ForeignKey(
            entity = RoomEntity::class,
            parentColumns = ["id"],
            childColumns = ["roomId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("roomId", "storedAt")],
)
data class MessageEntity(
    @PrimaryKey val id: String,
    val roomId: String,
    val kind: MessageKind,
    val outgoing: Boolean,
    val senderId: String,
    val senderName: String,
    val anonymous: Boolean,
    val text: String,
    val sentAt: Long,
    val storedAt: Long,
    @Embedded(prefix = "file_") val file: FileColumns?,
)

/** All null together when a message has no attachment. Only [path] can be null on its own. */
data class FileColumns(
    @ColumnInfo(name = "name") val name: String,
    @ColumnInfo(name = "mime") val mime: String,
    @ColumnInfo(name = "size") val size: Long,
    @ColumnInfo(name = "sha256") val sha256: String,
    @ColumnInfo(name = "path") val path: String?,
)

@Entity(
    tableName = "deliveries",
    primaryKeys = ["messageId", "recipientId"],
    foreignKeys = [
        ForeignKey(
            entity = MessageEntity::class,
            parentColumns = ["id"],
            childColumns = ["messageId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
)
data class DeliveryEntity(
    val messageId: String,
    val recipientId: String,
    val status: DeliveryStatus,
)

data class MessageWithDeliveries(
    @Embedded val message: MessageEntity,
    @Relation(parentColumn = "id", entityColumn = "messageId")
    val deliveries: List<DeliveryEntity>,
)

fun RoomEntity.toModel() =
    Room(id, name, hostName, role, code, selfName, resumeToken, createdAt, expiresAt, endedAt)

fun Room.toEntity() =
    RoomEntity(id, name, hostName, role, code, selfName, resumeToken, createdAt, expiresAt, endedAt)

fun MemberEntity.toModel() =
    Member(roomId, deviceId, name, state, resumeToken, firstJoinedAt, lastSeenAt, presence)

fun Member.toEntity() =
    MemberEntity(roomId, deviceId, name, state, resumeToken, firstJoinedAt, lastSeenAt, presence)

fun MessageEntity.toModel() = Message(
    id, roomId, kind, outgoing, senderId, senderName, anonymous, text, sentAt, storedAt,
    file?.let { Attachment(it.name, it.mime, it.size, it.sha256, it.path) },
)

fun Message.toEntity() = MessageEntity(
    id, roomId, kind, outgoing, senderId, senderName, anonymous, text, sentAt, storedAt,
    attachment?.let { FileColumns(it.name, it.mime, it.size, it.sha256, it.path) },
)

fun DeliveryEntity.toModel() = Delivery(messageId, recipientId, status)
