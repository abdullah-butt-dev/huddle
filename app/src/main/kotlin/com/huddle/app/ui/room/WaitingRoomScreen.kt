package com.huddle.app.ui.room

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.huddle.app.ui.components.Avatar
import com.huddle.app.ui.components.HuddleTopBar
import com.huddle.app.ui.components.PrimaryButton
import com.huddle.app.ui.components.StateMessage
import com.huddle.core.session.JoinAsk

@Composable
fun WaitingRoomScreen(viewModel: HostRoomViewModel, onBack: () -> Unit, onShowCode: () -> Unit, onOpenChat: () -> Unit) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val asks = state.host?.asks.orEmpty()
    val connected = state.approved.filter(state::isConnected)

    Scaffold(
        topBar = {
            HuddleTopBar("Waiting room", onBack, subtitle = state.room?.name) {
                IconButton(onClick = onShowCode) { Icon(Icons.Filled.QrCode2, "Show room code") }
            }
        },
    ) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            HostBanner(state.host, viewModel::retry)
            if (asks.isEmpty() && connected.isEmpty()) {
                StateMessage(
                    "No one here yet",
                    Modifier.weight(1f),
                    body = "Ask students to turn on Bluetooth, open Huddle and tap Join room.",
                    icon = Icons.Filled.Groups,
                )
            } else {
                LazyColumn(
                    Modifier.weight(1f),
                    contentPadding = PaddingValues(20.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (asks.isNotEmpty()) {
                        item(key = "asks") {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Box(Modifier.weight(1f)) { SectionTitle("Asking to join (${asks.size})") }
                                if (asks.size > 1) TextButton(onClick = viewModel::approveAll) { Text("Approve all") }
                            }
                        }
                        items(asks, key = { it.endpointId }) { ask ->
                            AskRow(ask, { viewModel.approve(ask.endpointId) }, { viewModel.decline(ask.endpointId) })
                        }
                    }
                    if (connected.isNotEmpty()) {
                        item(key = "connected") { SectionTitle("Connected (${connected.size})") }
                        items(connected, key = { it.deviceId }) { member ->
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 6.dp),
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Avatar(member.name, connected = true)
                                Text(member.name, style = MaterialTheme.typography.bodyLarge)
                            }
                        }
                    }
                }
            }
            PrimaryButton("Open chat", onOpenChat, Modifier.padding(20.dp))
        }
    }
}

@Composable
fun SectionTitle(text: String) {
    Text(
        text,
        Modifier.padding(top = 8.dp, bottom = 4.dp),
        style = MaterialTheme.typography.titleMedium,
    )
}

@Composable
private fun AskRow(ask: JoinAsk, onApprove: () -> Unit, onDecline: () -> Unit) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainerLow, shape = MaterialTheme.shapes.medium) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Avatar(ask.name)
            Column(Modifier.weight(1f)) {
                Text(ask.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    if (ask.hasCode) "Has the room code" else "No code. Match ${ask.digits} with their phone",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            FilledTonalIconButton(onClick = onDecline) { Icon(Icons.Filled.Close, "Decline ${ask.name}") }
            FilledIconButton(onClick = onApprove) { Icon(Icons.Filled.Check, "Approve ${ask.name}") }
        }
    }
}
