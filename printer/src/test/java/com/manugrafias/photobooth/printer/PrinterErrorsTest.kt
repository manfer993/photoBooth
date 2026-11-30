package com.manugrafias.photobooth.printer

import org.junit.Assert.assertEquals
import org.junit.Test

class PrinterErrorsTest {
    @Test
    fun `maps ipp reasons to booth errors`() {
        val errors = PrinterErrors.fromReasons(
            listOf("media-empty-error", "marker-supply-empty-error", "media-jam", "media-low-warning", "none"),
        )
        assertEquals(setOf(PrinterError.OUT_OF_PAPER, PrinterError.OUT_OF_INK, PrinterError.JAM), errors)
    }

    @Test
    fun `none means no errors`() {
        assertEquals(emptySet<PrinterError>(), PrinterErrors.fromReasons(listOf("none")))
    }
}
