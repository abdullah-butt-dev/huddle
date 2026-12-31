package com.huddle.app.ui.room

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.huddle.app.di.AppContainer
import com.huddle.app.ui.components.HuddleTopBar
import com.huddle.app.ui.components.PrimaryButton
import com.huddle.app.ui.setup.SetupGate
import com.huddle.core.rules.Validation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class CreateState(
    val roomName: String = "",
    val hostName: String = "",
    val hours: Int = 3,
    val busy: Boolean = false,
    val createdId: String? = null,
) {
    val canCreate get() = Validation.roomName(roomName) != null && Validation.personName(hostName) != null
}

class CreateRoomViewModel(private val container: AppContainer) : ViewModel() {
    private val _state = MutableStateFlow(CreateState())
    val state: StateFlow<CreateState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            val saved = container.settings.settings.first()
            _state.update { it.copy(hostName = it.hostName.ifEmpty { saved.name }, hours = saved.sessionHours) }
        }
    }

    fun setRoomName(value: String) = _state.update { it.copy(roomName = value.take(Validation.MAX_ROOM_NAME)) }
    fun setHostName(value: String) = _state.update { it.copy(hostName = value.take(Validation.MAX_PERSON_NAME)) }

    fun create() {
        val current = _state.value
        val room = Validation.roomName(current.roomName) ?: return
        val host = Validation.personName(current.hostName) ?: return
        if (current.busy) return
        _state.update { it.copy(busy = true) }
        viewModelScope.launch {
            container.settings.setName(host)
            val created = container.sessions.createRoom(room, host)
            _state.update { it.copy(createdId = created.id) }
        }
    }
}

@Composable
fun CreateRoomScreen(viewModel: CreateRoomViewModel, onBack: () -> Unit, onCreated: (String) -> Unit) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    LaunchedEffect(state.createdId) { state.createdId?.let(onCreated) }

    Scaffold(topBar = { HuddleTopBar("Create room", onBack) }) { padding ->
        SetupGate("to host", Modifier.padding(padding)) {
            Column(
                Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .imePadding()
                    .verticalScroll(rememberScrollState())
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                OutlinedTextField(
                    value = state.roomName,
                    onValueChange = viewModel::setRoomName,
                    label = { Text("Room name") },
                    placeholder = { Text("Physics, Grade 10") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(
                        capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Next,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = state.hostName,
                    onValueChange = viewModel::setHostName,
                    label = { Text("Your name") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(
                        capitalization = KeyboardCapitalization.Words, imeAction = ImeAction.Done,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(
                    "Closes by itself after ${state.hours} ${if (state.hours == 1) "hour" else "hours"}. Change this in Settings.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                PrimaryButton("Create room", viewModel::create, enabled = state.canCreate, busy = state.busy)
            }
        }
    }
}
