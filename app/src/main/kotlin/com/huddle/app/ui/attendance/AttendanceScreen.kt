package com.huddle.app.ui.attendance

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.huddle.app.ui.components.Avatar
import com.huddle.app.ui.components.HuddleTopBar
import com.huddle.app.ui.components.StateMessage
import com.huddle.app.ui.components.clockTime
import com.huddle.app.ui.room.HostRoomViewModel
import com.huddle.app.ui.room.SectionTitle
import com.huddle.core.model.Member
import com.huddle.core.model.Presence

@Composable
fun AttendanceScreen(viewModel: HostRoomViewModel, onBack: () -> Unit) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val approved = state.approved
    val present = approved.count { it.presence == Presence.PRESENT }

    Scaffold(
        topBar = {
            HuddleTopBar(
                "Attendance",
                onBack,
                subtitle = "${approved.count(state::isConnected)} connected  ·  $present marked present",
            )
        },
    ) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            if (state.members.isEmpty()) {
                StateMessage("No students yet", icon = Icons.Filled.Groups)
                return@Column
            }
            Text(
                "A connected phone doesn't prove the student is here. Look around, then mark.",
                Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (approved.any { state.isConnected(it) && it.presence == Presence.UNMARKED }) {
                TextButton(onClick = viewModel::markConnectedHere, modifier = Modifier.padding(horizontal = 8.dp)) {
                    Text("Mark everyone connected as here")
                }
            }
            LazyColumn(contentPadding = PaddingValues(horizontal = 20.dp, vertical = 8.dp)) {
                items(approved, key = { it.deviceId }) { member ->
                    StudentRow(
                        member,
                        connected = state.isConnected(member),
                        canRemove = state.host != null && state.host?.closed == null,
                        onPresence = { viewModel.setPresence(member.deviceId, it) },
                        onRemove = { viewModel.remove(member.deviceId) },
                    )
                }
                if (state.removed.isNotEmpty()) {
                    item(key = "removed") { SectionTitle("Removed") }
                    items(state.removed, key = { it.deviceId }) { member ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(member.name, Modifier.weight(1f))
                            TextButton(onClick = { viewModel.allowBack(member.deviceId) }) { Text("Allow back") }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StudentRow(
    member: Member,
    connected: Boolean,
    canRemove: Boolean,
    onPresence: (Presence) -> Unit,
    onRemove: () -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    Row(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Avatar(member.name, connected)
        Column(Modifier.weight(1f)) {
            Text(member.name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                if (connected) "Connected" else "Last seen ${clockTime(member.lastSeenAt)}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        listOf(Presence.PRESENT to "Here", Presence.ABSENT to "Absent").forEach { (value, label) ->
            val selected = member.presence == value
            FilterChip(
                selected = selected,
                onClick = { onPresence(if (selected) Presence.UNMARKED else value) },
                label = { Text(label) },
            )
        }
        if (canRemove) {
            Column {
                IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, "More for ${member.name}") }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(
                        text = { Text("Remove from room") },
                        onClick = {
                            menu = false
                            onRemove()
                        },
                    )
                }
            }
        }
    }
}
