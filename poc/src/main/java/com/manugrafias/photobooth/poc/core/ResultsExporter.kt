package com.manugrafias.photobooth.poc.core

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

data class ExportResult(val uri: Uri, val fileName: String, val files: Int, val bytes: Long)

/**
 * Zips the test results into Downloads/PhotoBooth so they can be opened with the Files app or
 * shared, without adb (the tablet's only USB-C port is taken by the camera).
 */
class ResultsExporter(private val context: Context, private val root: File, private val log: PocLog) {

    fun export(includePhotos: Boolean): ExportResult {
        val fileName = "photobooth-fase0-${timestampForFiles()}${if (includePhotos) "-con-fotos" else ""}.zip"
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, fileName)
            put(MediaStore.Downloads.MIME_TYPE, "application/zip")
            put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/PhotoBooth")
            put(MediaStore.Downloads.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            ?: error("No se pudo crear el archivo en Descargas")

        val files = root.walkTopDown()
            .filter { it.isFile }
            .filter { includePhotos || it.extension.lowercase() !in PHOTO_EXTENSIONS }
            .toList()
        try {
            resolver.openOutputStream(uri).use { out ->
                ZipOutputStream(requireNotNull(out)).use { zip ->
                    files.forEach { file ->
                        zip.putNextEntry(ZipEntry(file.relativeTo(root).path))
                        file.inputStream().use { it.copyTo(zip) }
                        zip.closeEntry()
                    }
                }
            }
        } catch (e: Exception) {
            resolver.delete(uri, null, null)
            throw e
        }
        resolver.update(uri, ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }, null, null)
        val bytes = files.sumOf { it.length() }
        log.log("EXPORT", "$fileName: ${files.size} files, ${bytes / 1024} KB before compression")
        return ExportResult(uri, fileName, files.size, bytes)
    }

    companion object {
        private val PHOTO_EXTENSIONS = setOf("jpg", "jpeg")
    }
}
