package com.manugrafias.photobooth.poc

import android.content.Intent
import android.hardware.usb.UsbManager
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import com.manugrafias.photobooth.camera.CameraState
import com.manugrafias.photobooth.poc.ui.PocApp
import com.manugrafias.photobooth.poc.ui.PocTheme

class MainActivity : ComponentActivity() {
    private val graph get() = (application as PocApplication).graph

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Long tests run with the screen on; the booth app will add lock task mode in phase 3.
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setContent { PocTheme { PocApp(graph) } }
        handleUsbIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleUsbIntent(intent)
    }

    /** Launched by the system when the camera is plugged in: permission is already granted. */
    private fun handleUsbIntent(intent: Intent?) {
        if (intent?.action != UsbManager.ACTION_USB_DEVICE_ATTACHED) return
        if (graph.camera.state.value !is CameraState.Connected) graph.cameraController.connect()
    }
}
