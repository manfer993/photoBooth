package com.manugrafias.photobooth.poc.tests

import com.manugrafias.photobooth.camera.CameraService
import com.manugrafias.photobooth.camera.CameraState
import com.manugrafias.photobooth.camera.FocusStatus
import com.manugrafias.photobooth.poc.core.CsvWriter
import com.manugrafias.photobooth.poc.core.FrameSample
import com.manugrafias.photobooth.poc.core.LiveViewPipeline
import com.manugrafias.photobooth.poc.core.PocLog
import com.manugrafias.photobooth.poc.core.timestampForFiles
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File

data class SoakConfig(
    val durationMinutes: Int = 2,
    val captureIntervalSeconds: Int = 30,
    val autoFocusBeforeCapture: Boolean = true,
)

data class SoakProgress(
    val running: Boolean = false,
    val elapsedSeconds: Long = 0,
    val totalSeconds: Long = 0,
    val frames: Long = 0,
    /** Average fps over windows without a capture (the capture pauses live view on purpose). */
    val liveViewFps: Double = 0.0,
    val worstWindowFps: Double = 0.0,
    val p95FetchMs: Long = 0,
    val capturesOk: Int = 0,
    val capturesFailed: Int = 0,
    val focusFailures: Int = 0,
    val disconnections: Int = 0,
    val lastCapture: String = "",
    /** Capture errors and disconnections, newest last, shown on screen and in the summary. */
    val errors: List<String> = emptyList(),
    val verdict: String? = null,
    val outputDir: String = "",
)

/**
 * Test 1 of phase 0: live view for N minutes with one capture every M seconds, measuring
 * frame rate, latency, focus and disconnections. Results go to CSV files plus a summary.
 */
class SoakTestRunner(
    private val camera: CameraService,
    private val pipeline: LiveViewPipeline,
    private val outputRoot: File,
    private val log: PocLog,
    private val scope: CoroutineScope,
) {
    private val _progress = MutableStateFlow(SoakProgress())
    val progress: StateFlow<SoakProgress> = _progress.asStateFlow()

    private var job: Job? = null
    private var runStartedAt = 0L

    fun start(config: SoakConfig) {
        if (job?.isActive == true) return
        job = scope.launch { run(config) }
    }

    fun stop() {
        job?.cancel()
    }

    private suspend fun run(config: SoakConfig) {
        val dir = File(outputRoot, "prueba1-${timestampForFiles()}").apply { mkdirs() }
        val framesCsv = CsvWriter(File(dir, "frames.csv"), listOf("window_start_ms", "frames", "fps", "avg_fetch_ms", "max_fetch_ms", "max_gap_ms", "had_capture"))
        val capturesCsv = CsvWriter(File(dir, "captures.csv"), listOf("index", "started_ms", "af_status", "af_ms", "shutter_to_object_ms", "download_ms", "total_ms", "bytes", "ok", "error"))
        val eventsCsv = CsvWriter(File(dir, "events.csv"), listOf("time_ms", "event", "detail"))
        val totalSeconds = config.durationMinutes * 60L
        val startedAt = System.currentTimeMillis()
        runStartedAt = startedAt
        _progress.value = SoakProgress(running = true, totalSeconds = totalSeconds, outputDir = dir.absolutePath)
        log.log("P1", "start $config -> ${dir.absolutePath}")

        val windows = WindowAccumulator(startedAt, framesCsv)
        val startedPipeline = !pipeline.isRunning
        if (startedPipeline) pipeline.start()

        val frameJob = scope.launch {
            pipeline.samples.collect { sample ->
                windows.add(sample)
                _progress.update { it.copy(frames = it.frames + 1) }
            }
        }
        val flushJob = scope.launch {
            while (isActive) {
                delay(1_000)
                windows.flushIfDue(System.currentTimeMillis())
                _progress.update {
                    it.copy(
                        elapsedSeconds = (System.currentTimeMillis() - startedAt) / 1000,
                        liveViewFps = windows.averageFps(),
                        worstWindowFps = windows.worstFps(),
                        p95FetchMs = windows.p95FetchMs(),
                    )
                }
            }
        }
        val stateJob = scope.launch {
            var wasConnected = camera.state.value is CameraState.Connected
            camera.state.collect { state ->
                val connected = state is CameraState.Connected
                if (wasConnected && !connected) {
                    eventsCsv.row(System.currentTimeMillis(), "disconnect", state.toString())
                    _progress.update {
                        it.copy(
                            disconnections = it.disconnections + 1,
                            errors = it.errors + "${formatElapsed(startedAt)} desconexión: ${(state as? CameraState.Error)?.message ?: state}",
                        )
                    }
                } else if (!wasConnected && connected) {
                    eventsCsv.row(System.currentTimeMillis(), "connect", state.toString())
                }
                wasConnected = connected
            }
        }

        var index = 0
        try {
            var nextCaptureAt = startedAt + config.captureIntervalSeconds * 1000L
            while (System.currentTimeMillis() - startedAt < totalSeconds * 1000) {
                delay((nextCaptureAt - System.currentTimeMillis()).coerceIn(0, 1_000))
                if (System.currentTimeMillis() < nextCaptureAt) continue
                nextCaptureAt += config.captureIntervalSeconds * 1000L
                index++
                captureOnce(index, config, dir, capturesCsv, windows)
            }
            val final = _progress.value.copy(running = false, elapsedSeconds = totalSeconds)
            val verdict = verdict(final, index)
            _progress.value = final.copy(verdict = verdict)
            File(dir, "summary.txt").writeText(summary(config, _progress.value, index))
            log.log("P1", "finished: $verdict")
        } finally {
            windows.flushIfDue(System.currentTimeMillis(), force = true)
            frameJob.cancel()
            flushJob.cancel()
            stateJob.cancel()
            if (startedPipeline) pipeline.stop()
            _progress.update { it.copy(running = false) }
        }
    }

    private suspend fun captureOnce(index: Int, config: SoakConfig, dir: File, csv: CsvWriter, windows: WindowAccumulator) {
        val started = System.currentTimeMillis()
        windows.startCapture()
        var afStatus = "skipped"
        var afMs = 0L
        try {
            if (camera.state.value !is CameraState.Connected) {
                // Give the automatic reconnection a chance before counting the capture as failed.
                withTimeoutOrNull(RECONNECT_WAIT_MS) { camera.state.first { it is CameraState.Connected } }
            }
            if (config.autoFocusBeforeCapture) {
                val focus = camera.autoFocus()
                afStatus = focus.status.name
                afMs = focus.durationMs
                if (focus.status == FocusStatus.FAILED) _progress.update { it.copy(focusFailures = it.focusFailures + 1) }
            }
            val photo = camera.capture()
            File(dir, "captures/%03d_%s".format(index, photo.fileName)).apply { parentFile?.mkdirs() }.writeBytes(photo.jpeg)
            val t = photo.timings
            csv.row(index, started, afStatus, afMs, t.shutterToObjectMs, t.downloadMs, t.totalMs, photo.jpeg.size, true, "")
            _progress.update {
                it.copy(capturesOk = it.capturesOk + 1, lastCapture = "#$index AF=$afStatus ${afMs}ms, total ${t.totalMs}ms, ${photo.jpeg.size / 1024} KB")
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val message = e.message + (e.cause?.message?.let { " ($it)" } ?: "")
            csv.row(index, started, afStatus, afMs, "", "", System.currentTimeMillis() - started, 0, false, message)
            _progress.update {
                it.copy(
                    capturesFailed = it.capturesFailed + 1,
                    lastCapture = "#$index ERROR $message",
                    errors = it.errors + "${formatElapsed(runStartedAt)} captura #$index (AF=$afStatus): $message",
                )
            }
            log.log("P1", "capture $index failed: $message")
        } finally {
            windows.endCapture()
        }
    }

    private fun formatElapsed(since: Long): String {
        val seconds = (System.currentTimeMillis() - since) / 1000
        return "%d:%02d".format(seconds / 60, seconds % 60)
    }

    private fun verdict(p: SoakProgress, captures: Int): String {
        val problems = buildList {
            if (p.liveViewFps < TARGET_FPS) add("fps %.1f < %d".format(p.liveViewFps, TARGET_FPS))
            if (p.disconnections > 0) add("${p.disconnections} desconexiones")
            if (p.capturesFailed > 0) add("${p.capturesFailed}/$captures capturas fallidas")
        }
        return if (problems.isEmpty()) "PASA" else "NO PASA: " + problems.joinToString("; ")
    }

    private fun summary(config: SoakConfig, p: SoakProgress, captures: Int) = """
        Prueba 1 — vista en vivo, autoenfoque y disparo
        Configuración: ${config.durationMinutes} min, una captura cada ${config.captureIntervalSeconds} s, AF antes de disparar=${config.autoFocusBeforeCapture}
        Cuadros recibidos: ${p.frames}
        FPS promedio (sin ventanas con captura): ${"%.1f".format(p.liveViewFps)} (meta >= $TARGET_FPS)
        Peor ventana de 10 s: ${"%.1f".format(p.worstWindowFps)} fps
        Latencia de lectura p95: ${p.p95FetchMs} ms (lectura USB + espera; el retraso total se mide con cronómetro)
        Capturas: ${p.capturesOk} ok / ${p.capturesFailed} fallidas de $captures
        Fallas de enfoque reportadas: ${p.focusFailures}
        Desconexiones: ${p.disconnections}
        Resultado: ${p.verdict}
    """.trimIndent() + "\n" +
        (if (p.errors.isEmpty()) "" else "Errores:\n" + p.errors.joinToString("\n") { "- $it" } + "\n")

    /** Groups frame samples in 10 second windows and writes one CSV row per window. */
    private class WindowAccumulator(start: Long, private val csv: CsvWriter) {
        private var windowStart = start
        private var frames = 0
        private var fetchSum = 0L
        private var fetchMax = 0L
        private var maxGap = 0L
        private var lastFrameAt = start
        private var hadCapture = false
        private var captureActive = false
        private val cleanFps = mutableListOf<Double>()
        private val fetchTimes = ArrayList<Long>()

        @Synchronized
        fun add(sample: FrameSample) {
            frames++
            fetchSum += sample.fetchMs
            fetchMax = maxOf(fetchMax, sample.fetchMs)
            maxGap = maxOf(maxGap, sample.atMs - lastFrameAt)
            lastFrameAt = sample.atMs
            fetchTimes += sample.fetchMs
        }

        /** Live view pauses while a capture runs; every window it overlaps is excluded from the average. */
        @Synchronized
        fun startCapture() {
            captureActive = true
            hadCapture = true
        }

        @Synchronized
        fun endCapture() {
            captureActive = false
            hadCapture = true
        }

        @Synchronized
        fun flushIfDue(now: Long, force: Boolean = false) {
            if (now - windowStart < WINDOW_MS && !force) return
            val seconds = (minOf(now, windowStart + WINDOW_MS) - windowStart) / 1000.0
            if (seconds <= 0) return
            val fps = frames / seconds
            csv.row(windowStart, frames, "%.2f".format(fps), if (frames > 0) fetchSum / frames else 0, fetchMax, maxGap, hadCapture)
            if (!hadCapture && seconds >= WINDOW_MS / 1000.0) cleanFps += fps
            windowStart += WINDOW_MS
            frames = 0
            fetchSum = 0
            fetchMax = 0
            maxGap = 0
            hadCapture = captureActive
        }

        @Synchronized
        fun averageFps(): Double = if (cleanFps.isEmpty()) 0.0 else cleanFps.average()

        @Synchronized
        fun worstFps(): Double = cleanFps.minOrNull() ?: 0.0

        @Synchronized
        fun p95FetchMs(): Long {
            if (fetchTimes.isEmpty()) return 0
            val sorted = fetchTimes.sorted()
            return sorted[((sorted.size - 1) * 0.95).toInt()]
        }

        companion object {
            const val WINDOW_MS = 10_000L
        }
    }

    companion object {
        const val TARGET_FPS = 15
        private const val RECONNECT_WAIT_MS = 20_000L
    }
}
