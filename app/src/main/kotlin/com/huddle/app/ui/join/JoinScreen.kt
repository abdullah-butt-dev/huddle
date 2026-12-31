package com.huddle.app.ui.join

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.HourglassEmpty
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.huddle.app.device.Need
import com.huddle.app.ui.components.Avatar
import com.huddle.app.ui.components.HuddleTopBar
import com.huddle.app.ui.components.PrimaryButton
import com.huddle.app.ui.components.SecondaryButton
import com.huddle.app.ui.components.StateMessage
import com.huddle.app.ui.components.StatusBanner
import com.huddle.app.ui.components.Tone
import com.huddle.app.ui.components.problemText
import com.huddle.app.ui.setup.Checklist
import com.huddle.app.ui.setup.SetupGate
import com.huddle.app.ui.setup.StepRow
import com.huddle.app.ui.setup.notFoundTips
import com.huddle.app.ui.setup.rememberDeviceFixer
import com.huddle.core.protocol.CloseReason
import com.huddle.core.protocol.RejectReason
import com.huddle.core.session.NearbyRoom
import com.huddle.core.session.OfflineReason
import com.huddle.core.session.StudentPhase

@Composable
fun JoinScreen(viewModel: JoinViewModel, onBack: () -> Unit, onJoined: (String) -> Unit) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    LaunchedEffect(state.joinedRoomId) { state.joinedRoomId?.let(onJoined) }

    if (state.scanning) {
        ScannerScreen(state.scanError, viewModel::onScanned) { viewModel.setScanning(false) }
        return
    }
    Scaffold(topBar = { HuddleTopBar("Join room", onBack) }) { padding ->
        SetupGate("to join", Modifier.padding(padding)) {
            LaunchedEffect(Unit) { viewModel.start() }
            Box(
                Modifier
                    .fillMaxSize()
                    .padding(padding),
            ) {
                if (state.phase == StudentPhase.Idle) JoinForm(state, viewModel) else JoinProgress(state, viewModel)
            }
        }
    }
}

@Composable
private fun JoinForm(state: JoinState, viewModel: JoinViewModel) {
    Column(
        Modifier
            .fillMaxSize()
            .imePadding(),
    ) {
        state.browseProblem?.let { problem ->
            StatusBanner(problemText(problem), Tone.PROBLEM, "Retry", viewModel::browseAgain)
        }
        LazyColumn(
            Modifier
                .fillMaxSize()
                .padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item(key = "form") {
                Column(
                    Modifier.padding(top = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    OutlinedTextField(
                        value = state.name,
                        onValueChange = viewModel::setName,
                        label = { Text("Your name") },
                        supportingText = { Text("Your teacher sees this. Classmates don't.") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(
                            capitalization = KeyboardCapitalization.Words, imeAction = ImeAction.Next,
                        ),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Button(
                        onClick = { viewModel.setScanning(true) },
                        enabled = state.nameOk,
                        shape = MaterialTheme.shapes.large,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 72.dp),
                    ) {
                        Icon(Icons.Filled.QrCodeScanner, null, Modifier.padding(end = 10.dp))
                        Text(
                            if (state.nameOk) "Scan your teacher's QR code" else "Enter your name to scan",
                            style = MaterialTheme.typography.titleMedium,
                        )
                    }
                    Text(
                        "Or type the code",
                        Modifier.padding(top = 8.dp),
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        OutlinedTextField(
                            value = state.code,
                            onValueChange = viewModel::setCode,
                            label = { Text("Room code") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(
                                capitalization = KeyboardCapitalization.Characters,
                                autoCorrectEnabled = false,
                                imeAction = ImeAction.Go,
                            ),
                            keyboardActions = KeyboardActions(
                                onGo = { if (state.nameOk && state.codeOk) viewModel.joinWithCode() },
                            ),
                            modifier = Modifier.weight(1f),
                        )
                        Button(
                            onClick = viewModel::joinWithCode,
                            enabled = state.nameOk && state.codeOk,
                            shape = MaterialTheme.shapes.medium,
                        ) { Text("Join") }
                    }
                    Row(
                        Modifier.padding(top = 12.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("Or pick a nearby room", style = MaterialTheme.typography.titleMedium)
                        if (state.browseProblem == null) {
                            CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
                        }
                    }
                }
            }
            if (state.nearby.isEmpty()) {
                item(key = "empty") {
                    Text(
                        "Looking for rooms around you",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            items(state.nearby, key = { it.advert.roomId }) { room ->
                NearbyRow(room, enabled = state.nameOk) { viewModel.joinNearby(room) }
            }
        }
    }
}

@Composable
private fun NearbyRow(room: NearbyRoom, enabled: Boolean, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        enabled = enabled,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        shape = MaterialTheme.shapes.medium,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            Modifier.padding(12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Avatar(room.advert.roomName)
            Column {
                Text(
                    room.advert.roomName,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    if (enabled) room.advert.hostName else "Enter your name first",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun JoinProgress(state: JoinState, viewModel: JoinViewModel) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        when (val phase = state.phase) {
            StudentPhase.Idle -> Unit
            StudentPhase.Searching -> StateMessage("Looking for the room", loading = true) {
                SecondaryButton("Cancel", viewModel::browseAgain)
            }
            StudentPhase.Connecting, is StudentPhase.Reconnecting -> StateMessage("Connecting", loading = true) {
                SecondaryButton("Cancel", viewModel::browseAgain)
            }
            StudentPhase.Connected -> StateMessage("You're in", loading = true)
            is StudentPhase.WaitingForTeacher -> StateMessage(
                "Waiting for your teacher",
                body = "Your number is ${phase.digits}. It should match your teacher's phone.",
                icon = Icons.Filled.HourglassEmpty,
            ) { SecondaryButton("Cancel", viewModel::browseAgain) }
            is StudentPhase.Offline -> TroubleshootPanel(
                if (phase.reason == OfflineReason.NOT_FOUND) "Room not found" else "Couldn't connect",
                offlineText(phase),
                viewModel::retry,
            ) { SecondaryButton("Back", viewModel::browseAgain) }
            is StudentPhase.Rejected -> StateMessage(
                "Couldn't join", body = rejectText(phase.reason), icon = Icons.Filled.ErrorOutline,
            ) { PrimaryButton("Back", viewModel::browseAgain) }
            StudentPhase.HostUnverified -> StateMessage(
                "This may not be your room",
                body = "The other phone could not prove it is your teacher's. Ask for the code again.",
                icon = Icons.Filled.ErrorOutline,
            ) { PrimaryButton("Back", viewModel::browseAgain) }
            is StudentPhase.Closed -> StateMessage(closeText(phase.reason), icon = Icons.Filled.ErrorOutline) {
                PrimaryButton("Back", viewModel::browseAgain)
            }
        }
    }
}

/** Explains a failed connection as a short list to work through, with fixes one tap away. */
@Composable
fun TroubleshootPanel(title: String, body: String, onRetry: () -> Unit, more: @Composable () -> Unit) {
    val fixer = rememberDeviceFixer()
    Column(
        Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text(title, style = MaterialTheme.typography.headlineMedium)
        Text(body, color = MaterialTheme.colorScheme.onSurfaceVariant)
        val next = fixer.status.next
        if (next != null) {
            Checklist(fixer)
        } else {
            notFoundTips(fixer.status).forEachIndexed { index, (step, detail) -> StepRow(index + 1, step, detail) }
            PrimaryButton("Try again", onRetry)
            if (!fixer.status.location) SecondaryButton("Turn on Location", { fixer.fix(Need.LOCATION) })
        }
        more()
    }
}

fun offlineText(phase: StudentPhase.Offline): String = when (phase.reason) {
    OfflineReason.NOT_FOUND -> "The teacher's room didn't show up. Work through these, then try again."
    OfflineReason.CONNECTION_LOST -> "The teacher's phone can't be reached. It may be out of range or closed."
    OfflineReason.RADIO_PROBLEM -> problemText(phase.problem)
}

fun rejectText(reason: RejectReason): String = when (reason) {
    RejectReason.DECLINED -> "Your teacher declined the request."
    RejectReason.BAD_CODE -> "That code is not right for this room."
    RejectReason.REMOVED -> "You were removed from this room. Ask your teacher to allow you back."
    RejectReason.EXPIRED -> "This room has closed."
    RejectReason.VERSION -> "Your Huddle and your teacher's are different versions. Install the same one."
    RejectReason.INVALID, RejectReason.RESUME_INVALID -> "The room did not accept this request. Try joining again."
}

fun closeText(reason: CloseReason): String = when (reason) {
    CloseReason.ENDED -> "Your teacher ended this room"
    CloseReason.EXPIRED -> "This room's time is up"
    CloseReason.REMOVED -> "You were removed from this room"
}
