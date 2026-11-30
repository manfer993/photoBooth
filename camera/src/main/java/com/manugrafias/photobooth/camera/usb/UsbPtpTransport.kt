package com.manugrafias.photobooth.camera.usb

import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbEndpoint
import android.hardware.usb.UsbInterface
import android.hardware.usb.UsbManager
import com.manugrafias.photobooth.camera.ptp.PtpIoException
import com.manugrafias.photobooth.camera.ptp.PtpTransport

/** PTP bulk transport over the Android USB Host API. */
class UsbPtpTransport private constructor(
    private val connection: UsbDeviceConnection,
    private val usbInterface: UsbInterface,
    private val bulkIn: UsbEndpoint,
    private val bulkOut: UsbEndpoint,
) : PtpTransport {

    override val maxPacketSize: Int = bulkIn.maxPacketSize

    override fun write(data: ByteArray, timeoutMs: Int) {
        if (data.isEmpty()) {
            if (connection.bulkTransfer(bulkOut, data, 0, timeoutMs) < 0) throw PtpIoException("USB write (ZLP) failed")
            return
        }
        var offset = 0
        while (offset < data.size) {
            val written = connection.bulkTransfer(bulkOut, data, offset, data.size - offset, timeoutMs)
            if (written < 0) throw PtpIoException("USB write failed at $offset/${data.size}")
            offset += written
        }
    }

    override fun read(buffer: ByteArray, length: Int, timeoutMs: Int): Int {
        val read = connection.bulkTransfer(bulkIn, buffer, 0, length, timeoutMs)
        if (read < 0) throw PtpIoException("USB read failed or timed out")
        return read
    }

    override fun close() {
        runCatching { connection.releaseInterface(usbInterface) }
        connection.close()
    }

    companion object {
        /** True when the device exposes a still image (PTP) interface with bulk endpoints. */
        fun isPtpDevice(device: UsbDevice): Boolean = findPtpInterface(device) != null

        fun open(usbManager: UsbManager, device: UsbDevice): UsbPtpTransport {
            val usbInterface = findPtpInterface(device) ?: throw PtpIoException("No PTP interface on device")
            var bulkIn: UsbEndpoint? = null
            var bulkOut: UsbEndpoint? = null
            for (i in 0 until usbInterface.endpointCount) {
                val endpoint = usbInterface.getEndpoint(i)
                if (endpoint.type != UsbConstants.USB_ENDPOINT_XFER_BULK) continue
                if (endpoint.direction == UsbConstants.USB_DIR_IN) bulkIn = endpoint else bulkOut = endpoint
            }
            if (bulkIn == null || bulkOut == null) throw PtpIoException("PTP interface without bulk endpoints")

            val connection = usbManager.openDevice(device) ?: throw PtpIoException("openDevice returned null")
            if (!connection.claimInterface(usbInterface, true)) {
                connection.close()
                throw PtpIoException("Could not claim the PTP interface")
            }
            return UsbPtpTransport(connection, usbInterface, bulkIn, bulkOut)
        }

        private fun findPtpInterface(device: UsbDevice): UsbInterface? =
            (0 until device.interfaceCount)
                .map(device::getInterface)
                .firstOrNull { it.interfaceClass == UsbConstants.USB_CLASS_STILL_IMAGE }
    }
}
