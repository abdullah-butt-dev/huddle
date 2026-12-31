package com.huddle.app.ui.chat

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.huddle.app.data.ChatItem
import com.huddle.app.di.AppContainer
import com.huddle.app.files.ImportResult
import com.huddle.core.model.LocalFile
import com.huddle.core.model.Role
import com.huddle.core.model.Room
import com.huddle.core.model.Transfer
import com.huddle.core.rules.Validation
import com.huddle.core.session.HostState
import com.huddle.core.session.StudentPhase
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class ChatState(
    val loaded: Boolean = false,
    val room: Room? = null,
    val items: List<ChatItem> = emptyList(),
    val transfers: Map<String, Float> = emptyMap(),
    val host: HostState? = null,
    val phase: StudentPhase? = null,
    val now: Long = 0,
) {
    val isHost get() = room?.role == Role.HOST

    /** Messages can be written now. They may still have to wait for a connection. */
    val canWrite: Boolean
        get() = when {
            room == null || !room.isLive(now) -> false
            isHost -> host != null && host.closed == null
            else -> phase != null && phase !is StudentPhase.Closed && phase !is StudentPhase.Rejected
        }
}

data class Draft(
    val text: String = "",
    val anonymous: Boolean = false,
    val file: LocalFile? = null,
    val importing: Boolean = false,
    val error: String? = null,
)

class ChatViewModel(private val container: AppContainer, private val roomId: String) : ViewModel() {

    private val session = combine(
        container.sessions.hostState(roomId),
        container.sessions.studentPhase(roomId),
        container.sessions.transfers,
    ) { host, phase, transfers -> Triple(host, phase, transfers) }

    val state: StateFlow<ChatState> = combine(
        container.rooms.observe(roomId),
        container.messages.observe(roomId),
        session,
    ) { room, items, (host, phase, transfers) ->
        ChatState(true, room, items, progress(transfers), host, phase, container.clock.now())
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ChatState())

    private val _draft = MutableStateFlow(Draft())
    val draft: StateFlow<Draft> = _draft.asStateFlow()

    init {
        container.scope.launch { container.sessions.open(roomId) }
        viewModelScope.launch {
            val anonymous = container.settings.settings.first().anonymousByDefault
            _draft.update { it.copy(anonymous = anonymous) }
        }
    }

    fun setText(value: String) = _draft.update { it.copy(text = value.take(Validation.MAX_TEXT), error = null) }
    fun toggleAnonymous() = _draft.update { it.copy(anonymous = !it.anonymous) }

    fun attach(uri: Uri) {
        if (_draft.value.importing) return
        viewModelScope.launch {
            _draft.update { it.copy(importing = true, error = null) }
            val old = _draft.value.file
            when (val result = container.files.import(uri, roomId)) {
                is ImportResult.Ok -> {
                    old?.let { container.files.discard(it) }
                    _draft.update { it.copy(file = result.file) }
                }
                ImportResult.TooLarge -> _draft.update { it.copy(error = "Files can be up to 50 MB") }
                ImportResult.Unsupported -> _draft.update { it.copy(error = "Only images, PDFs and documents can be shared") }
                ImportResult.Unreadable -> _draft.update { it.copy(error = "That file could not be read") }
            }
            _draft.update { it.copy(importing = false) }
        }
    }

    fun removeFile() {
        val file = _draft.value.file ?: return
        _draft.update { it.copy(file = null) }
        container.scope.launch { container.files.discard(file) }
    }

    fun send() {
        val current = _draft.value
        if (current.importing || (current.text.isBlank() && current.file == null)) return
        // Cleared first, so a double tap cannot send twice. Restored if the room refuses it.
        _draft.update { it.copy(text = "", file = null, error = null) }
        container.scope.launch {
            val sent = container.sessions.send(roomId, current.text, current.anonymous, current.file)
            if (sent == null) {
                _draft.update { it.copy(text = current.text, file = current.file, error = "Not sent. This room is not open") }
            }
        }
    }

    fun retryMessage(messageId: String) = inApp { container.sessions.retryMessage(messageId) }
    fun retryConnection() = inApp { container.sessions.retryConnection() }

    /** Teacher ends the room. Student leaves it. */
    fun finish(then: () -> Unit) {
        inApp { container.sessions.finish() }
        then()
    }

    private fun inApp(action: suspend () -> Unit) {
        container.scope.launch { action() }
    }

    /** One bar per message. With several students receiving a file, it shows the average. */
    private fun progress(transfers: Collection<Transfer>): Map<String, Float> =
        transfers.groupBy { it.messageId }.mapValues { (_, all) -> all.map { it.fraction }.average().toFloat() }

    override fun onCleared() {
        _draft.value.file?.let { file -> container.scope.launch { container.files.discard(file) } }
    }
}
