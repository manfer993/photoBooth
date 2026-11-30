package com.manugrafias.photobooth.camera.ptp

import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Encoding and decoding of PTP USB containers (little endian, 12 byte header). */
object PtpCodec {
    const val HEADER_SIZE = 12

    data class Header(val length: Int, val type: Int, val code: Int, val transactionId: Int)

    fun command(code: Int, transactionId: Int, params: IntArray): ByteArray {
        require(params.size <= 5) { "PTP commands take at most 5 parameters" }
        val length = HEADER_SIZE + params.size * 4
        val buffer = header(length, PtpContainerType.COMMAND, code, transactionId)
        params.forEach { buffer.putInt(it) }
        return buffer.array()
    }

    fun data(code: Int, transactionId: Int, payload: ByteArray): ByteArray {
        val buffer = header(HEADER_SIZE + payload.size, PtpContainerType.DATA, code, transactionId)
        buffer.put(payload)
        return buffer.array()
    }

    fun parseHeader(bytes: ByteArray, offset: Int = 0): Header {
        require(bytes.size - offset >= HEADER_SIZE) { "Incomplete PTP header" }
        val b = ByteBuffer.wrap(bytes, offset, HEADER_SIZE).order(ByteOrder.LITTLE_ENDIAN)
        return Header(
            length = b.int,
            type = b.short.toInt() and 0xFFFF,
            code = b.short.toInt() and 0xFFFF,
            transactionId = b.int,
        )
    }

    fun parseParams(payload: ByteArray): IntArray {
        val b = ByteBuffer.wrap(payload).order(ByteOrder.LITTLE_ENDIAN)
        return IntArray(payload.size / 4) { b.int }
    }

    private fun header(length: Int, type: Int, code: Int, transactionId: Int): ByteBuffer =
        ByteBuffer.allocate(length).order(ByteOrder.LITTLE_ENDIAN).apply {
            putInt(length)
            putShort(type.toShort())
            putShort(code.toShort())
            putInt(transactionId)
        }
}

/** Sequential little endian reader for PTP datasets. */
class PtpReader(private val bytes: ByteArray, start: Int = 0) {
    var position: Int = start
        private set

    val remaining: Int get() = bytes.size - position

    fun u8(): Int = bytes[position++].toInt() and 0xFF

    fun u16(): Int = u8() or (u8() shl 8)

    fun u32(): Long = (u16().toLong()) or (u16().toLong() shl 16)

    fun i32(): Int = u32().toInt()

    fun skip(count: Int) {
        position += count
    }

    /** PTP string: one byte with the number of UTF-16 chars (including the terminator). */
    fun string(): String {
        val count = u8()
        if (count == 0) return ""
        val chars = CharArray(count) { u16().toChar() }
        return String(chars).trimEnd('\u0000')
    }

    fun u16Array(): List<Int> {
        val count = u32().toInt()
        return List(count) { u16() }
    }
}
