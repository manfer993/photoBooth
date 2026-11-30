package com.manugrafias.photobooth.camera.ptp

import java.io.Closeable
import java.io.IOException

/** Raw bulk pipe to the camera. The USB implementation lives in the `usb` package. */
interface PtpTransport : Closeable {
    val maxPacketSize: Int

    /** Writes the whole buffer or throws [PtpIoException]. */
    fun write(data: ByteArray, timeoutMs: Int)

    /** Reads up to [length] bytes. Returns the count read (0 for a zero length packet) or throws. */
    fun read(buffer: ByteArray, length: Int, timeoutMs: Int): Int
}

class PtpIoException(message: String) : IOException(message)

class PtpProtocolException(message: String) : IOException(message)

fun interface PtpLogger {
    fun log(message: String)

    companion object {
        val None = PtpLogger { }
    }
}
