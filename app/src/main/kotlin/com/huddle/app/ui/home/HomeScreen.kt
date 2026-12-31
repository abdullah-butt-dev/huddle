package com.huddle.app.ui.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.huddle.app.di.AppContainer
import com.huddle.app.ui.components.Avatar
import com.huddle.app.ui.components.HuddleLogo
import com.huddle.app.ui.components.clockTime
import com.huddle.app.ui.components.dateTime
import com.huddle.app.ui.setup.ReadyCard
import com.huddle.core.model.Role
import com.huddle.core.model.Room
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn

data class HomeState(val live: Room? = null, val recent: List<Room> = emptyList(), val now: Long = 0)

class HomeViewModel(container: AppContainer) : ViewModel() {
    val state: StateFlow<HomeState> =
        combine(container.sessions.liveRoom, container.rooms.observeAll()) { live, rooms ->
            HomeState(live, rooms.filter { it.id != live?.id }, container.clock.now())
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), HomeState())
}

@Composable
fun HomeScreen(
    viewModel: HomeViewModel,
    onCreate: () -> Unit,
    onJoin: () -> Unit,
    onOpenRoom: (String) -> Unit,
    onSettings: () -> Unit,
    onGuide: () -> Unit,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    var leaving by remember { mutableStateOf<(() -> Unit)?>(null) }
    val guard = { action: () -> Unit -> if (state.live == null) action() else leaving = action }

    Scaffold { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 20.dp),
        ) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(top = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                HuddleLogo(34.dp)
                IconButton(onClick = onSettings) { Icon(Icons.Outlined.Settings, "Settings") }
            }
            Spacer(Modifier.height(28.dp))
            Text("Your classroom,\nno internet needed", style = MaterialTheme.typography.headlineMedium)
            Spacer(Modifier.height(16.dp))
            ReadyCard(onGuide)
            Spacer(Modifier.height(16.dp))

            state.live?.let { room ->
                RoomRow(room, "Live now", highlighted = true) { onOpenRoom(room.id) }
                Spacer(Modifier.height(12.dp))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                BigAction(
                    "Create room", "I'm teaching", Icons.Filled.Add,
                    MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.onPrimary,
                    Modifier.weight(1f),
                ) { guard(onCreate) }
                BigAction(
                    "Join room", "I'm a student", Icons.Filled.QrCodeScanner,
                    MaterialTheme.colorScheme.secondaryContainer, MaterialTheme.colorScheme.onSecondaryContainer,
                    Modifier.weight(1f),
                ) { guard(onJoin) }
            }

            if (state.recent.isNotEmpty()) {
                Text(
                    "Recent rooms",
                    Modifier.padding(top = 28.dp, bottom = 8.dp),
                    style = MaterialTheme.typography.titleMedium,
                )
                LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(state.recent, key = { it.id }) { room ->
                        val status = if (room.isLive(state.now)) {
                            "Open until ${clockTime(room.expiresAt)}"
                        } else {
                            "Ended, ${dateTime(room.createdAt)}"
                        }
                        RoomRow(room, status) { onOpenRoom(room.id) }
                    }
                }
            }
        }
    }

    leaving?.let { action ->
        AlertDialog(
            onDismissRequest = { leaving = null },
            title = { Text("Leave the live room?") },
            text = { Text("This phone can be in one room at a time. You can reopen it from Recent rooms.") },
            confirmButton = {
                TextButton(onClick = {
                    leaving = null
                    action()
                }) { Text("Continue") }
            },
            dismissButton = { TextButton(onClick = { leaving = null }) { Text("Stay") } },
        )
    }
}

@Composable
private fun BigAction(
    title: String,
    subtitle: String,
    icon: ImageVector,
    container: Color,
    content: Color,
    modifier: Modifier,
    onClick: () -> Unit,
) {
    Surface(onClick = onClick, color = container, contentColor = content, shape = MaterialTheme.shapes.large, modifier = modifier) {
        Column(Modifier.padding(18.dp)) {
            Icon(icon, null, Modifier.size(28.dp))
            Spacer(Modifier.height(36.dp))
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(subtitle, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun RoomRow(room: Room, status: String, highlighted: Boolean = false, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        color = if (highlighted) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerLow,
        shape = MaterialTheme.shapes.medium,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            Modifier.padding(12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Avatar(room.name, connected = if (highlighted) true else null)
            Column {
                Text(room.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    (if (room.role == Role.HOST) "You teach" else room.hostName) + "  ·  " + status,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
