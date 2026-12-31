package com.huddle.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import com.huddle.app.ui.HuddleNavigation
import com.huddle.app.ui.setup.LocalDeviceMonitor
import com.huddle.app.ui.theme.HuddleTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val container = (application as HuddleApp).container
        setContent {
            HuddleTheme {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    CompositionLocalProvider(LocalDeviceMonitor provides container.device) {
                        HuddleNavigation(container)
                    }
                }
            }
        }
    }
}
