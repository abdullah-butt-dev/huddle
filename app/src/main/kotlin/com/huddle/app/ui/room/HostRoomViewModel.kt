package com.huddle.app.ui.room

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.huddle.app.di.AppContainer
import com.huddle.core.model.Member
import com.huddle.core.model.MemberState
import com.huddle.core.model.Presence
import com.huddle.core.model.Room
import com.huddle.core.session.HostState
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class HostRoomState(
    val room: Room? = null,
    /** Null when this room is not live on this phone. */
    val host: HostState? = null,
    val members: List<Member> = emptyList(),
) {
    val approved get() = members.filter { it.state == MemberState.APPROVED }
    val removed get() = members.filter { it.state == MemberState.REMOVED }
    fun isConnected(member: Member) = host?.connectedIds?.contains(member.deviceId) == true
}

/** Shared by the room ready, waiting room and attendance screens. */
class HostRoomViewModel(private val container: AppContainer, private val roomId: String) : ViewModel() {
    val state: StateFlow<HostRoomState> = combine(
        container.rooms.observe(roomId),
        container.sessions.hostState(roomId),
        container.members.observe(roomId),
        ::HostRoomState,
    ).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), HostRoomState())

    init {
        // Covers a return after Android stopped the process. Does nothing if already live.
        container.scope.launch { container.sessions.open(roomId) }
    }

    fun approve(endpointId: String) = onHost { container.sessions.asHost(roomId) { approve(endpointId) } }
    fun approveAll() = onHost {
        container.sessions.asHost(roomId) { state.value.asks.forEach { approve(it.endpointId) } }
    }

    /** The teacher's own action, after looking around the room. Never applied automatically. */
    fun markConnectedHere() = onHost {
        val current = state.value
        current.approved.filter { current.isConnected(it) && it.presence == Presence.UNMARKED }
            .forEach { container.members.setPresence(roomId, it.deviceId, Presence.PRESENT) }
    }

    fun decline(endpointId: String) = onHost { container.sessions.asHost(roomId) { decline(endpointId) } }
    fun remove(deviceId: String) = onHost { container.sessions.asHost(roomId) { remove(deviceId) } }
    fun allowBack(deviceId: String) = onHost { container.sessions.asHost(roomId) { allowBack(deviceId) } }
    fun retry() = onHost { container.sessions.retryConnection() }

    /** Works after class too, so attendance can be corrected in a finished room. */
    fun setPresence(deviceId: String, presence: Presence) =
        onHost { container.members.setPresence(roomId, deviceId, presence) }

    /** App scope, so leaving the screen does not cancel half an action. */
    private fun onHost(action: suspend () -> Unit) {
        container.scope.launch { action() }
    }
}
