package com.manugrafias.photobooth.camera.usb

import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbEndpoint
import android.hardware.usb.UsbInterface
import android.hardware.usb.UsbManager
import com.manugrafias.photobooth.camera.ptp.PtpIoException
import com.manugrafias.photobooth.camera.ptp.PtpLogger
import com.manugrafias.photobooth.camera.ptp.PtpTransport

/** PTP bulk transport over the Android USB Host API. */
class UsbPtpTransport private constructor(
    private val connection: UsbDeviceConnection,
    private val usbInterface: UsbInterface,
    private val bulkIn: UsbEndpoint,
    private val bulkOut: UsbEndpoint,
    private val logger: PtpLogger,
) : PtpTransport {

    override val maxPacketSize: Int = bulkIn.maxPacketSize

    override fun write(data: ByteArray, timeoutMs: Int) {
        val startedAt = System.currentTimeMillis()
        if (data.isEmpty()) {
            if (connection.bulkTransfer(bulkOut, data, 0, timeoutMs) < 0) {
                throw PtpIoException("USB write (ZLP) failed after ${elapsed(startedAt)} ms")
            }
            return
        }
        var offset = 0
        while (offset < data.size) {
            val written = connection.bulkTransfer(bulkOut, data, offset, data.size - offset, timeoutMs)
            if (written < 0) {
                // An immediate failure points to a stalled endpoint or a camera that refuses USB
                // (e.g. Wi-Fi enabled); a failure after the timeout means the camera is not answering.
                throw PtpIoException("USB write failed at $offset/${data.size} after ${elapsed(startedAt)} ms")
            }
            offset += written
        }
    }

    override fun read(buffer: ByteArray, length: Int, timeoutMs: Int): Int {
        val startedAt = System.currentTimeMillis()
        val read = connection.bulkTransfer(bulkIn, buffer, 0, length, timeoutMs)
        if (read < 0) throw PtpIoException("USB read failed after ${elapsed(startedAt)} ms")
        return read
    }

    /**
     * Brings the PTP pipes back to a clean state: PTP class "Device Reset" request plus a
     * CLEAR_FEATURE(ENDPOINT_HALT) on both bulk endpoints, like libgphoto2/libusb do on open.
     */
    fun resetPipes() {
        val reset = connection.controlTransfer(
            REQUEST_TYPE_CLASS_INTERFACE_OUT, PTP_REQUEST_DEVICE_RESET, 0, usbInterface.id, null, 0, CONTROL_TIMEOUT_MS,
        )
        val clearOut = clearHalt(bulkOut)
        val clearIn = clearHalt(bulkIn)
        logger.log("USB: reset=$reset clearHalt(out)=$clearOut clearHalt(in)=$clearIn status=${deviceStatus()}")
    }

    /** PTP class "Get Device Status": 0x2001 means the camera is ready. */
    fun deviceStatus(): String {
        val buffer = ByteArray(STATUS_LENGTH)
        val read = connection.controlTransfer(
            REQUEST_TYPE_CLASS_INTERFACE_IN, PTP_REQUEST_GET_DEVICE_STATUS, 0, usbInterface.id, buffer, buffer.size, CONTROL_TIMEOUT_MS,
        )
        if (read < 4) return "unavailable($read)"
        val code = (buffer[2].toInt() and 0xFF) or ((buffer[3].toInt() and 0xFF) shl 8)
        return "0x%04X".format(code)
    }

    private fun clearHalt(endpoint: UsbEndpoint): Int = connection.controlTransfer(
        REQUEST_TYPE_STANDARD_ENDPOINT_OUT, REQUEST_CLEAR_FEATURE, FEATURE_ENDPOINT_HALT, endpoint.address, null, 0, CONTROL_TIMEOUT_MS,
    )

    override fun close() {
        runCatching { connection.releaseInterface(usbInterface) }
        connection.close()
    }

    private fun elapsed(startedAt: Long) = System.currentTimeMillis() - startedAt

    companion object {
        private const val REQUEST_TYPE_CLASS_INTERFACE_OUT = 0x21
        private const val REQUEST_TYPE_CLASS_INTERFACE_IN = 0xA1
        private const val REQUEST_TYPE_STANDARD_ENDPOINT_OUT = 0x02
        private const val REQUEST_CLEAR_FEATURE = 0x01
        private const val FEATURE_ENDPOINT_HALT = 0x00
        private const val PTP_REQUEST_DEVICE_RESET = 0x66
        private const val PTP_REQUEST_GET_DEVICE_STATUS = 0x67
        private const val STATUS_LENGTH = 32
        private const val CONTROL_TIMEOUT_MS = 2_000

        /** True when the device exposes a still image (PTP) interface with bulk endpoints. */
        fun isPtpDevice(device: UsbDevice): Boolean = findPtpInterface(device) != null

        fun open(usbManager: UsbManager, device: UsbDevice, logger: PtpLogger = PtpLogger.None): UsbPtpTransport {
            logger.log(describe(device))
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
                throw PtpIoException("Could not claim the PTP interface (another app may be using the camera)")
            }
            return UsbPtpTransport(connection, usbInterface, bulkIn, bulkOut, logger).also {
                logger.log("USB: claimed interface ${usbInterface.id}, in=0x%02X out=0x%02X maxPacket=%d, status=%s".format(
                    bulkIn.address, bulkOut.address, bulkIn.maxPacketSize, it.deviceStatus(),
                ))
            }
        }

        private fun describe(device: UsbDevice): String {
            val interfaces = (0 until device.interfaceCount).joinToString { index ->
                val i = device.getInterface(index)
                val endpoints = (0 until i.endpointCount).joinToString(" ") { e ->
                    val ep = i.getEndpoint(e)
                    "0x%02X/t%d/%d".format(ep.address, ep.type, ep.maxPacketSize)
                }
                "if${i.id} class=${i.interfaceClass} [$endpoints]"
            }
            return "USB: ${device.manufacterName()} ${device.productName} vid=0x%04X pid=0x%04X %s".format(
                device.vendorId, device.productId, interfaces,
            )
        }

        private fun UsbDevice.manufacterName(): String = runCatching { manufacturerName }.getOrNull() ?: "?"

        private fun findPtpInterface(device: UsbDevice): UsbInterface? =
            (0 until device.interfaceCount)
                .map(device::getInterface)
                .firstOrNull { it.interfaceClass == UsbConstants.USB_CLASS_STILL_IMAGE }
    }
}
