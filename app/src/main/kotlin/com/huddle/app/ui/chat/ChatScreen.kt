package com.huddle.app.ui.chat

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Campaign
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.HowToReg
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.huddle.app.data.ChatItem
import com.huddle.app.files.FileStore
import com.huddle.app.ui.components.HuddleTopBar
import com.huddle.app.ui.components.SecondaryButton
import com.huddle.app.ui.components.StateMessage
import com.huddle.app.ui.components.StatusBanner
import com.huddle.app.ui.components.Tone
import com.huddle.app.ui.components.dayLabel
import com.huddle.app.ui.components.dayOf
import com.huddle.app.ui.components.fileSize
import com.huddle.app.ui.join.TroubleshootPanel
import com.huddle.app.ui.join.closeText
import com.huddle.app.ui.join.offlineText
import com.huddle.app.ui.join.rejectText
import com.huddle.app.ui.room.HostBanner
import com.huddle.app.ui.setup.DeviceBanner
import com.huddle.core.model.Message
import com.huddle.core.model.MessageKind
import com.huddle.core.rules.FileRules
import com.huddle.core.session.StudentPhase
import kotlinx.coroutines.launch

private enum class Filter(val label: String) { ALL("All messages"), ANNOUNCEMENTS("Announcements"), STUDENTS("Student messages") }

@Composable
fun ChatScreen(
    viewModel: ChatViewModel,
    files: FileStore,
    onBack: () -> Unit,
    onWaitingRoom: () -> Unit,
    onAttendance: () -> Unit,
    onFiles: () -> Unit,
    onShowCode: () -> Unit,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val draft by viewModel.draft.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var readOffline by rememberSaveable { mutableStateOf(false) }
    var filter by rememberSaveable { mutableStateOf(Filter.ALL) }
    var confirmEnd by remember { mutableStateOf(false) }
    val phase = state.phase

    // A new interruption gets its own screen, even if the last one was dismissed.
    LaunchedEffect(phase) { if (phase == StudentPhase.Connected) readOffline = false }
    if (phase is StudentPhase.Offline && !readOffline) {
        InterruptionScreen(phase, state.items.size, onBack, viewModel::retryConnection) { readOffline = true }
        return
    }

    Scaffold(
        topBar = {
            HuddleTopBar(state.room?.name.orEmpty(), onBack, subtitle = subtitle(state)) {
                if (!state.isHost) IconButton(onClick = onFiles) { Icon(Icons.Filled.Folder, "Shared files") }
                ChatMenu(state, filter, { filter = it }) { confirmEnd = true }
            }
        },
        bottomBar = {
            when {
                !state.loaded -> Unit
                state.canWrite -> Composer(state, draft, viewModel)
                else -> ClosedNote(state)
            }
        },
    ) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            if (state.isHost) HostBanner(state.host, viewModel::retryConnection) else StudentBanner(phase, viewModel::retryConnection)
            if (state.isHost) HostTools(state, onWaitingRoom, onAttendance, onFiles, onShowCode)
            if (state.isHost && filter != Filter.ALL) {
                FilterChip(
                    selected = true,
                    onClick = { filter = Filter.ALL },
                    label = { Text("Only ${filter.label.lowercase()}. Show all") },
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
            }
            val shown = state.items.filter {
                !state.isHost || when (filter) {
                    Filter.ALL -> true
                    Filter.ANNOUNCEMENTS -> it.message.kind == MessageKind.ANNOUNCEMENT
                    Filter.STUDENTS -> it.message.kind == MessageKind.STUDENT_MESSAGE
                }
            }
            when {
                !state.loaded -> StateMessage("Loading messages", loading = true)
                shown.isEmpty() -> EmptyChat(state, viewModel::setText)
                else -> MessageList(shown, state, viewModel) { item ->
                    val opened = item.message.attachment?.let { files.open(context, it) } ?: false
                    if (!opened) Toast.makeText(context, "No app on this phone can open this file", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    if (confirmEnd) {
        AlertDialog(
            onDismissRequest = { confirmEnd = false },
            title = { Text(if (state.isHost) "End this room?" else "Leave this room?") },
            text = {
                Text(
                    if (state.isHost) {
                        "Every student is disconnected and the room can't be reopened. Messages stay saved."
                    } else {
                        "Messages stay saved on this phone. You can rejoin while the room is open."
                    },
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmEnd = false
                    viewModel.finish(onBack)
                }) { Text(if (state.isHost) "End room" else "Leave") }
            },
            dismissButton = { TextButton(onClick = { confirmEnd = false }) { Text("Cancel") } },
        )
    }
}

private fun subtitle(state: ChatState): String? {
    val room = state.room ?: return null
    if (!room.isLive(state.now)) return "Ended"
    if (state.isHost) {
        val host = state.host ?: return "Not live"
        return if (host.closed != null) "Ended" else "${host.connectedIds.size} connected"
    }
    return when (state.phase) {
        StudentPhase.Connected -> "Connected to ${room.hostName}"
        else -> "Not connected"
    }
}

/** Everything a teacher needs during a lesson, labelled and one tap away. */
@Composable
private fun HostTools(
    state: ChatState,
    onStudents: () -> Unit,
    onAttendance: () -> Unit,
    onFiles: () -> Unit,
    onInvite: () -> Unit,
) {
    val live = state.host != null && state.host.closed == null
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (live) {
            Tool("Students", Icons.Filled.Groups, Modifier.weight(1f), state.host?.asks.orEmpty().size, onStudents)
        }
        Tool("Attendance", Icons.Filled.HowToReg, Modifier.weight(1f), 0, onAttendance)
        Tool("Files", Icons.Filled.Folder, Modifier.weight(1f), 0, onFiles)
        if (live) Tool("Invite", Icons.Filled.QrCode2, Modifier.weight(1f), 0, onInvite)
    }
}

@Composable
private fun Tool(label: String, icon: ImageVector, modifier: Modifier, badge: Int, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        modifier = modifier,
        shape = MaterialTheme.shapes.medium,
        color = if (badge > 0) MaterialTheme.colorScheme.tertiaryContainer else MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Column(
            Modifier.padding(vertical = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Icon(icon, null, Modifier.size(22.dp))
            Text(
                if (badge > 0) "$badge waiting" else label,
                style = MaterialTheme.typography.labelMedium,
                maxLines = 1,
            )
        }
    }
}

/** A blank room is a hard place to start, so offer a first line to edit. */
@Composable
private fun EmptyChat(state: ChatState, onPick: (String) -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        StateMessage(
            if (state.isHost) "Say hello to your class" else "You're all set",
            body = if (state.isHost) {
                "Everyone sees what you post. Their replies come only to you."
            } else {
                "Announcements appear here. Only your teacher sees what you write."
            },
            icon = Icons.Filled.Campaign,
        )
        if (state.canWrite) {
            val starters = if (state.isHost) {
                listOf("Welcome, everyone!", "Please open your books", "Any questions so far?")
            } else {
                listOf("I have a question", "Could you repeat that?", "I've finished")
            }
            starters.forEach { FilterChip(selected = false, onClick = { onPick(it) }, label = { Text(it) }) }
        }
    }
}

@Composable
private fun ChatMenu(state: ChatState, filter: Filter, onFilter: (Filter) -> Unit, onFinish: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    val live = if (state.isHost) state.host != null && state.host.closed == null else state.phase == StudentPhase.Connected
    val items = buildList<Pair<String, () -> Unit>> {
        if (state.isHost) {
            Filter.entries.filter { it != filter }.forEach { add("Show ${it.label.lowercase()}" to { onFilter(it) }) }
        }
        if (live) add((if (state.isHost) "End room" else "Leave room") to onFinish)
    }
    if (items.isEmpty()) return
    Box {
        IconButton(onClick = { open = true }) { Icon(Icons.Filled.MoreVert, "More") }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            items.forEach { (label, action) ->
                DropdownMenuItem(text = { Text(label) }, onClick = {
                    open = false
                    action()
                })
            }
        }
    }
}

@Composable
private fun StudentBanner(phase: StudentPhase?, onRetry: () -> Unit) {
    if (phase == null || phase is StudentPhase.Closed) {
        if (phase is StudentPhase.Closed) StatusBanner(closeText(phase.reason), Tone.WARNING)
        return
    }
    if (DeviceBanner("Messages will wait")) return
    when (phase) {
        StudentPhase.Idle, StudentPhase.Connected -> Unit
        StudentPhase.Searching, StudentPhase.Connecting ->
            StatusBanner("Looking for the room. Messages will wait", Tone.WARNING)
        is StudentPhase.Reconnecting ->
            StatusBanner("Connection lost. Reconnecting, messages will wait", Tone.WARNING)
        is StudentPhase.WaitingForTeacher ->
            StatusBanner("Waiting for your teacher. Your number is ${phase.digits}", Tone.WARNING)
        is StudentPhase.Offline -> StatusBanner("Offline. Showing saved messages", Tone.PROBLEM, "Retry", onRetry)
        is StudentPhase.Rejected -> StatusBanner(rejectText(phase.reason), Tone.PROBLEM, "Retry", onRetry)
        StudentPhase.HostUnverified ->
            StatusBanner("A phone nearby claimed to be this room but could not prove it", Tone.PROBLEM, "Retry", onRetry)
        is StudentPhase.Closed -> Unit
    }
}

@Composable
private fun ClosedNote(state: ChatState) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
        Text(
            if (state.room?.isLive(state.now) == false) {
                "This room has ended. Saved messages stay on this phone."
            } else {
                "Live messaging is not available. Saved messages stay on this phone."
            },
            Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(16.dp),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun MessageList(items: List<ChatItem>, state: ChatState, viewModel: ChatViewModel, onOpen: (ChatItem) -> Unit) {
    val list = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val newest = items.last()
    val scrolledUp by remember { derivedStateOf { list.firstVisibleItemIndex > 3 } }
    // Follow new messages, unless the person scrolled up to read.
    LaunchedEffect(newest.message.id) {
        if (newest.message.outgoing || list.firstVisibleItemIndex <= 1) list.animateScrollToItem(0)
    }
    val rows = items.asReversed()
    Box(Modifier.fillMaxSize()) {
        LazyColumn(
            Modifier.fillMaxSize(),
            state = list,
            reverseLayout = true,
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 12.dp),
        ) {
            itemsIndexed(rows, key = { _, item -> item.message.id }) { index, item ->
                val older = rows.getOrNull(index + 1)?.message
                val newer = rows.getOrNull(index - 1)?.message
                val day = dayOf(item.message.storedAt)
                val newDay = older == null || dayOf(older.storedAt) != day
                Column {
                    if (newDay) DayLabel(dayLabel(day))
                    MessageBubble(
                        item,
                        viewerIsHost = state.isHost,
                        startsGroup = newDay || !sameGroup(older, item.message),
                        endsGroup = !sameGroup(item.message, newer),
                        progress = state.transfers[item.message.id],
                        onOpen = { onOpen(item) },
                        onRetry = { viewModel.retryMessage(item.message.id) },
                    )
                }
            }
        }
        if (scrolledUp) {
            SmallFloatingActionButton(
                onClick = { scope.launch { list.animateScrollToItem(0) } },
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(16.dp),
            ) { Icon(Icons.Filled.KeyboardArrowDown, "Go to newest message") }
        }
    }
}

/** Messages from one person within a few minutes sit together under one name. */
private fun sameGroup(first: Message?, second: Message?): Boolean =
    first != null && second != null &&
        first.senderId == second.senderId &&
        first.anonymous == second.anonymous &&
        second.storedAt - first.storedAt < 5 * 60_000

@Composable
private fun DayLabel(text: String) {
    Box(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun Composer(state: ChatState, draft: Draft, viewModel: ChatViewModel) {
    var tray by remember { mutableStateOf(false) }
    val photo = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        uri?.let(viewModel::attach)
    }
    val document = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let(viewModel::attach)
    }
    val colors = MaterialTheme.colorScheme
    Surface(color = colors.surfaceContainerLow) {
        Column(
            Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding()
                .padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            draft.error?.let {
                Text(it, Modifier.padding(start = 8.dp), color = colors.error, style = MaterialTheme.typography.bodySmall)
            }
            if (!state.isHost) AnonymousSwitch(draft.anonymous, viewModel::toggleAnonymous)
            if (tray) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    AttachTile("Photo", Icons.Filled.Image, Modifier.weight(1f)) {
                        tray = false
                        photo.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                    }
                    AttachTile("PDF or document", Icons.Filled.Description, Modifier.weight(1f)) {
                        tray = false
                        document.launch(FileRules.mimeTypes.toTypedArray())
                    }
                }
            }
            draft.file?.let { file ->
                Surface(color = colors.secondaryContainer, shape = MaterialTheme.shapes.medium) {
                    Row(
                        Modifier.padding(start = 12.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(fileIcon(file.mime), null)
                        Column(Modifier.weight(1f)) {
                            Text(
                                file.name,
                                style = MaterialTheme.typography.bodyMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(fileSize(file.size), style = MaterialTheme.typography.labelSmall)
                        }
                        IconButton(onClick = viewModel::removeFile) { Icon(Icons.Filled.Close, "Remove file") }
                    }
                }
            }
            Row(verticalAlignment = Alignment.Bottom) {
                IconButton(onClick = { tray = !tray }, enabled = !draft.importing, modifier = Modifier.padding(bottom = 4.dp)) {
                    if (draft.importing) {
                        CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                    } else {
                        Icon(if (tray) Icons.Filled.Close else Icons.Filled.Add, if (tray) "Close" else "Attach a file")
                    }
                }
                OutlinedTextField(
                    value = draft.text,
                    onValueChange = viewModel::setText,
                    placeholder = { Text(if (state.isHost) "Announce to everyone" else "Message your teacher") },
                    shape = MaterialTheme.shapes.large,
                    maxLines = 5,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                    modifier = Modifier.weight(1f),
                )
                FilledIconButton(
                    onClick = viewModel::send,
                    enabled = !draft.importing && (draft.text.isNotBlank() || draft.file != null),
                    modifier = Modifier
                        .padding(start = 8.dp, bottom = 4.dp)
                        .size(48.dp),
                ) { Icon(Icons.AutoMirrored.Filled.Send, "Send") }
            }
        }
    }
}

/** Always says who will see the name, in both positions. */
@Composable
private fun AnonymousSwitch(anonymous: Boolean, onToggle: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .toggleable(value = anonymous, role = Role.Switch, onValueChange = { onToggle() })
            .padding(horizontal = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            if (anonymous) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
            null,
            Modifier.size(20.dp),
            tint = if (anonymous) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Column(Modifier.weight(1f)) {
            Text(if (anonymous) "Anonymous" else "Sending with your name", style = MaterialTheme.typography.labelMedium)
            Text(
                if (anonymous) "Hidden on screen. Your teacher can tap to see it" else "Only your teacher sees it",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(checked = anonymous, onCheckedChange = null)
    }
}

@Composable
private fun AttachTile(label: String, icon: ImageVector, modifier: Modifier, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        modifier = modifier,
        color = MaterialTheme.colorScheme.primaryContainer,
        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        shape = MaterialTheme.shapes.medium,
    ) {
        Row(
            Modifier.padding(14.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(icon, null)
            Text(label, style = MaterialTheme.typography.bodyMedium, maxLines = 1)
        }
    }
}

/** Live communication has stopped, and it says so plainly, with the fix on the same screen. */
@Composable
private fun InterruptionScreen(
    phase: StudentPhase.Offline,
    savedCount: Int,
    onBack: () -> Unit,
    onRetry: () -> Unit,
    onRead: () -> Unit,
) {
    Scaffold(topBar = { HuddleTopBar("Disconnected", onBack) }) { padding ->
        Box(
            Modifier
                .fillMaxSize()
                .padding(padding),
            contentAlignment = Alignment.Center,
        ) {
            TroubleshootPanel("You're offline", offlineText(phase), onRetry) {
                SecondaryButton(if (savedCount == 0) "Open chat" else "Read saved messages ($savedCount)", onRead)
            }
        }
    }
}
