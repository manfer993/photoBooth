package com.manugrafias.photobooth.poc.tests

import com.manugrafias.photobooth.printer.DocumentFormat
import com.manugrafias.photobooth.printer.JobState
import com.manugrafias.photobooth.printer.PrintOptions
import com.manugrafias.photobooth.printer.PrinterService
import com.manugrafias.photobooth.printer.PrinterStatus
import com.manugrafias.photobooth.printer.PrinterTarget
import com.manugrafias.photobooth.printer.ipp.DiscoveredPrinter
import com.manugrafias.photobooth.printer.ipp.PrinterDiscovery
import com.manugrafias.photobooth.poc.core.CsvWriter
import com.manugrafias.photobooth.poc.core.PocLog
import com.manugrafias.photobooth.poc.core.timestampForFiles
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File

/** Print canvas candidates: the requirement (10x15 cm) and the Selphy postcard paper (100x148 mm). */
enum class PrintCanvas(val width: Int, val height: Int, val label: String) {
    FOUR_BY_SIX(1200, 1800, "10x15 cm · 1200x1800"),
    POSTCARD(1181, 1748, "100x148 mm · 1181x1748"),
}

enum class PrintSource { CHART, LAST_CAPTURE }

data class JobProgress(
    val jobId: Int,
    val state: JobState,
    val reasons: List<String>,
    /** Time from tapping "print" until the printer accepted the job (RNF-04 target: <= 5 s). */
    val acceptedMs: Long,
    val processingMs: Long? = null,
    val completedMs: Long? = null,
    val bytesSent: Int,
)

data class PrintTestState(
    val host: String = "",
    val port: String = "631",
    val path: String = "/ipp/print",
    val discovering: Boolean = false,
    val discovered: List<DiscoveredPrinter> = emptyList(),
    val busy: Boolean = false,
    val status: PrinterStatus? = null,
    val formats: List<String> = emptyList(),
    val mediaOptions: List<String> = emptyList(),
    val scalingOptions: List<String> = emptyList(),
    val format: DocumentFormat = DocumentFormat.JPEG,
    val media: String? = null,
    val borderless: Boolean = true,
    val scaling: String? = null,
    val copies: Int = 1,
    val canvas: PrintCanvas = PrintCanvas.FOUR_BY_SIX,
    val job: JobProgress? = null,
    val message: String? = null,
    val outputDir: String = "",
)

/** Test 2 of phase 0: silent IPP printing to the Selphy over Wi-Fi Direct. */
class PrintTestController(
    private val printer: PrinterService,
    private val attributesSource: suspend () -> Map<String, List<String>>,
    private val discovery: PrinterDiscovery,
    private val target: MutableStateFlow<PrinterTarget?>,
    private val lastCapture: () -> ByteArray?,
    outputRoot: File,
    private val log: PocLog,
    private val scope: CoroutineScope,
) {
    private val _state = MutableStateFlow(PrintTestState())
    val state: StateFlow<PrintTestState> = _state.asStateFlow()

    private val dir = File(outputRoot, "prueba2-${timestampForFiles()}")
    private val runs by lazy {
        CsvWriter(
            File(dir, "runs.csv"),
            listOf("time_ms", "source", "canvas", "format", "media", "borderless", "scaling", "copies", "bytes", "job_id", "accepted_ms", "processing_ms", "completed_ms", "final_state", "reasons", "error"),
        )
    }
    private var discoveryJob: Job? = null

    init {
        _state.update { it.copy(outputDir = dir.absolutePath) }
    }

    fun update(transform: (PrintTestState) -> PrintTestState) {
        _state.update(transform)
        val s = _state.value
        target.value = s.host.takeIf { it.isNotBlank() }?.let {
            PrinterTarget(it.trim(), s.port.toIntOrNull() ?: 631, s.path.ifBlank { "/ipp/print" })
        }
    }

    fun discover() {
        discoveryJob?.cancel()
        _state.update { it.copy(discovering = true, discovered = emptyList(), message = null) }
        discoveryJob = scope.launch {
            try {
                withTimeoutOrNull(DISCOVERY_TIMEOUT_MS) {
                    discovery.discover().collect { found ->
                        log.log("P2", "found ${found.name} at ${found.target.httpUrl}")
                        _state.update { s -> s.copy(discovered = (s.discovered + found).distinctBy { it.target }) }
                    }
                }
            } catch (e: Exception) {
                _state.update { it.copy(message = "Búsqueda falló: ${e.message}") }
            } finally {
                _state.update { it.copy(discovering = false) }
            }
        }
    }

    fun select(found: DiscoveredPrinter) = update {
        it.copy(host = found.target.host, port = found.target.port.toString(), path = found.target.path)
    }

    fun queryStatus() = launchBusy {
        val status = printer.queryStatus()
        val attributes = runCatching { attributesSource() }.getOrDefault(status.attributes)
        dir.mkdirs()
        File(dir, "attributes-${timestampForFiles()}.txt").writeText(
            attributes.entries.joinToString("\n") { (k, v) -> "$k = ${v.joinToString(" | ")}" },
        )
        val media = attributes["media-supported"].orEmpty()
        _state.update { s ->
            s.copy(
                status = status,
                formats = attributes["document-format-supported"].orEmpty(),
                mediaOptions = media,
                scalingOptions = attributes["print-scaling-supported"].orEmpty(),
                media = s.media ?: media.firstOrNull { "100x148" in it } ?: media.firstOrNull { "4x6" in it },
                format = if ("image/jpeg" !in attributes["document-format-supported"].orEmpty() &&
                    "image/pwg-raster" in attributes["document-format-supported"].orEmpty()
                ) DocumentFormat.PWG_RASTER else s.format,
                message = "Estado: ${status.state} · ${status.reasons.joinToString()}",
            )
        }
        log.log("P2", "status ${status.state} reasons=${status.reasons} errors=${status.errors}")
    }

    fun print(source: PrintSource) = launchBusy {
        val s = _state.value
        val tappedAt = System.currentTimeMillis()
        val bitmap = when (source) {
            PrintSource.CHART -> TestPattern.calibrationChart(s.canvas.width, s.canvas.height)
            PrintSource.LAST_CAPTURE -> TestPattern.cropToCanvas(
                lastCapture() ?: error("Todavía no hay una captura"), s.canvas.width, s.canvas.height,
            )
        }
        val document = TestPattern.toDocument(bitmap, s.format, "prueba2-${source.name.lowercase()}", s.media)
        bitmap.recycle()
        val options = PrintOptions(copies = s.copies, media = s.media, borderless = s.borderless, printScaling = s.scaling)
        log.log("P2", "print ${source.name} ${s.canvas} ${s.format} ${document.bytes.size / 1024}KB options=$options")

        var progress: JobProgress? = null
        var error: String? = null
        try {
            val jobId = printer.print(document, options)
            progress = JobProgress(jobId, JobState.PENDING, emptyList(), System.currentTimeMillis() - tappedAt, bytesSent = document.bytes.size)
            _state.update { it.copy(job = progress) }
            progress = followJob(progress, tappedAt)
        } catch (e: Exception) {
            error = e.message
            throw e
        } finally {
            val p = progress
            runs.row(
                tappedAt, source, s.canvas, s.format, s.media, s.borderless, s.scaling, s.copies, document.bytes.size,
                p?.jobId, p?.acceptedMs, p?.processingMs, p?.completedMs, p?.state, p?.reasons?.joinToString(" "), error,
            )
        }
    }

    private suspend fun followJob(initial: JobProgress, tappedAt: Long): JobProgress {
        var progress = initial
        val deadline = System.currentTimeMillis() + JOB_TIMEOUT_MS
        while (System.currentTimeMillis() < deadline) {
            delay(JOB_POLL_MS)
            val status = runCatching { printer.jobStatus(progress.jobId) }.getOrNull() ?: continue
            val elapsed = System.currentTimeMillis() - tappedAt
            progress = progress.copy(
                state = status.state,
                reasons = status.reasons,
                processingMs = progress.processingMs ?: elapsed.takeIf { status.state == JobState.PROCESSING },
                completedMs = progress.completedMs ?: elapsed.takeIf { status.state == JobState.COMPLETED },
            )
            _state.update { it.copy(job = progress) }
            if (status.state in FINAL_STATES) break
        }
        log.log("P2", "job ${progress.jobId} -> ${progress.state} accepted=${progress.acceptedMs}ms processing=${progress.processingMs} completed=${progress.completedMs}")
        return progress
    }

    private fun launchBusy(block: suspend () -> Unit) {
        if (_state.value.busy) return
        _state.update { it.copy(busy = true, message = null) }
        scope.launch {
            try {
                block()
            } catch (e: Exception) {
                log.log("P2", "error: ${e.message}")
                _state.update { it.copy(message = "Error: ${e.message}") }
            } finally {
                _state.update { it.copy(busy = false) }
            }
        }
    }

    companion object {
        private const val DISCOVERY_TIMEOUT_MS = 15_000L
        private const val JOB_TIMEOUT_MS = 5 * 60_000L
        private const val JOB_POLL_MS = 1_000L
        private val FINAL_STATES = setOf(JobState.COMPLETED, JobState.ABORTED, JobState.CANCELED)
    }
}
