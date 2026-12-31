package com.huddle.app.ui.join

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.huddle.app.di.AppContainer
import com.huddle.core.port.TransportProblem
import com.huddle.core.protocol.QrInvite
import com.huddle.core.protocol.RoomCode
import com.huddle.core.rules.Validation
import com.huddle.core.session.JoinTarget
import com.huddle.core.session.NearbyRoom
import com.huddle.core.session.StudentPhase
import com.huddle.core.session.StudentSession
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class JoinState(
    val name: String = "",
    val code: String = "",
    val scanning: Boolean = false,
    val scanError: String? = null,
    val nearby: List<NearbyRoom> = emptyList(),
    val browseProblem: TransportProblem? = null,
    val phase: StudentPhase = StudentPhase.Idle,
    val joinedRoomId: String? = null,
) {
    val nameOk get() = Validation.personName(name) != null
    val codeOk get() = RoomCode.isValid(code)
}

class JoinViewModel(private val container: AppContainer) : ViewModel() {
    private val _state = MutableStateFlow(JoinState())
    val state: StateFlow<JoinState> = _state.asStateFlow()
    private var session: StudentSession? = null
    private var starting = false

    init {
        viewModelScope.launch {
            val saved = container.settings.settings.first().name
            _state.update { if (it.name.isEmpty()) it.copy(name = saved) else it }
        }
    }

    /** Called once permissions are in place. */
    fun start() {
        if (starting) return
        starting = true
        viewModelScope.launch {
            val current = container.sessions.startJoining()
            session = current
            launch { current.nearby.collect { rooms -> _state.update { it.copy(nearby = rooms) } } }
            launch { current.browseProblem.collect { problem -> _state.update { it.copy(browseProblem = problem) } } }
            launch {
                current.phase.collect { phase ->
                    val joined = if (phase == StudentPhase.Connected) current.room.value?.id else null
                    _state.update { it.copy(phase = phase, joinedRoomId = joined ?: it.joinedRoomId) }
                }
            }
            current.browse()
        }
    }

    fun setName(value: String) = _state.update { it.copy(name = value.take(Validation.MAX_PERSON_NAME)) }
    fun setCode(value: String) = _state.update { it.copy(code = RoomCode.normalize(value)) }
    fun setScanning(value: Boolean) = _state.update { it.copy(scanning = value, scanError = null) }

    fun joinWithCode() {
        if (_state.value.codeOk) join(JoinTarget.ByCode(_state.value.code))
    }

    fun joinNearby(room: NearbyRoom) = join(JoinTarget.ByRoom(room.advert.roomId))

    fun onScanned(text: String) {
        if (!_state.value.scanning) return
        val invite = QrInvite.parse(text)
        if (invite == null) {
            _state.update { it.copy(scanError = "That is not a Huddle room code") }
            return
        }
        _state.update { it.copy(scanning = false, scanError = null) }
        join(JoinTarget.ByQr(invite.roomId, invite.code))
    }

    /** Back to the list, from a wait or from a failure. */
    fun browseAgain() {
        val current = session ?: return
        container.scope.launch {
            current.leave()
            current.browse()
        }
    }

    fun retry() {
        container.scope.launch { session?.retryConnection() }
    }

    private fun join(target: JoinTarget) {
        val name = Validation.personName(_state.value.name) ?: return
        val current = session ?: return
        container.scope.launch {
            container.settings.setName(name)
            current.join(target, name)
        }
    }

    override fun onCleared() {
        val current = session ?: return
        container.scope.launch { container.sessions.abandon(current) }
    }
}
