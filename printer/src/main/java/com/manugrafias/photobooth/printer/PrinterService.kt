package com.manugrafias.photobooth.printer

/**
 * Abstraction over the photo printer. The booth only depends on this interface so the Selphy can
 * be replaced (or simulated) without touching the rest of the app.
 */
interface PrinterService {
    suspend fun queryStatus(): PrinterStatus

    suspend fun print(document: PrintDocument, options: PrintOptions): Int

    suspend fun jobStatus(jobId: Int): PrintJobStatus
}

data class PrinterTarget(val host: String, val port: Int = 631, val path: String = "/ipp/print") {
    val httpUrl: String get() = "http://${hostForUrl()}:$port$path"
    val ippUri: String get() = "ipp://${hostForUrl()}:$port$path"

    private fun hostForUrl() = if (':' in host && !host.startsWith("[")) "[$host]" else host
}

enum class DocumentFormat(val mimeType: String) {
    JPEG("image/jpeg"),
    PWG_RASTER("image/pwg-raster"),
}

class PrintDocument(val format: DocumentFormat, val bytes: ByteArray, val name: String)

data class PrintOptions(
    val copies: Int = 1,
    /** IPP `media` keyword, e.g. `jpn_hagaki_100x148mm`. Null lets the printer choose. */
    val media: String? = null,
    /** Send `media-col` with zero margins to request borderless printing. */
    val borderless: Boolean = false,
    /** IPP `print-scaling` keyword (auto, fit, fill, none). Null omits the attribute. */
    val printScaling: String? = null,
)

enum class PrinterStateValue { IDLE, PROCESSING, STOPPED, UNKNOWN }

enum class PrinterError { OUT_OF_PAPER, OUT_OF_INK, JAM, COVER_OPEN, OFFLINE, OTHER }

data class PrinterStatus(
    val state: PrinterStateValue,
    val reasons: List<String>,
    val errors: Set<PrinterError>,
    val attributes: Map<String, List<String>>,
)

enum class JobState { PENDING, HELD, PROCESSING, STOPPED, CANCELED, ABORTED, COMPLETED, UNKNOWN }

data class PrintJobStatus(
    val jobId: Int,
    val state: JobState,
    val reasons: List<String>,
    val errors: Set<PrinterError>,
)

class PrinterException(message: String, cause: Throwable? = null) : Exception(message, cause)

/** Maps IPP state reason keywords (RFC 8011 / PWG 5100.9) to booth level errors. */
object PrinterErrors {
    fun fromReasons(reasons: List<String>): Set<PrinterError> = reasons
        .map { it.removeSuffix("-error").removeSuffix("-warning").removeSuffix("-report") }
        .mapNotNull { reason ->
            when {
                reason == "none" || reason.isBlank() -> null
                reason.startsWith("media-empty") || reason.startsWith("media-needed") ||
                    reason.startsWith("input-tray-missing") -> PrinterError.OUT_OF_PAPER
                reason.startsWith("marker-supply-empty") || reason.startsWith("toner-empty") ||
                    reason.startsWith("marker-supply-missing") || reason.startsWith("ink-empty") -> PrinterError.OUT_OF_INK
                reason.startsWith("media-jam") -> PrinterError.JAM
                reason.startsWith("door-open") || reason.startsWith("cover-open") -> PrinterError.COVER_OPEN
                reason.startsWith("offline") || reason.startsWith("shutdown") ||
                    reason.startsWith("connecting-to-device") -> PrinterError.OFFLINE
                reason.startsWith("other") -> PrinterError.OTHER
                // Warnings such as media-low or marker-supply-low are informative, not blocking.
                else -> null
            }
        }.toSet()
}
