package com.manugrafias.photobooth.poc.core

import android.graphics.BitmapFactory
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import com.manugrafias.photobooth.camera.CameraException
import com.manugrafias.photobooth.camera.CameraService
import com.manugrafias.photobooth.camera.CameraState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** One live view frame as measured by the pipeline. */
data class FrameSample(val atMs: Long, val fetchMs: Long, val decodeMs: Long, val bytes: Int)

data class LiveViewStats(
    val running: Boolean = false,
    val fps: Double = 0.0,
    val frames: Long = 0,
    val lastFetchMs: Long = 0,
    val lastDecodeMs: Long = 0,
    val errors: Int = 0,
    val frameWidth: Int = 0,
    val frameHeight: Int = 0,
)

/**
 * Pulls live view frames from the camera as fast as it delivers them, decodes them and exposes
 * the latest one to the UI, measuring frame rate and per frame latency (fetch + decode).
 */
class LiveViewPipeline(
    private val camera: CameraService,
    private val scope: CoroutineScope,
    private val log: PocLog,
) {
    private val _frame = MutableStateFlow<ImageBitmap?>(null)
    val frame: StateFlow<ImageBitmap?> = _frame.asStateFlow()

    private val _stats = MutableStateFlow(LiveViewStats())
    val stats: StateFlow<LiveViewStats> = _stats.asStateFlow()

    private val _samples = MutableSharedFlow<FrameSample>(extraBufferCapacity = 256)
    val samples: SharedFlow<FrameSample> = _samples

    private var job: Job? = null
    private val recent = ArrayDeque<Long>()

    val isRunning: Boolean get() = job?.isActive == true

    fun start() {
        if (isRunning) return
        job = scope.launch(Dispatchers.Default) {
            _stats.value = _stats.value.copy(running = true)
            runCatching { camera.startLiveView() }.onFailure { log.log("LV", "start failed: ${it.message}") }
            while (isActive) {
                val fetchStart = System.nanoTime()
                val jpeg = try {
                    camera.fetchLiveViewFrame()
                } catch (e: CameraException) {
                    recover(e)
                    continue
                }
                if (jpeg == null) {
                    delay(NOT_READY_DELAY_MS)
                    continue
                }
                val decodeStart = System.nanoTime()
                val bitmap = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size) ?: continue
                val now = System.currentTimeMillis()
                _frame.value = bitmap.asImageBitmap()
                val sample = FrameSample(
                    atMs = now,
                    fetchMs = (decodeStart - fetchStart) / 1_000_000,
                    decodeMs = (System.nanoTime() - decodeStart) / 1_000_000,
                    bytes = jpeg.size,
                )
                _samples.tryEmit(sample)
                updateStats(sample, bitmap.width, bitmap.height)
            }
        }
    }

    fun stop() {
        job?.cancel()
        job = null
        _stats.value = _stats.value.copy(running = false, fps = 0.0)
        scope.launch { runCatching { camera.stopLiveView() } }
    }

    private suspend fun recover(error: CameraException) {
        _stats.value = _stats.value.copy(errors = _stats.value.errors + 1)
        log.log("LV", "frame error: ${error.message}")
        val state = camera.state.value
        if (state !is CameraState.Connected) {
            // Wait for the camera service to reconnect, then resume live view.
            camera.state.first { it is CameraState.Connected }
            runCatching { camera.startLiveView() }
        } else if (!state.liveViewActive) {
            runCatching { camera.startLiveView() }
        } else {
            delay(ERROR_DELAY_MS)
        }
    }

    private fun updateStats(sample: FrameSample, width: Int, height: Int) {
        recent.addLast(sample.atMs)
        while (recent.isNotEmpty() && sample.atMs - recent.first() > FPS_WINDOW_MS) recent.removeFirst()
        val fps = if (recent.size > 1) (recent.size - 1) * 1000.0 / (recent.last() - recent.first()).coerceAtLeast(1) else 0.0
        _stats.value = _stats.value.copy(
            fps = fps,
            frames = _stats.value.frames + 1,
            lastFetchMs = sample.fetchMs,
            lastDecodeMs = sample.decodeMs,
            frameWidth = width,
            frameHeight = height,
        )
    }

    companion object {
        private const val FPS_WINDOW_MS = 2_000L
        private const val NOT_READY_DELAY_MS = 10L
        private const val ERROR_DELAY_MS = 300L
    }
}
