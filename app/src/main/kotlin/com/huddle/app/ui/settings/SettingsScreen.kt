package com.huddle.app.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.huddle.app.data.settings.Settings
import com.huddle.app.data.settings.SettingsStore
import com.huddle.app.di.AppContainer
import com.huddle.app.ui.components.HuddleTopBar
import com.huddle.app.ui.components.clockTime
import com.huddle.core.model.Room
import com.huddle.core.rules.Validation
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import com.huddle.core.model.Role as RoomRole

data class SettingsState(val settings: Settings = Settings(), val live: Room? = null, val loaded: Boolean = false)

class SettingsViewModel(private val container: AppContainer) : ViewModel() {
    val state: StateFlow<SettingsState> =
        combine(container.settings.settings, container.sessions.liveRoom) { settings, live ->
            SettingsState(settings, live, loaded = true)
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), SettingsState())

    fun setName(value: String) {
        val name = Validation.personName(value) ?: return
        container.scope.launch { container.settings.setName(name) }
    }

    fun setAutoApprove(value: Boolean) = save { setAutoApprove(value) }
    fun setAnonymous(value: Boolean) = save { setAnonymousByDefault(value) }
    fun setHours(value: Int) = save { setSessionHours(value) }

    fun deleteFinishedRooms() {
        container.scope.launch {
            val live = container.sessions.liveRoom.first()?.id
            container.files.deleteRooms(container.rooms.deleteFinished(container.clock.now(), live))
        }
    }

    private fun save(change: suspend SettingsStore.() -> Unit) {
        container.scope.launch { container.settings.change() }
    }
}

@Composable
fun SettingsScreen(viewModel: SettingsViewModel, onBack: () -> Unit) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val settings = state.settings
    var confirmDelete by remember { mutableStateOf(false) }

    Scaffold(topBar = { HuddleTopBar("Settings", onBack) }) { padding ->
        if (!state.loaded) return@Scaffold
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            // Typed text is local, so a slow save never makes the cursor jump.
            var name by remember { mutableStateOf(settings.name) }
            OutlinedTextField(
                value = name,
                onValueChange = {
                    name = it.take(Validation.MAX_PERSON_NAME)
                    viewModel.setName(name)
                },
                label = { Text("Your name") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Group("When you teach")
            Toggle(
                "Let in students with the code",
                "Off: you approve everyone once",
                settings.autoApproveWithCode,
                viewModel::setAutoApprove,
            )
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("New rooms close after", style = MaterialTheme.typography.bodyLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SettingsStore.HOUR_OPTIONS.forEach { hours ->
                        FilterChip(
                            selected = settings.sessionHours == hours,
                            onClick = { viewModel.setHours(hours) },
                            label = { Text("$hours h") },
                        )
                    }
                }
            }
            HorizontalDivider()
            Group("When you study")
            Toggle(
                "Start messages as anonymous",
                "Your teacher can still see your name",
                settings.anonymousByDefault,
                viewModel::setAnonymous,
            )
            HorizontalDivider()
            Group("This session")
            val live = state.live
            if (live == null) {
                Text("No live room", color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                Info("Room", live.name)
                Info("Your role", if (live.role == RoomRole.HOST) "Teacher" else "Student")
                Info("Closes at", clockTime(live.expiresAt))
                live.code?.let { Info("Code", it) }
            }
            HorizontalDivider()
            TextButton(onClick = { confirmDelete = true }) {
                Text("Delete ended rooms", color = MaterialTheme.colorScheme.error)
            }
        }
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete ended rooms?") },
            text = { Text("Their messages, attendance and files are removed from this phone for good.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    viewModel.deleteFinishedRooms()
                }) { Text("Delete") }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun Group(title: String) = Text(title, style = MaterialTheme.typography.titleMedium)

@Composable
private fun Toggle(title: String, subtitle: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .toggleable(value = checked, role = Role.Switch, onValueChange = onChange),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(checked = checked, onCheckedChange = null)
    }
}

@Composable
private fun Info(label: String, value: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value)
    }
}
