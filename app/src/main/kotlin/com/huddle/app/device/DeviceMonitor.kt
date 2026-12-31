package com.huddle.app.device

import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.location.LocationManager
import android.net.wifi.WifiManager
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import com.google.android.gms.common.ConnectionResult
import com.google.android.gms.common.GoogleApiAvailability
import com.huddle.app.permissions.NearbyPermissions
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Things that must be on, in the order they have to be fixed. Wi-Fi only helps. */
enum class Need { PLAY_SERVICES, PERMISSION, BLUETOOTH, LOCATION, WIFI }

data class DeviceStatus(
    val playServices: Boolean,
    val permission: Boolean,
    val bluetooth: Boolean,
    val location: Boolean,
    val wifi: Boolean,
    /** Only Android 12L and older need the Location switch to find nearby phones. */
    val locationNeeded: Boolean,
) {
    val required: List<Need>
        get() = buildList {
            if (!playServices) add(Need.PLAY_SERVICES)
            add(Need.PERMISSION)
            add(Need.BLUETOOTH)
            if (locationNeeded) add(Need.LOCATION)
        }

    fun isOn(need: Need): Boolean = when (need) {
        Need.PLAY_SERVICES -> playServices
        Need.PERMISSION -> permission
        Need.BLUETOOTH -> bluetooth
        Need.LOCATION -> location
        Need.WIFI -> wifi
    }

    /** The next thing to fix, or null when this phone is ready. */
    val next: Need? get() = required.firstOrNull { !isOn(it) }
    val ready: Boolean get() = next == null
}

/** Watches the phone's switches, so every screen updates the moment one changes. */
class DeviceMonitor(private val context: Context) {
    private val _status = MutableStateFlow(read())
    val status: StateFlow<DeviceStatus> = _status.asStateFlow()

    init {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) = refresh()
        }
        val filter = IntentFilter().apply {
            addAction(BluetoothAdapter.ACTION_STATE_CHANGED)
            addAction(LocationManager.MODE_CHANGED_ACTION)
            addAction(LocationManager.PROVIDERS_CHANGED_ACTION)
            addAction(WifiManager.WIFI_STATE_CHANGED_ACTION)
        }
        // Only the system can send these, so listening openly is safe.
        ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_EXPORTED)
    }

    /** Permissions have no broadcast, so screens call this when they come back into view. */
    fun refresh() {
        _status.value = read()
    }

    private fun read() = DeviceStatus(
        playServices = GoogleApiAvailability.getInstance().isGooglePlayServicesAvailable(context) == ConnectionResult.SUCCESS,
        permission = NearbyPermissions.granted(context),
        bluetooth = context.getSystemService(BluetoothManager::class.java)?.adapter?.isEnabled == true,
        location = LocationManagerCompat.isLocationEnabled(context.getSystemService(LocationManager::class.java)),
        wifi = context.getSystemService(WifiManager::class.java)?.isWifiEnabled == true,
        locationNeeded = NearbyPermissions.needsLocationSwitch,
    )
}
