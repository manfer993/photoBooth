package com.manugrafias.photobooth.printer.ipp

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer

/**
 * Encodes a single page as PWG Raster (PWG 5102.4), 8-bit sRGB. This is the format every
 * IPP Everywhere / Mopria printer must accept, used as fallback when JPEG is not supported.
 */
object PwgRasterEncoder {
    private const val HEADER_SIZE = 1796
    private const val COLOR_SPACE_SRGB = 19
    private const val BYTES_PER_PIXEL = 3

    /**
     * @param readRow fills the given buffer (width * 3 bytes, RGB) with row `y`.
     */
    fun encode(
        width: Int,
        height: Int,
        dpi: Int,
        pageSizeName: String = "",
        readRow: (y: Int, rgb: ByteArray) -> Unit,
    ): ByteArray {
        val out = ByteArrayOutputStream(width * height)
        out.write("RaS2".toByteArray(Charsets.US_ASCII))
        out.write(header(width, height, dpi, pageSizeName))

        var previous = ByteArray(width * BYTES_PER_PIXEL)
        var current = ByteArray(width * BYTES_PER_PIXEL)
        var repeat = -1
        for (y in 0 until height) {
            readRow(y, current)
            if (repeat >= 0 && repeat < 255 && current.contentEquals(previous)) {
                repeat++
                continue
            }
            if (repeat >= 0) writeLine(out, previous, repeat)
            val swap = previous
            previous = current
            current = swap
            repeat = 0
        }
        if (repeat >= 0) writeLine(out, previous, repeat)
        return out.toByteArray()
    }

    internal fun header(width: Int, height: Int, dpi: Int, pageSizeName: String): ByteArray {
        val b = ByteBuffer.allocate(HEADER_SIZE) // big endian by default
        putString(b, 0, "PwgRaster")
        b.putInt(276, dpi).putInt(280, dpi) // HWResolution
        b.putInt(340, 1) // NumCopies (copies are requested through IPP)
        b.putInt(352, width * 72 / dpi).putInt(356, height * 72 / dpi) // PageSize in points
        b.putInt(372, width).putInt(376, height)
        b.putInt(384, 8) // BitsPerColor
        b.putInt(388, 8 * BYTES_PER_PIXEL) // BitsPerPixel
        b.putInt(392, width * BYTES_PER_PIXEL) // BytesPerLine
        b.putInt(396, 0) // ColorOrder: chunky
        b.putInt(400, COLOR_SPACE_SRGB)
        b.putInt(420, BYTES_PER_PIXEL) // NumColors
        b.putInt(452, 1) // TotalPageCount
        b.putInt(456, 1).putInt(460, 1) // CrossFeedTransform, FeedTransform
        b.putInt(464, 0).putInt(468, 0).putInt(472, width).putInt(476, height) // ImageBox
        putString(b, 1732, pageSizeName)
        return b.array()
    }

    /** Line repeat byte followed by PackBits-like pixel runs (PWG 5102.4 section 4.3.5). */
    internal fun writeLine(out: ByteArrayOutputStream, line: ByteArray, repeat: Int) {
        out.write(repeat)
        val pixels = line.size / BYTES_PER_PIXEL
        var i = 0
        while (i < pixels) {
            if (i + 1 < pixels && samePixel(line, i, i + 1)) {
                var count = 2
                while (i + count < pixels && count < 128 && samePixel(line, i, i + count)) count++
                out.write(count - 1)
                out.write(line, i * BYTES_PER_PIXEL, BYTES_PER_PIXEL)
                i += count
            } else {
                var count = 1
                while (i + count < pixels && count < 128 &&
                    !(i + count + 1 < pixels && samePixel(line, i + count, i + count + 1))
                ) count++
                out.write(if (count == 1) 0 else 257 - count)
                out.write(line, i * BYTES_PER_PIXEL, count * BYTES_PER_PIXEL)
                i += count
            }
        }
    }

    private fun samePixel(line: ByteArray, a: Int, b: Int): Boolean {
        val pa = a * BYTES_PER_PIXEL
        val pb = b * BYTES_PER_PIXEL
        return line[pa] == line[pb] && line[pa + 1] == line[pb + 1] && line[pa + 2] == line[pb + 2]
    }

    private fun putString(b: ByteBuffer, offset: Int, value: String) {
        val bytes = value.toByteArray(Charsets.US_ASCII).take(63)
        bytes.forEachIndexed { index, byte -> b.put(offset + index, byte) }
    }
}
