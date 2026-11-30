package com.manugrafias.photobooth.poc.tests

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import com.manugrafias.photobooth.printer.DocumentFormat
import com.manugrafias.photobooth.printer.PrintDocument
import com.manugrafias.photobooth.printer.ipp.PwgRasterEncoder
import java.io.ByteArrayOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Images for test 2: a calibration chart and the last capture cropped to the print canvas. */
object TestPattern {
    /** 10 x 15 cm at 300 dpi, the canvas defined in the requirements. */
    const val WIDTH = 1200
    const val HEIGHT = 1800
    const val DPI = 300

    fun calibrationChart(width: Int = WIDTH, height: Int = HEIGHT): Bitmap {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        canvas.drawColor(Color.WHITE)

        // Nested frames at 0, 1, 2, 3, 4 and 5 mm from the edge reveal how much the printer crops.
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 3f
        paint.textSize = 22f
        for (mm in 0..5) {
            val inset = mm * DPI / 25.4f + 1.5f
            paint.color = if (mm % 2 == 0) Color.BLACK else Color.RED
            canvas.drawRect(inset, inset, width - inset, height - inset, paint)
        }
        paint.style = Paint.Style.FILL
        for (mm in 1..5) {
            val inset = mm * DPI / 25.4f
            paint.color = if (mm % 2 == 0) Color.BLACK else Color.RED
            canvas.drawText("$mm mm", inset + 8, height / 2f + mm * 30, paint)
        }

        // Primary and secondary color patches.
        val colors = intArrayOf(Color.RED, Color.GREEN, Color.BLUE, Color.CYAN, Color.MAGENTA, Color.YELLOW, Color.BLACK)
        val patch = (width - 200) / colors.size
        colors.forEachIndexed { i, color ->
            paint.color = color
            canvas.drawRect(100f + i * patch, 140f, 100f + (i + 1) * patch, 340f, paint)
        }
        // Gray ramp in 11 steps.
        val step = (width - 200) / 11
        for (i in 0..10) {
            val v = i * 255 / 10
            paint.color = Color.rgb(v, v, v)
            canvas.drawRect(100f + i * step, 380f, 100f + (i + 1) * step, 520f, paint)
        }
        // Skin tones, the colors that matter most in a photo booth.
        val skin = intArrayOf(0xFFF5D6C6.toInt(), 0xFFE8B796.toInt(), 0xFFC68863.toInt(), 0xFF8D5524.toInt(), 0xFF5C3A1E.toInt())
        val skinPatch = (width - 200) / skin.size
        skin.forEachIndexed { i, color ->
            paint.color = color
            canvas.drawRect(100f + i * skinPatch, 560f, 100f + (i + 1) * skinPatch, 760f, paint)
        }
        // Hue gradient.
        for (x in 100 until width - 100) {
            paint.color = Color.HSVToColor(floatArrayOf((x - 100) * 360f / (width - 200), 1f, 1f))
            canvas.drawRect(x.toFloat(), 800f, x + 1f, 900f, paint)
        }

        // Center cross and labels.
        paint.color = Color.BLACK
        paint.strokeWidth = 2f
        canvas.drawLine(width / 2f - 60, height * 0.62f, width / 2f + 60, height * 0.62f, paint)
        canvas.drawLine(width / 2f, height * 0.62f - 60, width / 2f, height * 0.62f + 60, paint)
        paint.textSize = 44f
        canvas.drawText("ManuGrafias · Prueba 2", 100f, height * 0.75f, paint)
        paint.textSize = 30f
        canvas.drawText("${width} x ${height} px · $DPI ppp", 100f, height * 0.75f + 50, paint)
        canvas.drawText(SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date()), 100f, height * 0.75f + 95, paint)
        return bitmap
    }

    /** Center crop to the canvas aspect ratio, without distortion (same rule as RF-11). */
    fun cropToCanvas(jpeg: ByteArray, width: Int = WIDTH, height: Int = HEIGHT): Bitmap {
        val source = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size)
        val portrait = if (source.width > source.height) rotate90(source) else source
        val targetRatio = width.toFloat() / height
        val sourceRatio = portrait.width.toFloat() / portrait.height
        val crop = if (sourceRatio > targetRatio) {
            val w = (portrait.height * targetRatio).toInt()
            Rect((portrait.width - w) / 2, 0, (portrait.width + w) / 2, portrait.height)
        } else {
            val h = (portrait.width / targetRatio).toInt()
            Rect(0, (portrait.height - h) / 2, portrait.width, (portrait.height + h) / 2)
        }
        val out = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        Canvas(out).drawBitmap(portrait, crop, Rect(0, 0, width, height), Paint(Paint.FILTER_BITMAP_FLAG))
        return out
    }

    fun toDocument(bitmap: Bitmap, format: DocumentFormat, name: String, pageSizeName: String?): PrintDocument {
        val bytes = when (format) {
            DocumentFormat.JPEG -> ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.JPEG, 95, it) }.toByteArray()
            DocumentFormat.PWG_RASTER -> {
                val pixels = IntArray(bitmap.width)
                PwgRasterEncoder.encode(bitmap.width, bitmap.height, DPI, pageSizeName.orEmpty()) { y, rgb ->
                    bitmap.getPixels(pixels, 0, bitmap.width, 0, y, bitmap.width, 1)
                    pixels.forEachIndexed { x, p ->
                        rgb[x * 3] = (p shr 16).toByte()
                        rgb[x * 3 + 1] = (p shr 8).toByte()
                        rgb[x * 3 + 2] = p.toByte()
                    }
                }
            }
        }
        return PrintDocument(format, bytes, name)
    }

    private fun rotate90(source: Bitmap): Bitmap {
        val matrix = android.graphics.Matrix().apply { postRotate(90f) }
        return Bitmap.createBitmap(source, 0, 0, source.width, source.height, matrix, true)
    }
}
