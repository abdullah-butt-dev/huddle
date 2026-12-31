package com.huddle.app.di

import android.content.Context
import com.huddle.app.data.LocalMembers
import com.huddle.app.data.LocalMessages
import com.huddle.app.data.LocalRooms
import com.huddle.app.data.db.HuddleDatabase
import com.huddle.app.data.settings.SettingsStore
import com.huddle.app.device.DeviceMonitor
import com.huddle.app.files.FileStore
import com.huddle.app.nearby.NearbyTransport
import com.huddle.app.session.SessionManager
import com.huddle.core.port.Clock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/** Everything with an app-long lifetime, wired by hand. */
class AppContainer(context: Context) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val clock = Clock(System::currentTimeMillis)
    private val database = HuddleDatabase.open(context)

    val settings = SettingsStore(context)
    val rooms = LocalRooms(database.rooms())
    val members = LocalMembers(database.members())
    val messages = LocalMessages(database.messages())
    val files = FileStore(context)
    val device = DeviceMonitor(context)
    val sessions = SessionManager(
        NearbyTransport(context), rooms, members, messages, files, settings, clock, scope,
    )
}
