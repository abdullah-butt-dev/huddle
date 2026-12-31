package com.huddle.app.ui.join

import android.Manifest
import android.content.Context
import android.util.Size
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.huddle.app.device.Need
import com.huddle.app.permissions.NearbyPermissions
import com.huddle.app.qr.QrAnalyzer
import com.huddle.app.ui.components.HuddleTopBar
import com.huddle.app.ui.components.PrimaryButton
import com.huddle.app.ui.components.SecondaryButton
import com.huddle.app.ui.components.StateMessage
import com.huddle.app.ui.setup.openSettings
import java.util.concurrent.Executors

@Composable
fun ScannerScreen(error: String?, onText: (String) -> Unit, onClose: () -> Unit) {
    val context = LocalContext.current
    var granted by remember { mutableStateOf(hasCamera(context)) }
    var refused by remember { mutableStateOf(false) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        granted = it
        refused = !it
    }
    LaunchedEffect(Unit) { if (!granted) launcher.launch(Manifest.permission.CAMERA) }
    BackHandler(onBack = onClose)

    Scaffold(topBar = { HuddleTopBar("Scan QR code", onClose) }) { padding ->
        Box(
            Modifier
                .fillMaxSize()
                .padding(padding),
            contentAlignment = Alignment.Center,
        ) {
            if (granted) {
                CameraPreview(onText)
                Box(
                    Modifier
                        .size(240.dp)
                        .border(3.dp, Color.White, MaterialTheme.shapes.large),
                )
                Text(
                    error ?: "Point at the code on your teacher's phone",
                    Modifier
                        .align(Alignment.BottomCenter)
                        .padding(32.dp)
                        .clip(MaterialTheme.shapes.medium)
                        .background(Color.Black.copy(alpha = 0.65f))
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    color = Color.White,
                    textAlign = TextAlign.Center,
                )
            } else if (refused) {
                StateMessage(
                    "Camera is off for Huddle",
                    body = "You can still type the room code or pick the room nearby.",
                    icon = Icons.Filled.PhotoCamera,
                ) {
                    PrimaryButton("Type the code instead", onClose)
                    SecondaryButton("Open app settings", { openSettings(context, Need.PERMISSION) })
                }
            }
        }
    }
}

@Composable
private fun CameraPreview(onText: (String) -> Unit) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val report by rememberUpdatedState(onText)
    val view = remember { PreviewView(context) }
    var failed by remember { mutableStateOf(false) }

    DisposableEffect(owner) {
        val worker = Executors.newSingleThreadExecutor()
        val main = ContextCompat.getMainExecutor(context)
        val future = ProcessCameraProvider.getInstance(context)
        var disposed = false
        future.addListener({
            if (disposed) return@addListener
            val preview = Preview.Builder().build().also { it.setSurfaceProvider(view.surfaceProvider) }
            val analysis = ImageAnalysis.Builder()
                .setResolutionSelector(
                    ResolutionSelector.Builder()
                        .setResolutionStrategy(
                            ResolutionStrategy(
                                Size(1280, 720), ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER,
                            ),
                        )
                        .build(),
                )
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .build()
            analysis.setAnalyzer(worker, QrAnalyzer { text -> main.execute { report(text) } })
            try {
                val provider = future.get()
                provider.unbindAll()
                provider.bindToLifecycle(owner, CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis)
            } catch (e: Exception) {
                // No back camera, or another app is holding it.
                failed = true
            }
        }, main)
        onDispose {
            disposed = true
            if (future.isDone) {
                try {
                    future.get().unbindAll()
                } catch (e: Exception) {
                    // The camera never started, so there is nothing to release.
                }
            }
            worker.shutdown()
        }
    }
    if (failed) {
        StateMessage("The camera is not available", body = "Type the room code instead.", icon = Icons.Filled.PhotoCamera)
    } else {
        AndroidView({ view }, Modifier.fillMaxSize())
    }
}

private fun hasCamera(context: Context) = NearbyPermissions.granted(context, Manifest.permission.CAMERA)
