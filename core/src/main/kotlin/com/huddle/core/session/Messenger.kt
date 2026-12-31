package com.huddle.core.session

import com.huddle.core.model.Attachment
import com.huddle.core.model.DeliveryStatus
import com.huddle.core.model.LocalFile
import com.huddle.core.model.Message
import com.huddle.core.model.MessageKind
import com.huddle.core.model.Transfer
import com.huddle.core.port.Clock
import com.huddle.core.port.FileVault
import com.huddle.core.port.IncomingFile
import com.huddle.core.port.MessageRepository
import com.huddle.core.port.Transport
import com.huddle.core.port.TransportEvent
import com.huddle.core.port.TransportException
import com.huddle.core.protocol.FileOffer
import com.huddle.core.protocol.Frame
import com.huddle.core.protocol.FrameCodec
import com.huddle.core.rules.DeliveryRules
import com.huddle.core.rules.FileRules
import com.huddle.core.rules.Validation
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.io.IOException
import java.util.UUID

/**
 * Sending, receiving, acknowledging and de-duplicating messages and files. Shared by both roles.
 * Every function expects the owning session to hold [lock], except the file save it launches.
 */
internal class Messenger(
    private val roomId: String,
    private val transport: Transport,
    private val messages: MessageRepository,
    private val files: FileVault,
    private val clock: Clock,
    private val scope: CoroutineScope,
    private val lock: Mutex,
) {
    private data class Outgoing(val messageId: String, val recipientId: String, val endpointId: String)
    private data class Key(val endpointId: String, val payloadId: Long)
    private class Expected(val messageId: String, val senderId: String, val offer: FileOffer, val safeName: String)

    private val outgoing = mutableMapOf<Long, Outgoing>()
    private val expected = mutableMapOf<Key, Expected>()
    private val early = mutableMapOf<Key, IncomingFile>()

    private val _transfers = MutableStateFlow<Map<Long, Transfer>>(emptyMap())
    val transfers: StateFlow<Map<Long, Transfer>> = _transfers.asStateFlow()

    suspend fun compose(
        kind: MessageKind,
        senderId: String,
        senderName: String,
        text: String,
        anonymous: Boolean,
        file: LocalFile?,
    ): Message? {
        val clean = Validation.messageText(text) ?: return null
        if (clean.isEmpty() && file == null) return null
        if (file != null && !FileRules.isAcceptable(file.name, file.size)) return null
        val now = clock.now()
        val message = Message(
            id = UUID.randomUUID().toString(),
            roomId = roomId,
            kind = kind,
            outgoing = true,
            senderId = senderId,
            senderName = senderName,
            anonymous = anonymous,
            text = clean,
            sentAt = now,
            storedAt = now,
            attachment = file?.let { Attachment(it.name, it.mime, it.size, it.sha256, it.path) },
        )
        messages.insertIfNew(message)
        return message
    }

    suspend fun push(message: Message, endpointId: String, recipientId: String) {
        if (outgoing.values.any { it.messageId == message.id && it.endpointId == endpointId }) return
        try {
            val attachment = message.attachment
            if (attachment == null) {
                val payloadId = transport.sendBytes(endpointId, FrameCodec.encode(message.toFrame(null)))
                outgoing[payloadId] = Outgoing(message.id, recipientId, endpointId)
            } else {
                val file = attachment.path?.let(::File)
                if (file == null || !file.exists()) {
                    advance(message.id, recipientId, DeliveryStatus.FAILED)
                    return
                }
                val payloadId = transport.prepareFile(file)
                val offer = with(attachment) { FileOffer(payloadId, name, mime, size, sha256) }
                transport.sendBytes(endpointId, FrameCodec.encode(message.toFrame(offer)))
                transport.sendPrepared(endpointId, payloadId)
                outgoing[payloadId] = Outgoing(message.id, recipientId, endpointId)
            }
        } catch (e: TransportException) {
            advance(message.id, recipientId, DeliveryStatus.FAILED)
        }
    }

    suspend fun flush(endpointId: String, recipientId: String) {
        messages.undelivered(roomId, recipientId).forEach { push(it, endpointId, recipientId) }
    }

    suspend fun retry(messageId: String, endpointFor: (recipientId: String) -> String?) {
        val message = messages.find(messageId)?.takeIf { it.outgoing && it.roomId == roomId } ?: return
        messages.deliveriesFor(messageId)
            .filter { it.status == DeliveryStatus.FAILED || it.status == DeliveryStatus.PENDING }
            .forEach { delivery ->
                advance(messageId, delivery.recipientId, DeliveryStatus.PENDING)
                endpointFor(delivery.recipientId)?.let { push(message, it, delivery.recipientId) }
            }
    }

    suspend fun onAck(messageId: String, recipientId: String) =
        advance(messageId, recipientId, DeliveryStatus.RECEIVED)

    suspend fun onNack(messageId: String, recipientId: String) =
        advance(messageId, recipientId, DeliveryStatus.FAILED)

    suspend fun onChat(
        frame: Frame.Chat,
        endpointId: String,
        senderId: String,
        senderName: String,
        allowed: MessageKind,
    ) {
        val text = Validation.messageText(frame.text)
        val offer = frame.file
        if (frame.kind != allowed || frame.id.length !in 8..64 || text == null || (text.isEmpty() && offer == null)) {
            return
        }
        val safeName = offer?.let { FileRules.safeName(it.name) }
        if (offer != null && safeName != null && !FileRules.isAcceptable(safeName, offer.size)) {
            transport.cancel(offer.payloadId)
            early.remove(Key(endpointId, offer.payloadId))?.discard()
            reply(endpointId, Frame.Nack(frame.id))
            return
        }

        val now = clock.now()
        val isNew = messages.insertIfNew(
            Message(
                id = frame.id,
                roomId = roomId,
                kind = frame.kind,
                outgoing = false,
                senderId = senderId,
                senderName = senderName,
                anonymous = frame.anonymous,
                text = text,
                sentAt = frame.sentAt.coerceAtMost(now),
                storedAt = now,
                attachment = if (offer != null && safeName != null) {
                    Attachment(safeName, FileRules.mimeFor(safeName).orEmpty(), offer.size, offer.sha256, null)
                } else {
                    null
                },
            ),
        )
        val stored = messages.find(frame.id) ?: return
        // An id that belongs to someone else's message is never acknowledged or overwritten.
        if (!isNew && (stored.outgoing || stored.senderId != senderId || stored.roomId != roomId)) return

        val attachment = stored.attachment
        if (offer == null || attachment == null) {
            reply(endpointId, Frame.Ack(frame.id))
            return
        }
        val key = Key(endpointId, offer.payloadId)
        if (attachment.path != null) {
            // Already have it. The sender just never saw our acknowledgement.
            transport.cancel(offer.payloadId)
            early.remove(key)?.discard()
            reply(endpointId, Frame.Ack(frame.id))
            return
        }
        val item = Expected(frame.id, senderId, offer, attachment.name)
        expected[key] = item
        early.remove(key)?.let { save(key, item, it) }
    }

    suspend fun onFile(event: TransportEvent.FileReceived) {
        val key = Key(event.endpointId, event.payloadId)
        val item = expected[key]
        if (item == null) early[key] = event.file else save(key, item, event.file)
    }

    suspend fun onProgress(event: TransportEvent.Progress, peerId: String) {
        val out = outgoing[event.payloadId]?.takeIf { it.endpointId == event.endpointId }
        val key = Key(event.endpointId, event.payloadId)
        when (event.state) {
            TransportEvent.Progress.State.RUNNING -> {
                if (out == null && event.total > FileRules.MAX_BYTES) {
                    transport.cancel(event.payloadId)
                    return
                }
                val messageId = out?.messageId ?: expected[key]?.messageId ?: return
                val transfer = Transfer(messageId, peerId, event.bytes, event.total, out != null)
                _transfers.update { it + (event.payloadId to transfer) }
            }
            TransportEvent.Progress.State.SUCCESS -> {
                _transfers.update { it - event.payloadId }
                if (out != null) {
                    outgoing.remove(event.payloadId)
                    advance(out.messageId, out.recipientId, DeliveryStatus.SENT)
                }
            }
            TransportEvent.Progress.State.FAILED -> {
                _transfers.update { it - event.payloadId }
                expected.remove(key)
                if (out != null) {
                    outgoing.remove(event.payloadId)
                    advance(out.messageId, out.recipientId, DeliveryStatus.FAILED)
                }
            }
        }
    }

    /** Nothing in flight on a dead connection counts as sent. It goes back to waiting. */
    suspend fun onEndpointGone(endpointId: String) {
        val lost = outgoing.filterValues { it.endpointId == endpointId }
        lost.forEach { (payloadId, item) ->
            outgoing.remove(payloadId)
            advance(item.messageId, item.recipientId, DeliveryStatus.PENDING)
        }
        val dead = expected.keys.filter { it.endpointId == endpointId }
        dead.forEach(expected::remove)
        early.keys.filter { it.endpointId == endpointId }.forEach { early.remove(it)?.discard() }
        _transfers.update { current -> current - lost.keys - dead.map { it.payloadId }.toSet() }
    }

    private fun save(key: Key, item: Expected, incoming: IncomingFile) {
        scope.launch {
            val target = files.incomingTarget(roomId, item.messageId, item.safeName)
            val intact = try {
                incoming.saveTo(target) == item.offer.sha256 && target.length() == item.offer.size
            } catch (e: CancellationException) {
                throw e
            } catch (e: IOException) {
                false
            }
            lock.withLock {
                expected.remove(key)
                if (intact) {
                    messages.setAttachmentPath(item.messageId, target.path)
                    reply(key.endpointId, Frame.Ack(item.messageId))
                } else {
                    target.delete()
                    reply(key.endpointId, Frame.Nack(item.messageId))
                }
            }
        }
    }

    private suspend fun advance(messageId: String, recipientId: String, status: DeliveryStatus) {
        val current = messages.delivery(messageId, recipientId)?.status ?: return
        val next = DeliveryRules.next(current, status)
        if (next != current) messages.setDelivery(messageId, recipientId, next)
    }

    private suspend fun reply(endpointId: String, frame: Frame) {
        try {
            transport.sendBytes(endpointId, FrameCodec.encode(frame))
        } catch (e: TransportException) {
            // The connection is gone. The sender will offer the message again after reconnecting.
        }
    }

    private fun Message.toFrame(offer: FileOffer?) = Frame.Chat(id, kind, text, anonymous, sentAt, offer)
}
