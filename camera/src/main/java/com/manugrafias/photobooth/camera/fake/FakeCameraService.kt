package com.manugrafias.photobooth.camera.fake

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import com.manugrafias.photobooth.camera.CameraException
import com.manugrafias.photobooth.camera.CameraInfo
import com.manugrafias.photobooth.camera.CameraService
import com.manugrafias.photobooth.camera.CameraState
import com.manugrafias.photobooth.camera.CaptureTimings
import com.manugrafias.photobooth.camera.CapturedPhoto
import com.manugrafias.photobooth.camera.FocusResult
import com.manugrafias.photobooth.camera.FocusStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Simulated camera for developing and testing without the T7i connected. */
class FakeCameraService(
    private val frameIntervalMs: Long = 50,
    private val focusFailureRate: Float = 0f,
) : CameraService {

    private val _state = MutableStateFlow<CameraState>(CameraState.Disconnected)
    override val state: StateFlow<CameraState> = _state.asStateFlow()

    private val info = CameraInfo("Fake", "Simulated EOS", "1.0.0", "SIM-0001", batteryLevel = 100)
    private var liveView = false
    private var frameCount = 0
    private var focusX = 0.5f
    private var focusY = 0.5f
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val clock = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)

    override suspend fun connect() {
        _state.value = CameraState.Connecting
        delay(300)
        _state.value = CameraState.Connected(info, liveView)
    }

    override suspend fun disconnect() {
        liveView = false
        _state.value = CameraState.Disconnected
    }

    override suspend fun startLiveView() {
        requireConnected()
        liveView = true
        _state.value = CameraState.Connected(info, true)
    }

    override suspend fun stopLiveView() {
        liveView = false
        _state.value = CameraState.Connected(info, false)
    }

    override suspend fun fetchLiveViewFrame(): ByteArray? {
        requireConnected()
        if (!liveView) return null
        delay(frameIntervalMs)
        return withContext(Dispatchers.Default) { render(960, 640, "LV #${frameCount++}", quality = 70) }
    }

    override suspend fun autoFocus(): FocusResult {
        requireConnected()
        delay(400)
        val failed = Math.random() < focusFailureRate
        return FocusResult(if (failed) FocusStatus.FAILED else FocusStatus.FOCUSED, 400, 0x2001)
    }

    override suspend fun setFocusPoint(x: Float, y: Float) {
        focusX = x
        focusY = y
    }

    override suspend fun setLiveViewZoom(level: Int) = Unit

    override suspend fun setCaptureTarget(target: com.manugrafias.photobooth.camera.CaptureTarget) = target

    override suspend fun capture(): CapturedPhoto {
        requireConnected()
        val startedAt = System.currentTimeMillis()
        delay(700)
        val jpeg = withContext(Dispatchers.Default) { render(3000, 2000, "CAPTURA", quality = 92) }
        val total = System.currentTimeMillis() - startedAt
        return CapturedPhoto(jpeg, "SIM_$startedAt.JPG", CaptureTimings(600, total - 600, total))
    }

    private fun requireConnected() {
        if (_state.value !is CameraState.Connected) throw CameraException("Camera not connected")
    }

    private fun render(width: Int, height: Int, label: String, quality: Int): ByteArray {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val hue = (frameCount * 2 % 360).toFloat()
        canvas.drawColor(Color.HSVToColor(floatArrayOf(hue, 0.35f, 0.85f)))
        paint.color = Color.WHITE
        paint.textSize = height / 10f
        canvas.drawText(label, width * 0.05f, height * 0.2f, paint)
        canvas.drawText(clock.format(Date()), width * 0.05f, height * 0.35f, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = width / 200f
        val size = width / 12f
        canvas.drawRect(focusX * width - size, focusY * height - size, focusX * width + size, focusY * height + size, paint)
        paint.style = Paint.Style.FILL
        val out = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.JPEG, quality, out)
        bitmap.recycle()
        return out.toByteArray()
    }
}
