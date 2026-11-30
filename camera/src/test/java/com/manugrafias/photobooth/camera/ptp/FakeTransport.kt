package com.manugrafias.photobooth.camera.ptp

import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Scripted transport: records writes and returns queued USB reads. */
class FakeTransport(override val maxPacketSize: Int = 512) : PtpTransport {
    val writes = mutableListOf<ByteArray>()
    private val reads = ArrayDeque<ByteArray>()

    fun queueRead(bytes: ByteArray) = reads.addLast(bytes)

    override fun write(data: ByteArray, timeoutMs: Int) {
        writes += data
    }

    override fun read(buffer: ByteArray, length: Int, timeoutMs: Int): Int {
        val next = reads.removeFirstOrNull() ?: throw PtpIoException("timeout")
        require(next.size <= length)
        next.copyInto(buffer)
        return next.size
    }

    override fun close() = Unit

    companion object {
        fun response(code: Int, transactionId: Int, vararg params: Int): ByteArray {
            val length = 12 + params.size * 4
            return ByteBuffer.allocate(length).order(ByteOrder.LITTLE_ENDIAN).apply {
                putInt(length)
                putShort(PtpContainerType.RESPONSE.toShort())
                putShort(code.toShort())
                putInt(transactionId)
                params.forEach { putInt(it) }
            }.array()
        }

        fun data(code: Int, transactionId: Int, payload: ByteArray): ByteArray =
            PtpCodec.data(code, transactionId, payload)
    }
}
