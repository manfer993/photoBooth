package com.manugrafias.photobooth.poc.core

import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** In-memory log for the UI plus a text file per day, pulled with adb after each test. */
class PocLog(directory: File) {
    private val _lines = MutableStateFlow<List<String>>(emptyList())
    val lines: StateFlow<List<String>> = _lines.asStateFlow()

    private val time = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)
    val file: File = File(directory.apply { mkdirs() }, "log-${SimpleDateFormat("yyyyMMdd", Locale.US).format(Date())}.txt")

    fun log(tag: String, message: String) {
        val line = "${time.format(Date())} [$tag] $message"
        Log.i("PhotoBoothPoc", line)
        synchronized(this) { runCatching { file.appendText(line + "\n") } }
        _lines.update { (it + line).takeLast(MAX_LINES) }
    }

    companion object {
        private const val MAX_LINES = 500
    }
}

/** Small CSV writer; rows are flushed immediately so a crash never loses measurements. */
class CsvWriter(private val file: File, header: List<String>) {
    init {
        file.parentFile?.mkdirs()
        file.writeText(header.joinToString(",") + "\n")
    }

    @Synchronized
    fun row(vararg values: Any?) {
        file.appendText(values.joinToString(",") { escape(it?.toString().orEmpty()) } + "\n")
    }

    private fun escape(value: String) =
        if (value.any { it == ',' || it == '"' || it == '\n' }) "\"" + value.replace("\"", "\"\"") + "\"" else value
}

fun timestampForFiles(): String = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
