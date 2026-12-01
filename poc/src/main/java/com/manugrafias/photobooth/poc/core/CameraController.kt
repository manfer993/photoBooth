package com.manugrafias.photobooth.poc.core

import android.graphics.BitmapFactory
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import com.manugrafias.photobooth.camera.CameraConfig
import com.manugrafias.photobooth.camera.CameraService
import com.manugrafias.photobooth.camera.CameraState
import com.manugrafias.photobooth.camera.CaptureTarget
import com.manugrafias.photobooth.camera.CapturedPhoto
import com.manugrafias.photobooth.camera.FocusResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File

data class CameraUiState(
    val busy: Boolean = false,
    val lastFocus: FocusResult? = null,
    val lastCaptureSummary: String? = null,
    val lastCaptureThumbnail: ImageBitmap? = null,
    val focusPoint: Pair<Float, Float>? = null,
    val zoom: Int = 1,
    val autoFocusBeforeCapture: Boolean = true,
    val message: String? = null,
)

/** Manual camera actions of the "Cámara" tab. */
class CameraController(
    private val camera: CameraService,
    private val config: MutableStateFlow<CameraConfig>,
    private val lastCapture: MutableStateFlow<CapturedPhoto?>,
    private val outputRoot: File,
    private val log: PocLog,
    private val scope: CoroutineScope,
) {
    private val _state = MutableStateFlow(CameraUiState())
    val state: StateFlow<CameraUiState> = _state.asStateFlow()

    fun connect() = action("connect") { camera.connect() }

    fun disconnect() = action("disconnect") { camera.disconnect() }

    fun setAutoFocusBeforeCapture(enabled: Boolean) = _state.update { it.copy(autoFocusBeforeCapture = enabled) }

    fun autoFocus() = action("af") {
        val result = camera.autoFocus()
        _state.update { it.copy(lastFocus = result) }
    }

    fun focusAt(x: Float, y: Float) = action("focus-point") {
        _state.update { it.copy(focusPoint = x to y) }
        camera.setFocusPoint(x, y)
        val result = camera.autoFocus()
        _state.update { it.copy(lastFocus = result) }
    }

    /** Saves the choice and, when the camera is connected, applies it right away. */
    fun setCaptureTarget(target: CaptureTarget) = action("capture-target") {
        config.value = config.value.copy(captureTarget = target)
        if (camera.state.value is CameraState.Connected) camera.setCaptureTarget(target)
    }

    fun zoom(level: Int) = action("zoom") {
        camera.setLiveViewZoom(level)
        _state.update { it.copy(zoom = level) }
    }

    fun capture() = action("capture") {
        if (_state.value.autoFocusBeforeCapture) {
            val focus = camera.autoFocus()
            _state.update { it.copy(lastFocus = focus) }
        }
        val photo = camera.capture()
        lastCapture.value = photo
        val file = File(outputRoot, "capturas/${System.currentTimeMillis()}_${photo.fileName}")
        file.parentFile?.mkdirs()
        file.writeBytes(photo.jpeg)
        val options = BitmapFactory.Options().apply { inSampleSize = 8 }
        val thumbnail = BitmapFactory.decodeByteArray(photo.jpeg, 0, photo.jpeg.size, options)
        val t = photo.timings
        _state.update {
            it.copy(
                lastCaptureThumbnail = thumbnail?.asImageBitmap(),
                lastCaptureSummary = "${photo.fileName} · ${photo.jpeg.size / 1024} KB · disparo→imagen ${t.shutterToObjectMs} ms · descarga ${t.downloadMs} ms · total ${t.totalMs} ms",
            )
        }
    }

    private fun action(name: String, block: suspend () -> Unit) {
        if (_state.value.busy) return
        _state.update { it.copy(busy = true, message = null) }
        scope.launch {
            try {
                block()
            } catch (e: Exception) {
                log.log("CAM", "$name failed: ${e.message}")
                _state.update { it.copy(message = "${e.message}") }
            } finally {
                _state.update { it.copy(busy = false) }
            }
        }
    }
}
