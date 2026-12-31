package com.huddle.app.ui.chat

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Done
import androidx.compose.material.icons.filled.DoneAll
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.huddle.app.data.ChatItem
import com.huddle.app.ui.components.Avatar
import com.huddle.app.ui.components.clockTime
import com.huddle.app.ui.components.fileSize
import com.huddle.core.model.Attachment
import com.huddle.core.model.DeliveryStatus
import com.huddle.core.model.DeliverySummary
import com.huddle.core.model.MessageKind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
fun MessageBubble(
    item: ChatItem,
    viewerIsHost: Boolean,
    startsGroup: Boolean,
    endsGroup: Boolean,
    progress: Float?,
    onOpen: () -> Unit,
    onRetry: () -> Unit,
) {
    val message = item.message
    val colors = MaterialTheme.colorScheme
    val mine = message.outgoing
    val announcement = message.kind == MessageKind.ANNOUNCEMENT
    var revealed by rememberSaveable(message.id) { mutableStateOf(false) }
    val hidden = message.anonymous && !mine && !revealed
    val (container, content) = when {
        mine -> colors.primary to colors.onPrimary
        announcement -> colors.primaryContainer to colors.onPrimaryContainer
        else -> colors.surfaceContainerHigh to colors.onSurface
    }
    Row(
        Modifier
            .fillMaxWidth()
            .padding(top = if (startsGroup) 12.dp else 3.dp),
        horizontalArrangement = if (mine) Arrangement.End else Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.Bottom,
    ) {
        if (!mine) {
            // Keeps grouped bubbles in line with the one that shows the avatar.
            if (endsGroup) Avatar(if (hidden) "?" else message.senderName) else Spacer(Modifier.size(42.dp))
        }
        Column(
            Modifier.widthIn(max = 300.dp),
            horizontalAlignment = if (mine) Alignment.End else Alignment.Start,
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            if (startsGroup && !mine) SenderName(item, viewerIsHost, revealed) { revealed = !revealed }
            Surface(shape = bubbleShape(mine, endsGroup), color = container, contentColor = content) {
                Column(
                    Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    message.attachment?.let { AttachmentCard(it, mine, progress, onOpen) }
                    if (message.text.isNotEmpty()) {
                        SelectionContainer { Text(message.text, style = MaterialTheme.typography.bodyLarge) }
                    }
                }
            }
            if (endsGroup || item.delivery?.overall != DeliveryStatus.RECEIVED) {
                Row(
                    Modifier.padding(horizontal = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (mine && message.anonymous) {
                        Icon(Icons.Filled.VisibilityOff, "Sent anonymously", Modifier.size(14.dp), tint = colors.onSurfaceVariant)
                    }
                    Text(clockTime(message.sentAt), style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
                    item.delivery?.let { DeliveryLabel(it, viewerIsHost, onRetry) }
                }
            }
        }
    }
}

/** The last bubble in a group points at its sender. */
private fun bubbleShape(mine: Boolean, endsGroup: Boolean) = RoundedCornerShape(
    topStart = 18.dp,
    topEnd = 18.dp,
    bottomEnd = if (mine && endsGroup) 4.dp else 18.dp,
    bottomStart = if (!mine && endsGroup) 4.dp else 18.dp,
)

/** The teacher's screen may be on a projector, so an anonymous sender stays hidden until tapped. */
@Composable
private fun SenderName(item: ChatItem, viewerIsHost: Boolean, revealed: Boolean, onToggle: () -> Unit) {
    val message = item.message
    val label = when {
        message.kind == MessageKind.ANNOUNCEMENT -> "${message.senderName}, to everyone"
        !message.anonymous -> message.senderName
        revealed -> "${message.senderName}. Tap to hide"
        else -> "Anonymous. Tap to see who"
    }
    val canReveal = viewerIsHost && message.anonymous
    Text(
        label,
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.primary,
        modifier = if (canReveal) Modifier.clickable(onClick = onToggle).padding(vertical = 6.dp) else Modifier,
    )
}

@Composable
private fun DeliveryLabel(delivery: DeliverySummary, viewerIsHost: Boolean, onRetry: () -> Unit) {
    if (delivery.total == 0) {
        Text("No students yet", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        return
    }
    val status = delivery.overall
    val icon = when (status) {
        DeliveryStatus.PENDING -> Icons.Filled.Schedule
        DeliveryStatus.SENT -> Icons.Filled.Done
        DeliveryStatus.RECEIVED -> Icons.Filled.DoneAll
        DeliveryStatus.FAILED -> Icons.Filled.ErrorOutline
    }
    val word = when (status) {
        DeliveryStatus.PENDING -> "Waiting"
        DeliveryStatus.SENT -> "Sent"
        DeliveryStatus.RECEIVED -> "Received"
        DeliveryStatus.FAILED -> "Failed. Tap to retry"
    }
    val text = if (viewerIsHost && status != DeliveryStatus.FAILED) {
        "Received by ${delivery.received} of ${delivery.total}"
    } else {
        word
    }
    val failed = status == DeliveryStatus.FAILED
    val tint = if (failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
    Row(
        if (failed) Modifier.clickable(onClick = onRetry).padding(vertical = 8.dp) else Modifier,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, Modifier.size(14.dp), tint = tint)
        Text(text, style = MaterialTheme.typography.labelSmall, color = tint)
    }
}

@Composable
private fun AttachmentCard(file: Attachment, outgoing: Boolean, progress: Float?, onOpen: () -> Unit) {
    val ready = file.path != null
    Column(
        Modifier
            .clip(MaterialTheme.shapes.small)
            .clickable(enabled = ready, onClick = onOpen),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (file.mime.startsWith("image/")) file.path?.let { Thumbnail(it, file.name) }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(fileIcon(file.mime), null)
            Column {
                Text(file.name, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val status = when {
                    progress != null -> (if (outgoing) "Sending " else "Receiving ") + "${(progress * 100).toInt()}%"
                    ready -> fileSize(file.size)
                    else -> "Not received yet"
                }
                Text(status, style = MaterialTheme.typography.labelSmall)
            }
        }
        if (progress != null) LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth(), color = LocalContentColor.current)
    }
}

fun fileIcon(mime: String): ImageVector = when {
    mime.startsWith("image/") -> Icons.Filled.Image
    mime == "application/pdf" -> Icons.Filled.PictureAsPdf
    else -> Icons.Filled.Description
}

@Composable
private fun Thumbnail(path: String, name: String) {
    val image by produceState<ImageBitmap?>(null, path) {
        value = withContext(Dispatchers.IO) { decodeSmall(path)?.asImageBitmap() }
    }
    image?.let {
        Image(
            it,
            name,
            Modifier
                .fillMaxWidth()
                .heightIn(max = 220.dp)
                .clip(MaterialTheme.shapes.small),
            contentScale = ContentScale.Crop,
        )
    }
}

/** Reads the size first, then loads a reduced copy, so a huge photo cannot exhaust memory. */
private fun decodeSmall(path: String): Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(path, bounds)
    val longest = maxOf(bounds.outWidth, bounds.outHeight)
    if (longest <= 0) return null
    var sample = 1
    while (longest / (sample * 2) >= 800) sample *= 2
    return BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = sample })
}
