package com.manugrafias.photobooth.camera.ptp

import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Canon EOS remote control protocol on top of a [PtpSession]. Blocking and not thread safe:
 * callers must serialize access (see `UsbCanonCameraService`).
 */
class CanonEosCamera(
    private val ptp: PtpSession,
    private val logger: PtpLogger = PtpLogger.None,
) {
    /** Last known u32 value of every property reported through events. */
    val properties = mutableMapOf<Int, Long>()

    /** Objects announced by the camera that have not been downloaded yet. */
    private val pendingObjects = ArrayDeque<EosEvent.ObjectAdded>()

    lateinit var deviceInfo: PtpDeviceInfo
        private set

    fun open(): PtpDeviceInfo {
        val open = ptp.transaction(PtpOp.OPEN_SESSION, intArrayOf(SESSION_ID))
        if (!open.isOk && open.code != PtpResponseCode.SESSION_ALREADY_OPEN) {
            throw PtpProtocolException("OpenSession failed: ${hex16(open.code)}")
        }
        deviceInfo = PtpDeviceInfo.parse(expectOk(ptp.transaction(PtpOp.GET_DEVICE_INFO), "GetDeviceInfo").data!!)
        logger.log("Camera: ${deviceInfo.manufacturer} ${deviceInfo.model} fw=${deviceInfo.deviceVersion}")
        REQUIRED_OPS.filterNot { it in deviceInfo.operationsSupported }.forEach {
            logger.log("Camera: operation ${PtpOp.name(it)} not listed in DeviceInfo")
        }
        expectOk(ptp.transaction(PtpOp.EOS_SET_REMOTE_MODE, intArrayOf(1)), "SetRemoteMode")
        expectOk(ptp.transaction(PtpOp.EOS_SET_EVENT_MODE, intArrayOf(1)), "SetEventMode")
        // The first GetEvent returns the full property dump.
        pollEvents()
        return deviceInfo
    }

    fun close() {
        runCatching { setProperty(EosProp.EVF_OUTPUT_DEVICE, EosProp.EVF_OUTPUT_TFT) }
        runCatching { ptp.transaction(PtpOp.EOS_SET_EVENT_MODE, intArrayOf(0)) }
        runCatching { ptp.transaction(PtpOp.EOS_SET_REMOTE_MODE, intArrayOf(0)) }
        runCatching { ptp.transaction(PtpOp.CLOSE_SESSION) }
    }

    /** Sets EOS CaptureDestination; [involvesHost] also announces free space on the tablet. */
    fun setCaptureDestination(value: Int, involvesHost: Boolean) {
        setProperty(EosProp.CAPTURE_DESTINATION, value)
        if (involvesHost) {
            // Tell the camera the host has free space, otherwise it refuses to shoot to RAM.
            expectOk(
                ptp.transaction(PtpOp.EOS_PC_HDD_CAPACITY, intArrayOf(0x0FFFFFFF, 0x00001000, 0x00000001)),
                "PCHDDCapacity",
            )
        }
    }

    fun setProperty(property: Int, value: Int) {
        val payload = ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN)
            .putInt(12).putInt(property).putInt(value).array()
        expectOk(
            ptp.transaction(PtpOp.EOS_SET_DEVICE_PROP_VALUE_EX, dataOut = payload),
            "SetDevicePropValueEx(${hex16(property)}=$value)",
        )
        properties[property] = value.toLong()
    }

    fun pollEvents(): List<EosEvent> {
        val response = ptp.transaction(PtpOp.EOS_GET_EVENT)
        if (!response.isOk) return emptyList()
        val events = EosEventParser.parse(response.data ?: return emptyList())
        events.forEach { event ->
            when (event) {
                is EosEvent.PropertyChanged -> properties[event.property] = event.value
                is EosEvent.ObjectAdded -> pendingObjects.addLast(event)
                is EosEvent.Other -> Unit
            }
        }
        return events
    }

    fun startLiveView() {
        // Like libgphoto2, only touch EVF mode when the body reported that property.
        if (EosProp.EVF_MODE in properties) {
            logger.log("LV: EVFMode=${properties[EosProp.EVF_MODE]} -> 1")
            if (properties[EosProp.EVF_MODE] != 1L) setProperty(EosProp.EVF_MODE, 1)
        } else {
            logger.log("LV: EVFMode not reported by camera, skipping")
        }
        logger.log("LV: EVFOutputDevice=${properties[EosProp.EVF_OUTPUT_DEVICE]} -> PC")
        setProperty(EosProp.EVF_OUTPUT_DEVICE, EosProp.EVF_OUTPUT_PC)
        // Give the camera time to raise the mirror before the first frame request.
        Thread.sleep(LIVE_VIEW_SETTLE_MS)
        pollEvents()
    }

    fun stopLiveView() {
        setProperty(EosProp.EVF_OUTPUT_DEVICE, EosProp.EVF_OUTPUT_TFT)
    }

    /** Returns the current live view JPEG, or null when the camera has no frame ready. */
    fun liveViewFrame(): ByteArray? {
        // libgphoto2 sends a single parameter; extra ones are not accepted by every body.
        val response = ptp.transaction(PtpOp.EOS_GET_VIEWFINDER_DATA, intArrayOf(0x00200000))
        return when {
            response.isOk -> response.data?.let(EosLiveViewParser::extractJpeg)
            response.code == PtpResponseCode.CANON_NOT_READY ||
                response.code == PtpResponseCode.DEVICE_BUSY -> null
            else -> throw PtpProtocolException("GetViewFinderData failed: ${hex16(response.code)}")
        }
    }

    /** Shutter button: 1 = half press, 2 = full press. */
    fun releaseOn(stage: Int, afParam: Int): Int =
        ptp.transaction(PtpOp.EOS_REMOTE_RELEASE_ON, intArrayOf(stage, afParam)).code

    fun releaseOff(stage: Int): Int =
        ptp.transaction(PtpOp.EOS_REMOTE_RELEASE_OFF, intArrayOf(stage)).code

    fun doAutoFocus(): Int = ptp.transaction(PtpOp.EOS_DO_AF).code

    fun cancelAutoFocus(): Int = ptp.transaction(PtpOp.EOS_AF_CANCEL).code

    fun setZoom(level: Int): Int = ptp.transaction(PtpOp.EOS_ZOOM, intArrayOf(level)).code

    fun setZoomPosition(x: Int, y: Int): Int =
        ptp.transaction(PtpOp.EOS_ZOOM_POSITION, intArrayOf(x, y)).code

    fun keepAlive(): Int = ptp.transaction(PtpOp.EOS_KEEP_DEVICE_ON).code

    fun takePendingObject(): EosEvent.ObjectAdded? = pendingObjects.removeFirstOrNull()

    fun clearPendingObjects() = pendingObjects.clear()

    fun download(handle: Int): ByteArray {
        val response = ptp.transaction(PtpOp.GET_OBJECT, intArrayOf(handle), timeoutMs = DOWNLOAD_TIMEOUT_MS)
        expectOk(response, "GetObject(${"0x%X".format(handle)})")
        return response.data ?: throw PtpProtocolException("GetObject returned no data")
    }

    fun transferComplete(handle: Int) {
        ptp.transaction(PtpOp.EOS_TRANSFER_COMPLETE, intArrayOf(handle))
    }

    private fun expectOk(response: PtpResponse, what: String): PtpResponse {
        if (!response.isOk) throw PtpProtocolException("$what failed: ${hex16(response.code)}")
        return response
    }

    companion object {
        private const val SESSION_ID = 1
        private const val DOWNLOAD_TIMEOUT_MS = 15_000
        private const val LIVE_VIEW_SETTLE_MS = 500L

        private val REQUIRED_OPS = listOf(
            PtpOp.EOS_SET_REMOTE_MODE,
            PtpOp.EOS_SET_EVENT_MODE,
            PtpOp.EOS_GET_EVENT,
            PtpOp.EOS_SET_DEVICE_PROP_VALUE_EX,
            PtpOp.EOS_GET_VIEWFINDER_DATA,
            PtpOp.EOS_REMOTE_RELEASE_ON,
            PtpOp.EOS_REMOTE_RELEASE_OFF,
        )
    }
}
