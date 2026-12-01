package com.manugrafias.photobooth.camera.ptp

/** One record of the EOS_GetEvent data phase. */
sealed interface EosEvent {
    /**
     * A new image is available on the camera (card or RAM). [format] is the PTP object format
     * code when the record carries it (0x3801 = JPEG).
     */
    data class ObjectAdded(
        val handle: Int,
        val type: Int,
        val fileName: String?,
        val format: Int? = null,
        val raw: ByteArray = ByteArray(0),
    ) : EosEvent {
        /** Images held in the camera buffer for the host must be released with TransferComplete. */
        val needsTransferComplete: Boolean
            get() = type == EosEventType.REQUEST_OBJECT_TRANSFER || type == EosEventType.REQUEST_OBJECT_TRANSFER64

        val isJpeg: Boolean?
            get() = when {
                format == PTP_FORMAT_JPEG -> true
                fileName != null -> fileName.endsWith(".JPG", ignoreCase = true) || fileName.endsWith(".JPEG", ignoreCase = true)
                format != null && format != 0 -> false
                else -> null
            }
    }

    data class PropertyChanged(val property: Int, val value: Long, val raw: ByteArray) : EosEvent {
        override fun equals(other: Any?) =
            other is PropertyChanged && other.property == property && other.value == value

        override fun hashCode() = 31 * property + value.hashCode()
    }

    class Other(val type: Int, val size: Int, val raw: ByteArray = ByteArray(0)) : EosEvent
}

/**
 * Parses the EOS_GetEvent payload: a list of records `[u32 size][u32 type][payload]` terminated
 * by a record of size 8 and type 0. Offsets follow libgphoto2 (PTP_ece_OA_* constants).
 */
object EosEventParser {
    private const val OBJECT_HANDLE_OFFSET = 8
    private const val OBJECT_FORMAT_OFFSET = 0x10
    private val FILE_NAME = Regex("^[A-Za-z0-9_]{1,16}\\.[A-Za-z0-9]{3,4}$")

    /** Record types announcing an image the host can download. */
    private val OBJECT_READY_TYPES = setOf(
        EosEventType.OBJECT_ADDED_EX,
        EosEventType.REQUEST_OBJECT_TRANSFER,
        EosEventType.OBJECT_ADDED_EX64,
        EosEventType.REQUEST_OBJECT_TRANSFER64,
    )

    fun parse(data: ByteArray): List<EosEvent> {
        val events = mutableListOf<EosEvent>()
        var offset = 0
        while (offset + 8 <= data.size) {
            val reader = PtpReader(data, offset)
            val size = reader.u32().toInt()
            val type = reader.u32().toInt()
            if (size < 8 || type == 0 || offset + size > data.size) break
            val record = data.copyOfRange(offset, offset + size)
            events += when (type) {
                in OBJECT_READY_TYPES -> objectAdded(record, type)
                EosEventType.PROP_VALUE_CHANGED -> propertyChanged(record)
                else -> EosEvent.Other(type, size, record)
            }
            offset += size
        }
        return events
    }

    private fun objectAdded(record: ByteArray, type: Int): EosEvent {
        if (record.size < OBJECT_HANDLE_OFFSET + 4) return EosEvent.Other(type, record.size, record)
        val handle = PtpReader(record, OBJECT_HANDLE_OFFSET).i32()
        val format = if (record.size >= OBJECT_FORMAT_OFFSET + 2) PtpReader(record, OBJECT_FORMAT_OFFSET).u16() else null
        return EosEvent.ObjectAdded(handle, type, findFileName(record), format, record)
    }

    /**
     * The file name offset differs between record versions (32 and 64 bit), so look for the
     * first null terminated `NAME.EXT` string after the fixed fields instead of trusting an offset.
     */
    private fun findFileName(record: ByteArray): String? {
        var start = OBJECT_FORMAT_OFFSET
        while (start < record.size) {
            var end = start
            while (end < record.size && record[end] in 0x20..0x7E) end++
            if (end > start && end < record.size && record[end] == 0.toByte()) {
                val candidate = String(record, start, end - start, Charsets.US_ASCII)
                if (FILE_NAME.matches(candidate)) return candidate
            }
            start = maxOf(end, start) + 1
        }
        return null
    }

    private fun propertyChanged(record: ByteArray): EosEvent {
        if (record.size < 12) return EosEvent.Other(EosEventType.PROP_VALUE_CHANGED, record.size)
        val reader = PtpReader(record, 8)
        val property = reader.u32().toInt()
        val value = if (reader.remaining >= 4) reader.u32() else 0L
        return EosEvent.PropertyChanged(property, value, record.copyOfRange(12, record.size))
    }

}

/** Extracts the JPEG frame from an EOS_GetViewFinderData payload. */
object EosLiveViewParser {
    fun extractJpeg(data: ByteArray): ByteArray? {
        // Payload is a list of blocks [u32 length][u32 type][bytes]; the image block is a JPEG.
        var offset = 0
        while (offset + 8 <= data.size) {
            val length = PtpReader(data, offset).u32().toInt()
            if (length < 8 || offset + length > data.size) break
            val start = offset + 8
            if (isJpegStart(data, start)) return data.copyOfRange(start, offset + length)
            offset += length
        }
        // Fallback: scan for the JPEG markers.
        val soi = (0 until data.size - 1).firstOrNull { isJpegStart(data, it) } ?: return null
        var eoi = data.size - 2
        while (eoi > soi && !(data[eoi] == 0xFF.toByte() && data[eoi + 1] == 0xD9.toByte())) eoi--
        return if (eoi > soi) data.copyOfRange(soi, eoi + 2) else null
    }

    private fun isJpegStart(data: ByteArray, at: Int) =
        at + 1 < data.size && data[at] == 0xFF.toByte() && data[at + 1] == 0xD8.toByte()
}
