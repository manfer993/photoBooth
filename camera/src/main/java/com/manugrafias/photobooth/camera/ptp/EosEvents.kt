package com.manugrafias.photobooth.camera.ptp

/** One record of the EOS_GetEvent data phase. */
sealed interface EosEvent {
    /** A new image is available on the camera (card or RAM). */
    data class ObjectAdded(val handle: Int, val type: Int, val fileName: String?) : EosEvent

    data class PropertyChanged(val property: Int, val value: Long, val raw: ByteArray) : EosEvent {
        override fun equals(other: Any?) =
            other is PropertyChanged && other.property == property && other.value == value

        override fun hashCode() = 31 * property + value.hashCode()
    }

    data class Other(val type: Int, val size: Int) : EosEvent
}

/**
 * Parses the EOS_GetEvent payload: a list of records `[u32 size][u32 type][payload]` terminated
 * by a record of size 8 and type 0. Offsets follow libgphoto2 (PTP_ece_OA_* constants).
 */
object EosEventParser {
    private const val OBJECT_HANDLE_OFFSET = 8
    private const val OBJECT_NAME_OFFSET = 0x28
    private const val OBJECT64_NAME_OFFSET = 0x2C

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
                EosEventType.OBJECT_ADDED_EX, EosEventType.REQUEST_OBJECT_TRANSFER ->
                    objectAdded(record, type, OBJECT_NAME_OFFSET)
                EosEventType.OBJECT_ADDED_EX64 -> objectAdded(record, type, OBJECT64_NAME_OFFSET)
                EosEventType.PROP_VALUE_CHANGED -> propertyChanged(record)
                else -> EosEvent.Other(type, size)
            }
            offset += size
        }
        return events
    }

    private fun objectAdded(record: ByteArray, type: Int, nameOffset: Int): EosEvent {
        if (record.size < OBJECT_HANDLE_OFFSET + 4) return EosEvent.Other(type, record.size)
        val handle = PtpReader(record, OBJECT_HANDLE_OFFSET).i32()
        val name = if (record.size > nameOffset) cString(record, nameOffset) else null
        return EosEvent.ObjectAdded(handle, type, name?.takeIf { it.isNotBlank() })
    }

    private fun propertyChanged(record: ByteArray): EosEvent {
        if (record.size < 12) return EosEvent.Other(EosEventType.PROP_VALUE_CHANGED, record.size)
        val reader = PtpReader(record, 8)
        val property = reader.u32().toInt()
        val value = if (reader.remaining >= 4) reader.u32() else 0L
        return EosEvent.PropertyChanged(property, value, record.copyOfRange(12, record.size))
    }

    private fun cString(bytes: ByteArray, offset: Int): String {
        var end = offset
        while (end < bytes.size && bytes[end] != 0.toByte()) end++
        return String(bytes, offset, end - offset, Charsets.US_ASCII)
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
