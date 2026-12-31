package com.huddle.app.ui.setup

import android.app.Activity
import android.bluetooth.BluetoothAdapter
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalContext
import androidx.core.app.ActivityCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.google.android.gms.common.api.ResolvableApiException
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.LocationSettingsRequest
import com.google.android.gms.location.Priority
import com.huddle.app.device.DeviceMonitor
import com.huddle.app.device.DeviceStatus
import com.huddle.app.device.Need
import com.huddle.app.permissions.NearbyPermissions
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

val LocalDeviceMonitor = staticCompositionLocalOf<DeviceMonitor> { error("DeviceMonitor is not provided") }

class DeviceFixer(
    val status: DeviceStatus,
    private val opensSettings: (Need) -> Boolean,
    private val onFix: (Need) -> Unit,
) {
    fun fix(need: Need) = onFix(need)

    fun label(need: Need): String = when {
        need == Need.WIFI || opensSettings(need) -> "Open settings"
        need == Need.PERMISSION -> "Allow"
        need == Need.PLAY_SERVICES -> "Update"
        else -> "Turn on"
    }
}

/**
 * Turns things on from inside Huddle wherever Android allows it. The first tap shows the system's
 * own dialog. If the switch is still off afterwards, the exact settings page opens instead.
 */
@Composable
fun rememberDeviceFixer(): DeviceFixer {
    val context = LocalContext.current
    val monitor = LocalDeviceMonitor.current
    val status by monitor.status.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var tried by remember { mutableStateOf(emptySet<Need>()) }

    LifecycleResumeEffect(Unit) {
        monitor.refresh()
        onPauseOrDispose { }
    }

    /** Radios take a moment to start, so check for a few seconds before calling it a failure. */
    fun confirm(need: Need, accepted: Boolean) {
        scope.launch {
            repeat(10) {
                monitor.refresh()
                if (monitor.status.value.isOn(need)) return@launch
                delay(400)
            }
            tried = tried + need
            // The person said yes, but the phone did not do it. Take them to the switch.
            if (accepted) openSettings(context, need)
        }
    }

    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        monitor.refresh()
        val canAskAgain = context.findActivity()?.let { activity ->
            NearbyPermissions.required.any { ActivityCompat.shouldShowRequestPermissionRationale(activity, it) }
        } ?: false
        // Android stops showing the dialog after repeated refusals. Only settings work then.
        if (!NearbyPermissions.granted(context) && !canAskAgain) tried = tried + Need.PERMISSION
    }
    val bluetooth = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        confirm(Need.BLUETOOTH, accepted = it.resultCode == Activity.RESULT_OK)
    }
    val location = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) {
        confirm(Need.LOCATION, accepted = it.resultCode == Activity.RESULT_OK)
    }

    fun askForLocation() {
        val request = LocationSettingsRequest.Builder()
            .addLocationRequest(LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, 10_000L).build())
            .setAlwaysShow(true)
            .build()
        LocationServices.getSettingsClient(context).checkLocationSettings(request)
            .addOnSuccessListener { confirm(Need.LOCATION, accepted = true) }
            .addOnFailureListener { error ->
                if (error is ResolvableApiException) {
                    try {
                        location.launch(IntentSenderRequest.Builder(error.resolution).build())
                    } catch (e: ActivityNotFoundException) {
                        openSettings(context, Need.LOCATION)
                    }
                } else {
                    openSettings(context, Need.LOCATION)
                }
            }
    }

    return DeviceFixer(status, { it in tried }) { need ->
        when {
            need in tried || need == Need.WIFI || need == Need.PLAY_SERVICES -> openSettings(context, need)
            need == Need.PERMISSION ->
                permission.launch((NearbyPermissions.required + NearbyPermissions.optional).toTypedArray())
            need == Need.LOCATION -> askForLocation()
            else -> try {
                bluetooth.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE))
            } catch (e: ActivityNotFoundException) {
                openSettings(context, need)
            } catch (e: SecurityException) {
                openSettings(context, need)
            }
        }
    }
}

/** Opens the page that holds the switch, not the settings home. */
fun openSettings(context: Context, need: Need) {
    val intent = when (need) {
        Need.PERMISSION -> Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null),
        )
        Need.BLUETOOTH -> Intent(Settings.ACTION_BLUETOOTH_SETTINGS)
        Need.LOCATION -> Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)
        // Android 10 and newer slide a small Wi-Fi panel over Huddle.
        Need.WIFI -> Intent(if (Build.VERSION.SDK_INT >= 29) Settings.Panel.ACTION_WIFI else Settings.ACTION_WIFI_SETTINGS)
        Need.PLAY_SERVICES -> Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", "com.google.android.gms", null),
        )
    }
    try {
        context.startActivity(intent)
    } catch (e: ActivityNotFoundException) {
        try {
            context.startActivity(Intent(Settings.ACTION_SETTINGS))
        } catch (ignored: ActivityNotFoundException) {
            // Nothing can be opened. The checklist still says which switch to use.
        }
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
