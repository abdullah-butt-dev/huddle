package com.huddle.app

import android.app.Application
import com.huddle.app.di.AppContainer
import com.huddle.app.session.SessionService
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

class HuddleApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        container.scope.launch {
            // Turning Bluetooth back on is enough. Nobody has to find a Retry button afterwards.
            container.device.status.map { it.ready }.distinctUntilChanged().drop(1).collectLatest { ready ->
                if (ready) {
                    delay(RADIO_START_MS)
                    container.sessions.recover()
                }
            }
        }
        container.scope.launch {
            container.sessions.roomNeedingService.map { it?.name }.distinctUntilChanged().collect { name ->
                if (name != null) SessionService.start(this@HuddleApp, name) else SessionService.stop(this@HuddleApp)
            }
        }
    }

    private companion object {
        /** Nearby refuses to start in the first moment after Bluetooth comes on. */
        const val RADIO_START_MS = 900L
    }
}
