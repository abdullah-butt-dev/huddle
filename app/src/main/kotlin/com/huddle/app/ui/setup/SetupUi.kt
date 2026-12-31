package com.huddle.app.ui.setup

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Devices
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import com.huddle.app.device.DeviceStatus
import com.huddle.app.device.Need
import com.huddle.app.ui.components.HuddleTopBar
import com.huddle.app.ui.components.PrimaryButton
import com.huddle.app.ui.components.StatusBanner
import com.huddle.app.ui.components.Tone

private fun icon(need: Need): ImageVector = when (need) {
    Need.PLAY_SERVICES -> Icons.Filled.ErrorOutline
    Need.PERMISSION -> Icons.Filled.Devices
    Need.BLUETOOTH -> Icons.Filled.Bluetooth
    Need.LOCATION -> Icons.Filled.LocationOn
    Need.WIFI -> Icons.Filled.Wifi
}

private fun title(need: Need) = when (need) {
    Need.PLAY_SERVICES -> "Google Play services"
    Need.PERMISSION -> "Nearby permission"
    Need.BLUETOOTH -> "Bluetooth"
    Need.LOCATION -> "Location"
    Need.WIFI -> "Wi-Fi"
}

private fun reason(need: Need) = when (need) {
    Need.PLAY_SERVICES -> "Runs the phone to phone connection"
    Need.PERMISSION -> "Lets Huddle talk to phones around you"
    Need.BLUETOOTH -> "Finds and connects the phones"
    Need.LOCATION -> "Android needs it to scan. Huddle never reads where you are"
    Need.WIFI -> "Optional. Makes files faster, no internet used"
}

private fun action(need: Need) = when (need) {
    Need.PLAY_SERVICES -> "Update Google Play services"
    Need.PERMISSION -> "Allow nearby devices"
    Need.BLUETOOTH -> "Turn on Bluetooth"
    Need.LOCATION -> "Turn on Location"
    Need.WIFI -> "Turn on Wi-Fi"
}

fun offText(need: Need) = if (need == Need.PERMISSION) "Nearby permission is off" else "${title(need)} is off"

/** Shows [content] once this phone is ready. Until then, a checklist says exactly what is missing. */
@Composable
fun SetupGate(purpose: String, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val fixer = rememberDeviceFixer()
    if (fixer.status.ready) {
        content()
        return
    }
    Column(
        modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text("Turn these on $purpose", style = MaterialTheme.typography.headlineMedium)
        Text(
            "Huddle turns each one on for you, or takes you to the right setting.",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Checklist(fixer)
        SetUpButton(fixer)
    }
}

/** One tap walks through everything that is missing, one system dialog after another. */
@Composable
private fun SetUpButton(fixer: DeviceFixer) {
    val next = fixer.status.next ?: return
    var asked by remember { mutableStateOf<Need?>(null) }
    LaunchedEffect(next) {
        // Runs only after the first tap, and only when the previous step succeeded.
        if (asked != null && asked != next) {
            asked = next
            fixer.fix(next)
        }
    }
    PrimaryButton(action(next), {
        asked = next
        fixer.fix(next)
    })
}

@Composable
fun Checklist(fixer: DeviceFixer) {
    val status = fixer.status
    Surface(color = MaterialTheme.colorScheme.surfaceContainerLow, shape = MaterialTheme.shapes.large) {
        Column(Modifier.padding(vertical = 6.dp)) {
            val needs = status.required + Need.WIFI
            needs.forEachIndexed { index, need ->
                // Bluetooth cannot be switched on before Android allows nearby access.
                val blocked = need != Need.PERMISSION && need != Need.WIFI && !status.permission
                NeedRow(need, status.isOn(need), if (blocked) null else fixer.label(need)) { fixer.fix(need) }
                if (index < needs.lastIndex) HorizontalDivider(Modifier.padding(horizontal = 16.dp))
            }
        }
    }
}

@Composable
private fun NeedRow(need: Need, on: Boolean, button: String?, onFix: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(42.dp)
                .clip(CircleShape)
                .background(if (on) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.tertiaryContainer),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                icon(need),
                null,
                Modifier.size(22.dp),
                tint = if (on) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onTertiaryContainer,
            )
        }
        Column(Modifier.weight(1f)) {
            Text(title(need), style = MaterialTheme.typography.titleMedium)
            Text(
                reason(need),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (on) {
            Icon(Icons.Filled.CheckCircle, "On", tint = MaterialTheme.colorScheme.primary)
        } else if (button != null) {
            FilledTonalButton(onClick = onFix) { Text(button) }
        }
    }
}

/** Appears on live screens when a switch goes off mid-lesson. Returns true while it is showing. */
@Composable
fun DeviceBanner(consequence: String): Boolean {
    val fixer = rememberDeviceFixer()
    val next = fixer.status.next ?: return false
    StatusBanner("${offText(next)}. $consequence", Tone.PROBLEM, fixer.label(next)) { fixer.fix(next) }
    return true
}

/** Small status line for Home. */
@Composable
fun ReadyCard(onOpen: () -> Unit) {
    val fixer = rememberDeviceFixer()
    val next = fixer.status.next
    val colors = MaterialTheme.colorScheme
    Surface(
        onClick = onOpen,
        color = if (next == null) colors.surfaceContainerLow else colors.tertiaryContainer,
        contentColor = if (next == null) colors.onSurface else colors.onTertiaryContainer,
        shape = MaterialTheme.shapes.medium,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            Modifier.padding(start = 14.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                if (next == null) Icons.Filled.CheckCircle else icon(next),
                null,
                tint = if (next == null) colors.primary else colors.onTertiaryContainer,
            )
            Text(
                if (next == null) "This phone is ready" else offText(next),
                Modifier.weight(1f),
                style = MaterialTheme.typography.bodyMedium,
            )
            if (next == null) {
                TextButton(onClick = onOpen) { Text("How it works") }
            } else {
                TextButton(onClick = { fixer.fix(next) }) { Text(fixer.label(next), color = colors.onTertiaryContainer) }
            }
        }
    }
}

private val teacherSteps = listOf(
    "Turn on Bluetooth" to "Also Location, on Android 12 or older",
    "Create a room" to "Give it a name students will recognise",
    "Show the QR code" to "Or read out the six-character code",
    "Approve students" to "Each one only needs approval once",
    "Start teaching" to "Keep this phone in the room. It connects everyone",
)

private val studentSteps = listOf(
    "Turn on Bluetooth" to "Also Location, on Android 12 or older",
    "Tap Join room" to "Enter the name your teacher knows",
    "Scan the QR code" to "Or type the code, or pick the room from the list",
    "Wait for approval" to "Your teacher lets you in",
    "Ask and share" to "Classmates never see what you send",
)

/** What to switch on, and what to do, for both roles. */
@Composable
fun GuideScreen(onBack: () -> Unit) {
    val fixer = rememberDeviceFixer()
    var teacher by rememberSaveable { mutableStateOf(true) }
    Scaffold(topBar = { HuddleTopBar("How it works", onBack) }) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text("This phone", style = MaterialTheme.typography.titleLarge)
            Checklist(fixer)
            Text("Every phone in the room needs the same switches on.", color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = teacher, onClick = { teacher = true }, label = { Text("I'm teaching") })
                FilterChip(selected = !teacher, onClick = { teacher = false }, label = { Text("I'm a student") })
            }
            (if (teacher) teacherSteps else studentSteps).forEachIndexed { index, (step, detail) ->
                StepRow(index + 1, step, detail)
            }
        }
    }
}

@Composable
fun StepRow(number: Int, title: String, detail: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier
                .size(32.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.primary),
            contentAlignment = Alignment.Center,
        ) { Text("$number", color = MaterialTheme.colorScheme.onPrimary, style = MaterialTheme.typography.titleMedium) }
        Column {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(detail, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** What to tell someone whose phone cannot find the other one. */
fun notFoundTips(status: DeviceStatus): List<Pair<String, String>> = buildList {
    add("Check the teacher's phone" to "Bluetooth on, room open, Huddle on screen")
    add("Move closer" to "Stay within the same room")
    if (!status.location) add("Try turning on Location" to "Some phones only find others with it on")
    add("Restart Bluetooth" to "Turn it off and on, on both phones")
}
