package com.huddle.app.ui.room

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.huddle.app.qr.QrCodes
import com.huddle.app.ui.components.HuddleTopBar
import com.huddle.app.ui.components.PrimaryButton
import com.huddle.app.ui.components.StateMessage
import com.huddle.app.ui.components.StatusBanner
import com.huddle.app.ui.components.Tone
import com.huddle.app.ui.components.problemText
import com.huddle.app.ui.setup.DeviceBanner
import com.huddle.core.protocol.QrInvite
import com.huddle.core.session.HostState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
fun RoomReadyScreen(viewModel: HostRoomViewModel, onBack: () -> Unit, onContinue: () -> Unit) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val room = state.room
    Scaffold(topBar = { HuddleTopBar(room?.name.orEmpty(), onBack, subtitle = "Room ready") }) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            HostBanner(state.host, viewModel::retry)
            val code = room?.code
            if (room == null || code == null) {
                StateMessage("Opening room", loading = true)
                return@Column
            }
            Column(
                Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(20.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
            ) {
                val invite = QrInvite(room.id, code, room.name).encode()
                val image by produceState<ImageBitmap?>(null, invite) {
                    value = withContext(Dispatchers.Default) { QrCodes.bitmap(invite).asImageBitmap() }
                }
                Box(
                    Modifier
                        .widthIn(max = 280.dp)
                        .fillMaxWidth()
                        .aspectRatio(1f)
                        .clip(MaterialTheme.shapes.large)
                        .background(Color.White)
                        .padding(12.dp),
                ) {
                    image?.let { Image(it, "QR code to join ${room.name}", Modifier.fillMaxSize()) }
                }
                Text(
                    "Students scan this, or type the code",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    code,
                    fontSize = 40.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.Monospace,
                    letterSpacing = 6.sp,
                    modifier = Modifier.semantics { contentDescription = code.toList().joinToString(" ") },
                )
                Surface(color = MaterialTheme.colorScheme.secondaryContainer, shape = MaterialTheme.shapes.medium) {
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text("Tell your students", style = MaterialTheme.typography.titleMedium)
                        Text(
                            "1. Turn on Bluetooth. On Android 12 or older, Location too\n" +
                                "2. Open Huddle and tap Join room\n" +
                                "3. Scan this code",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }
            }
            val waiting = state.host?.asks.orEmpty().size
            PrimaryButton(
                if (waiting > 0) "Let students in ($waiting waiting)" else "Continue to waiting room",
                onContinue,
                Modifier.padding(20.dp),
            )
        }
    }
}

/** The host's real broadcast state, on every host screen. */
@Composable
fun HostBanner(host: HostState?, onRetry: () -> Unit) {
    if (host == null || host.closed != null) return
    if (DeviceBanner("Students can't connect")) return
    when {
        host.broadcasting -> Unit
        host.problem == null -> StatusBanner("Opening the room to nearby phones", Tone.WARNING)
        else -> StatusBanner(problemText(host.problem) + ". Students can't find this room", Tone.PROBLEM, "Retry", onRetry)
    }
}
