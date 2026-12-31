package com.huddle.app.ui.files

import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.huddle.app.di.AppContainer
import com.huddle.app.files.FileStore
import com.huddle.app.ui.chat.fileIcon
import com.huddle.app.ui.components.HuddleTopBar
import com.huddle.app.ui.components.StateMessage
import com.huddle.app.ui.components.dateTime
import com.huddle.app.ui.components.fileSize
import com.huddle.core.model.Message
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn

class FilesViewModel(container: AppContainer, roomId: String) : ViewModel() {
    /** Null while loading. */
    val files: StateFlow<List<Message>?> = container.messages.observeFiles(roomId)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
}

@Composable
fun FilesScreen(viewModel: FilesViewModel, store: FileStore, onBack: () -> Unit) {
    val files by viewModel.files.collectAsStateWithLifecycle()
    val context = LocalContext.current
    Scaffold(topBar = { HuddleTopBar("Shared files", onBack) }) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            val list = files
            when {
                list == null -> StateMessage("Loading files", loading = true)
                list.isEmpty() -> StateMessage(
                    "No files yet",
                    body = "Images, PDFs and documents shared in this room stay here, even offline.",
                    icon = Icons.Filled.Folder,
                )
                else -> LazyColumn {
                    items(list, key = { it.id }) { message ->
                        FileRow(message) {
                            val opened = message.attachment?.let { store.open(context, it) } ?: false
                            if (!opened) {
                                Toast.makeText(context, "No app on this phone can open this file", Toast.LENGTH_SHORT).show()
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FileRow(message: Message, onOpen: () -> Unit) {
    val file = message.attachment ?: return
    val ready = file.path != null
    val from = when {
        message.outgoing -> "Sent by you"
        message.anonymous -> "From an anonymous student"
        else -> "From ${message.senderName}"
    }
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(enabled = ready, onClick = onOpen)
            .padding(horizontal = 20.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(fileIcon(file.mime), null, tint = MaterialTheme.colorScheme.primary)
        Column {
            Text(file.name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                if (ready) "$from  ·  ${fileSize(file.size)}  ·  ${dateTime(message.storedAt)}" else "$from  ·  Not received yet",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
