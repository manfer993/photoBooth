package com.manugrafias.photobooth.printer.ipp

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream

class IppTest {

    /** Builds a fake printer response with the request builder (same wire format). */
    private fun response(status: Int, block: IppRequestBuilder.() -> Unit): ByteArray =
        IppRequestBuilder(operation = status, requestId = 9).apply(block).build()

    @Test
    fun `request starts with version operation and request id`() {
        val bytes = IppRequestBuilder(IppOperation.GET_PRINTER_ATTRIBUTES, 7).build()
        assertArrayEquals(byteArrayOf(0x02, 0x00, 0x00, 0x0B, 0, 0, 0, 7, IppTag.OPERATION_ATTRIBUTES.toByte()), bytes.copyOfRange(0, 9))
        assertEquals(IppTag.END_OF_ATTRIBUTES.toByte(), bytes.last())
    }

    @Test
    fun `parses printer attributes with multiple values`() {
        val bytes = response(0x0000) {
            group(IppTag.PRINTER_ATTRIBUTES)
            integer(IppTag.ENUM, "printer-state", 3)
            string(IppTag.KEYWORD, "printer-state-reasons", "media-empty-error", "marker-supply-low-warning")
            string(IppTag.MIME_MEDIA_TYPE, "document-format-supported", "image/jpeg", "image/pwg-raster")
        }

        val parsed = IppResponse.parse(bytes)

        assertTrue(parsed.isSuccessful)
        assertEquals(9, parsed.requestId)
        val printer = parsed.attributes(IppTag.PRINTER_ATTRIBUTES)
        assertEquals(listOf("3"), printer["printer-state"])
        assertEquals(listOf("media-empty-error", "marker-supply-low-warning"), printer["printer-state-reasons"])
        assertEquals(2, printer["document-format-supported"]?.size)
        assertEquals("utf-8", parsed.first(IppTag.OPERATION_ATTRIBUTES, "attributes-charset"))
    }

    @Test
    fun `parses nested collections`() {
        val bytes = response(0x0000) {
            group(IppTag.PRINTER_ATTRIBUTES)
            collection("media-col-default") {
                collection("media-size") {
                    integer("x-dimension", 10000)
                    integer("y-dimension", 14800)
                }
                integer("media-top-margin", 0)
            }
            integer(IppTag.INTEGER, "copies-default", 1)
        }

        val printer = IppResponse.parse(bytes).attributes(IppTag.PRINTER_ATTRIBUTES)

        assertEquals("{media-size={x-dimension=10000 y-dimension=14800} media-top-margin=0}", printer["media-col-default"]?.single())
        assertEquals(listOf("1"), printer["copies-default"])
    }

    @Test
    fun `media size from pwg names`() {
        assertEquals(MediaSize(10000, 14800), MediaSize.fromKeyword("jpn_hagaki_100x148mm"))
        assertEquals(MediaSize(10160, 15240), MediaSize.fromKeyword("na_index-4x6_4x6in"))
        assertNull(MediaSize.fromKeyword("custom"))
    }

    @Test
    fun `pwg line uses repeat runs and literal runs`() {
        val red = byteArrayOf(-1, 0, 0)
        val green = byteArrayOf(0, -1, 0)
        val blue = byteArrayOf(0, 0, -1)
        val line = red + red + red + green + blue
        val out = ByteArrayOutputStream()

        PwgRasterEncoder.writeLine(out, line, repeat = 4)

        val expected = byteArrayOf(4, 2) + red + (257 - 2).toByte() + green + blue
        assertArrayEquals(expected, out.toByteArray())
    }

    @Test
    fun `pwg page header has the expected size and dimensions`() {
        val page = PwgRasterEncoder.encode(4, 3, 300) { _, rgb -> rgb.fill(0x7F) }
        assertEquals("RaS2", String(page, 0, 4, Charsets.US_ASCII))
        assertEquals("PwgRaster", String(page, 4, 9, Charsets.US_ASCII))
        // 4 + 1796 header bytes, then one line (3 identical rows): repeat=2, run of 4 pixels.
        assertEquals(4 + 1796 + 1 + 1 + 3, page.size)
        assertEquals(2.toByte(), page[1800])
    }
}
