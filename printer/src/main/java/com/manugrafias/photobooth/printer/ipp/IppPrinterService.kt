package com.manugrafias.photobooth.printer.ipp

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import com.manugrafias.photobooth.printer.JobState
import com.manugrafias.photobooth.printer.PrintDocument
import com.manugrafias.photobooth.printer.PrintJobStatus
import com.manugrafias.photobooth.printer.PrintOptions
import com.manugrafias.photobooth.printer.PrinterErrors
import com.manugrafias.photobooth.printer.PrinterException
import com.manugrafias.photobooth.printer.PrinterService
import com.manugrafias.photobooth.printer.PrinterStateValue
import com.manugrafias.photobooth.printer.PrinterStatus
import com.manugrafias.photobooth.printer.PrinterTarget
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.atomic.AtomicInteger

/**
 * Minimal IPP/1.1-2.0 client (RFC 8011) that prints straight to the printer over Wi-Fi Direct,
 * without the Android print dialog. Requests are bound to the Wi-Fi network so they keep working
 * when that network has no internet access.
 */
class IppPrinterService(
    context: Context,
    private val target: () -> PrinterTarget?,
    private val log: (String) -> Unit = {},
) : PrinterService {

    private val connectivity = context.applicationContext.getSystemService(ConnectivityManager::class.java)
    private val requestIds = AtomicInteger(1)
    private var ippVersion = IPP_2_0

    /** Full printer attribute dump, used by the phase 0 test to learn what the Selphy supports. */
    suspend fun printerAttributes(): Map<String, List<String>> =
        send { version -> getPrinterAttributesRequest(version) }.attributes(IppTag.PRINTER_ATTRIBUTES)

    override suspend fun queryStatus(): PrinterStatus {
        val attributes = printerAttributes()
        val reasons = attributes["printer-state-reasons"].orEmpty()
        val state = when (attributes["printer-state"]?.firstOrNull()) {
            "3" -> PrinterStateValue.IDLE
            "4" -> PrinterStateValue.PROCESSING
            "5" -> PrinterStateValue.STOPPED
            else -> PrinterStateValue.UNKNOWN
        }
        return PrinterStatus(state, reasons, PrinterErrors.fromReasons(reasons), attributes)
    }

    override suspend fun print(document: PrintDocument, options: PrintOptions): Int {
        val response = send(document.bytes) { version ->
            IppRequestBuilder(IppOperation.PRINT_JOB, requestIds.getAndIncrement(), version)
                .string(IppTag.URI, "printer-uri", requireTarget().ippUri)
                .string(IppTag.NAME, "requesting-user-name", USER_NAME)
                .string(IppTag.NAME, "job-name", document.name)
                .string(IppTag.MIME_MEDIA_TYPE, "document-format", document.format.mimeType)
                .group(IppTag.JOB_ATTRIBUTES)
                .integer(IppTag.INTEGER, "copies", options.copies)
                .apply {
                    if (options.media != null && !options.borderless) string(IppTag.KEYWORD, "media", options.media)
                    if (options.borderless) mediaCol(options.media)
                    options.printScaling?.let { string(IppTag.KEYWORD, "print-scaling", it) }
                }
                .build()
        }
        if (!response.isSuccessful) {
            val message = response.first(IppTag.OPERATION_ATTRIBUTES, "status-message").orEmpty()
            throw PrinterException("Print-Job rejected: ${statusName(response.statusCode)} $message".trim())
        }
        val unsupported = response.attributes(IppTag.UNSUPPORTED_ATTRIBUTES)
        if (unsupported.isNotEmpty()) log("IPP: printer ignored attributes $unsupported")
        return response.first(IppTag.JOB_ATTRIBUTES, "job-id")?.toIntOrNull()
            ?: throw PrinterException("Print-Job response without job-id")
    }

    override suspend fun jobStatus(jobId: Int): PrintJobStatus {
        val response = send { version ->
            IppRequestBuilder(IppOperation.GET_JOB_ATTRIBUTES, requestIds.getAndIncrement(), version)
                .string(IppTag.URI, "printer-uri", requireTarget().ippUri)
                .integer(IppTag.INTEGER, "job-id", jobId)
                .string(IppTag.NAME, "requesting-user-name", USER_NAME)
                .build()
        }
        val attributes = response.attributes(IppTag.JOB_ATTRIBUTES)
        val reasons = attributes["job-state-reasons"].orEmpty()
        val state = when (attributes["job-state"]?.firstOrNull()) {
            "3" -> JobState.PENDING
            "4" -> JobState.HELD
            "5" -> JobState.PROCESSING
            "6" -> JobState.STOPPED
            "7" -> JobState.CANCELED
            "8" -> JobState.ABORTED
            "9" -> JobState.COMPLETED
            else -> JobState.UNKNOWN
        }
        return PrintJobStatus(jobId, state, reasons, PrinterErrors.fromReasons(reasons))
    }

    private fun getPrinterAttributesRequest(version: Int) =
        IppRequestBuilder(IppOperation.GET_PRINTER_ATTRIBUTES, requestIds.getAndIncrement(), version)
            .string(IppTag.URI, "printer-uri", requireTarget().ippUri)
            .string(IppTag.NAME, "requesting-user-name", USER_NAME)
            .string(IppTag.KEYWORD, "requested-attributes", "all", "media-col-database")
            .build()

    /** Borderless request: media-col with zero margins and, when known, the media size. */
    private fun IppRequestBuilder.mediaCol(media: String?) = collection("media-col") {
        MediaSize.fromKeyword(media)?.let { size ->
            collection("media-size") {
                integer("x-dimension", size.widthHundredthsMm)
                integer("y-dimension", size.heightHundredthsMm)
            }
        }
        integer("media-bottom-margin", 0)
        integer("media-left-margin", 0)
        integer("media-right-margin", 0)
        integer("media-top-margin", 0)
    }

    private suspend fun send(document: ByteArray? = null, request: (Int) -> ByteArray): IppResponse =
        withContext(Dispatchers.IO) {
            var response = post(request(ippVersion), document)
            if (response.statusCode == STATUS_VERSION_NOT_SUPPORTED && ippVersion == IPP_2_0) {
                log("IPP: printer does not support IPP/2.0, falling back to 1.1")
                ippVersion = IPP_1_1
                response = post(request(ippVersion), document)
            }
            response
        }

    private fun post(header: ByteArray, document: ByteArray?): IppResponse {
        val url = URL(requireTarget().httpUrl)
        val network = wifiNetwork()
        val connection = (network?.openConnection(url) ?: url.openConnection()) as HttpURLConnection
        val startedAt = System.currentTimeMillis()
        try {
            connection.requestMethod = "POST"
            connection.doOutput = true
            connection.connectTimeout = CONNECT_TIMEOUT_MS
            connection.readTimeout = READ_TIMEOUT_MS
            connection.setRequestProperty("Content-Type", "application/ipp")
            connection.setFixedLengthStreamingMode(header.size.toLong() + (document?.size ?: 0))
            connection.outputStream.use { out ->
                out.write(header)
                document?.let(out::write)
            }
            val code = connection.responseCode
            if (code != HttpURLConnection.HTTP_OK) throw PrinterException("HTTP $code from printer")
            val body = connection.inputStream.use { it.readBytes() }
            return IppResponse.parse(body).also {
                log("IPP: ${statusName(it.statusCode)} in ${System.currentTimeMillis() - startedAt}ms (${header.size + (document?.size ?: 0)}B sent, via ${if (network != null) "Wi-Fi" else "default"})")
            }
        } catch (e: IOException) {
            throw PrinterException("Printer unreachable at $url: ${e.message}", e)
        } finally {
            connection.disconnect()
        }
    }

    @Suppress("DEPRECATION")
    private fun wifiNetwork(): Network? = connectivity.allNetworks.firstOrNull { network ->
        connectivity.getNetworkCapabilities(network)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
    }

    private fun requireTarget() = target() ?: throw PrinterException("Printer address not configured")

    companion object {
        private const val IPP_2_0 = 0x0200
        private const val IPP_1_1 = 0x0101
        private const val STATUS_VERSION_NOT_SUPPORTED = 0x0503
        private const val CONNECT_TIMEOUT_MS = 5_000
        private const val READ_TIMEOUT_MS = 60_000
        private const val USER_NAME = "photobooth"

        fun statusName(code: Int): String = when (code) {
            0x0000 -> "successful-ok"
            0x0001 -> "successful-ok-ignored-or-substituted-attributes"
            0x0400 -> "client-error-bad-request"
            0x040A -> "client-error-document-format-not-supported"
            0x040B -> "client-error-attributes-or-values-not-supported"
            0x0500 -> "server-error-internal-error"
            0x0503 -> "server-error-version-not-supported"
            0x0507 -> "server-error-busy"
            else -> "status 0x%04X".format(code)
        }
    }
}

/** Media size parsed from a PWG self-describing media name (PWG 5101.1), e.g. `na_index-4x6_4x6in`. */
data class MediaSize(val widthHundredthsMm: Int, val heightHundredthsMm: Int) {
    companion object {
        private val pattern = Regex("""_(\d+(?:\.\d+)?)x(\d+(?:\.\d+)?)(mm|in)$""")

        fun fromKeyword(keyword: String?): MediaSize? {
            val match = keyword?.let(pattern::find) ?: return null
            val factor = if (match.groupValues[3] == "in") 2540.0 else 100.0
            return MediaSize(
                (match.groupValues[1].toDouble() * factor).toInt(),
                (match.groupValues[2].toDouble() * factor).toInt(),
            )
        }
    }
}
