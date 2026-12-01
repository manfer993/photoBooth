package com.manugrafias.photobooth.camera.usb

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import com.manugrafias.photobooth.camera.CameraConfig
import com.manugrafias.photobooth.camera.CameraException
import com.manugrafias.photobooth.camera.CameraInfo
import com.manugrafias.photobooth.camera.CameraService
import com.manugrafias.photobooth.camera.CameraState
import com.manugrafias.photobooth.camera.CaptureTarget
import com.manugrafias.photobooth.camera.CaptureTimings
import com.manugrafias.photobooth.camera.CapturedPhoto
import com.manugrafias.photobooth.camera.FocusResult
import com.manugrafias.photobooth.camera.FocusStatus
import com.manugrafias.photobooth.camera.ptp.CANON_USB_VENDOR_ID
import com.manugrafias.photobooth.camera.ptp.CanonEosCamera
import com.manugrafias.photobooth.camera.ptp.EosEvent
import com.manugrafias.photobooth.camera.ptp.EosEventType
import com.manugrafias.photobooth.camera.ptp.EosProp
import com.manugrafias.photobooth.camera.ptp.PtpIoException
import com.manugrafias.photobooth.camera.ptp.PtpLogger
import com.manugrafias.photobooth.camera.ptp.PtpProtocolException
import com.manugrafias.photobooth.camera.ptp.PtpResponseCode
import com.manugrafias.photobooth.camera.ptp.PtpSession
import com.manugrafias.photobooth.camera.ptp.hex16
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.concurrent.Executors

/**
 * [CameraService] for Canon EOS bodies connected to the tablet's USB-C port.
 *
 * Every device operation runs on a single dedicated thread and under a mutex, so live view
 * polling, autofocus and capture never interleave PTP transactions.
 */
class UsbCanonCameraService(
    context: Context,
    private val config: () -> CameraConfig,
    private val logger: PtpLogger,
) : CameraService {

    private val appContext = context.applicationContext
    private val usbManager = appContext.getSystemService(UsbManager::class.java)
    private val dispatcher = Executors.newSingleThreadExecutor { Thread(it, "ptp-io") }.asCoroutineDispatcher()
    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private val mutex = Mutex()

    private val _state = MutableStateFlow<CameraState>(CameraState.Disconnected)
    override val state: StateFlow<CameraState> = _state.asStateFlow()

    /** Reconnect automatically when the camera is plugged again or the link drops. */
    var autoReconnect: Boolean = true

    private var device: UsbDevice? = null
    private var transport: UsbPtpTransport? = null
    private var camera: CanonEosCamera? = null
    private var cameraInfo: CameraInfo? = null
    private var liveViewActive = false
    private var lastEventPollAt = 0L
    private var keepAliveJob: Job? = null
    private var permissionRequest: CompletableDeferred<Boolean>? = null
    private var reconnectJob: Job? = null

    /** Images already downloaded and released; the camera may announce them again (SD + tablet). */
    private val completedHandles = mutableSetOf<Int>()

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val usbDevice = IntentCompat.getParcelableExtra(intent, UsbManager.EXTRA_DEVICE, UsbDevice::class.java)
            when (intent.action) {
                ACTION_USB_PERMISSION ->
                    permissionRequest?.complete(intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false))
                UsbManager.ACTION_USB_DEVICE_DETACHED ->
                    if (usbDevice != null && usbDevice.deviceName == device?.deviceName) {
                        scope.launch { mutex.withLock { dropConnection("Camera unplugged") } }
                    }
                UsbManager.ACTION_USB_DEVICE_ATTACHED ->
                    if (usbDevice != null && isCanonCamera(usbDevice) && autoReconnect) {
                        logger.log("USB: camera attached, reconnecting")
                        scope.launch { runCatching { connect() } }
                    }
            }
        }
    }

    init {
        val filter = IntentFilter().apply {
            addAction(ACTION_USB_PERMISSION)
            addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED)
            addAction(UsbManager.ACTION_USB_DEVICE_DETACHED)
        }
        ContextCompat.registerReceiver(appContext, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
    }

    override suspend fun connect() {
        mutex.withLock {
            if (camera != null) return
            val usbDevice = usbManager.deviceList.values.firstOrNull(::isCanonCamera)
            if (usbDevice == null) {
                _state.value = CameraState.Error("No Canon camera found on USB")
                throw CameraException("No Canon camera found on USB")
            }
            if (!usbManager.hasPermission(usbDevice) && !requestPermission(usbDevice)) {
                _state.value = CameraState.Error("USB permission denied")
                throw CameraException("USB permission denied")
            }
            _state.value = CameraState.Connecting
            withContext(dispatcher) { open(usbDevice) }
        }
        startKeepAlive()
    }

    private fun open(usbDevice: UsbDevice) {
        val usbTransport = try {
            UsbPtpTransport.open(usbManager, usbDevice, logger)
        } catch (e: PtpIoException) {
            _state.value = CameraState.Error(e.message ?: "USB error")
            throw CameraException("Could not open the camera", e)
        }
        var eos = CanonEosCamera(PtpSession(usbTransport, logger), logger)
        try {
            val info = try {
                eos.open()
            } catch (e: PtpIoException) {
                // A camera left in a bad state by a previous host (or a stalled pipe) refuses the
                // first command; reset the PTP pipes and try once more with a fresh session.
                logger.log("Camera: open failed (${e.message}), resetting USB pipes and retrying")
                usbTransport.resetPipes()
                Thread.sleep(RESET_SETTLE_MS)
                eos = CanonEosCamera(PtpSession(usbTransport, logger), logger)
                eos.open()
            }
            val appliedTarget = applyCaptureTarget(eos, config().captureTarget)
            releaseStaleObjects(eos)
            device = usbDevice
            transport = usbTransport
            camera = eos
            liveViewActive = false
            cameraInfo = CameraInfo(
                manufacturer = info.manufacturer,
                model = info.model,
                firmware = info.deviceVersion,
                serialNumber = info.serialNumber,
                batteryLevel = eos.properties[EosProp.BATTERY_POWER]?.toInt(),
                captureTarget = appliedTarget,
            )
            publishConnected()
        } catch (e: Exception) {
            usbTransport.close()
            _state.value = CameraState.Error(e.message ?: "Camera initialization failed")
            throw CameraException("Camera initialization failed", e)
        }
    }

    override suspend fun disconnect() {
        keepAliveJob?.cancel()
        mutex.withLock {
            withContext(dispatcher) {
                camera?.close()
                transport?.close()
                clearConnection()
                _state.value = CameraState.Disconnected
            }
        }
    }

    override suspend fun startLiveView() = withCamera { eos ->
        eos.startLiveView()
        liveViewActive = true
        publishConnected()
    }

    override suspend fun stopLiveView() = withCamera { eos ->
        eos.stopLiveView()
        liveViewActive = false
        publishConnected()
    }

    override suspend fun fetchLiveViewFrame(): ByteArray? = withCamera { eos ->
        val now = System.currentTimeMillis()
        if (now - lastEventPollAt >= config().eventPollIntervalMs) {
            lastEventPollAt = now
            eos.pollEvents()
            refreshBattery(eos)
        }
        eos.liveViewFrame()
    }

    override suspend fun autoFocus(): FocusResult = withCamera { eos ->
        val startedAt = System.currentTimeMillis()
        eos.pollEvents()
        val diagnostics = mutableListOf<String>()
        val code = eos.releaseOn(STAGE_HALF, 0)
        var focusInfoSeen = false
        var afResultSeen = false
        if (code == PtpResponseCode.OK) {
            val deadline = startedAt + config().autoFocusTimeoutMs
            while (!focusInfoSeen && !afResultSeen && System.currentTimeMillis() < deadline) {
                eos.pollEvents().forEach { event ->
                    diagnostics += describe(event)
                    if (event is EosEvent.PropertyChanged && event.property == EosProp.FOCUS_INFO_EX) focusInfoSeen = true
                    // Newer bodies report the end of AF with an AfResult event; its payload is logged
                    // so phase 0 can tell a locked focus from a failed one.
                    if (event is EosEvent.Other && event.type == EosEventType.AF_RESULT) afResultSeen = true
                }
                if (!focusInfoSeen && !afResultSeen) Thread.sleep(POLL_SLEEP_MS)
            }
        }
        eos.releaseOff(STAGE_HALF)
        val status = when {
            code != PtpResponseCode.OK -> FocusStatus.FAILED
            focusInfoSeen -> FocusStatus.FOCUSED
            else -> FocusStatus.UNKNOWN
        }
        FocusResult(status, System.currentTimeMillis() - startedAt, code, diagnostics).also {
            logger.log("AF: ${it.status} ${it.durationMs}ms code=${hex16(code)} events: ${diagnostics.joinToString().ifEmpty { "none" }}")
        }
    }

    override suspend fun setFocusPoint(x: Float, y: Float) = withCamera { eos ->
        val cfg = config()
        val px = (x.coerceIn(0f, 1f) * cfg.focusCoordinateWidth).toInt()
        val py = (y.coerceIn(0f, 1f) * cfg.focusCoordinateHeight).toInt()
        val code = eos.setZoomPosition(px, py)
        logger.log("AF point -> ($px, $py) code=${hex16(code)}")
    }

    override suspend fun setLiveViewZoom(level: Int) = withCamera { eos ->
        val code = eos.setZoom(level)
        logger.log("LV zoom -> $level code=${hex16(code)}")
    }

    override suspend fun setCaptureTarget(target: CaptureTarget): CaptureTarget = withCamera { eos ->
        val applied = applyCaptureTarget(eos, target)
        cameraInfo = cameraInfo?.copy(captureTarget = applied)
        publishConnected()
        applied
    }

    override suspend fun capture(): CapturedPhoto = withCamera { eos ->
        val cfg = config()
        eos.pollEvents()
        releaseStaleObjects(eos)
        val startedAt = System.currentTimeMillis()

        val pressCode = eos.releaseOn(STAGE_FULL, cfg.fullPressAfParam)
        eos.releaseOff(STAGE_FULL)
        if (pressCode != PtpResponseCode.OK) {
            val hint = if (pressCode == PtpResponseCode.CANON_RELEASE_FAILED) " (camera could not focus?)" else ""
            throw CameraException("Shutter failed: ${hex16(pressCode)}$hint")
        }

        var image: EosEvent.ObjectAdded? = null
        val seen = mutableListOf<String>()
        while (image == null) {
            if (System.currentTimeMillis() - startedAt > cfg.captureTimeoutMs) {
                logger.log("Capture: timeout, events while waiting: ${seen.joinToString().ifEmpty { "none" }}")
                throw CameraException(
                    "No image after ${cfg.captureTimeoutMs} ms (${seen.size} events; camera did not fire or could not focus?)",
                )
            }
            eos.pollEvents().forEach { if (seen.size < MAX_LOGGED_EVENTS) seen += describe(it) }
            image = nextJpeg(eos)
            if (image == null) Thread.sleep(POLL_SLEEP_MS)
        }
        val announcedAt = System.currentTimeMillis()
        val jpeg = eos.download(image.handle)
        if (image.needsTransferComplete) eos.transferComplete(image.handle)
        completedHandles += image.handle
        val downloadedAt = System.currentTimeMillis()

        // Release any extra object (e.g. a RAW file) so the camera buffer does not fill up.
        while (true) {
            release(eos, eos.takePendingObject() ?: break, "extra")
        }
        if (liveViewActive) {
            // Protocol errors here are not fatal; USB errors must reach withCamera so the link is reset.
            try {
                eos.startLiveView()
            } catch (e: PtpProtocolException) {
                logger.log("LV: restart after capture failed: ${e.message}")
            }
        }

        CapturedPhoto(
            jpeg = jpeg,
            fileName = image.fileName ?: "IMG_${startedAt}.JPG",
            timings = CaptureTimings(
                shutterToObjectMs = announcedAt - startedAt,
                downloadMs = downloadedAt - announcedAt,
                totalMs = downloadedAt - startedAt,
            ),
        ).also {
            logger.log("Capture: ${it.fileName} ${jpeg.size / 1024}KB timings=${it.timings}")
        }
    }

    /**
     * Images announced before this capture (e.g. left in camera RAM by an earlier session) are
     * released; otherwise the camera buffer fills up and the body stops responding (Err 70).
     */
    /** Applies the capture target; "card + tablet" falls back to "card only" if the body refuses it. */
    private fun applyCaptureTarget(eos: CanonEosCamera, target: CaptureTarget): CaptureTarget = when (target) {
        CaptureTarget.TABLET_ONLY -> target.also { eos.setCaptureDestination(EosProp.CAPTURE_DESTINATION_HOST, involvesHost = true) }
        CaptureTarget.CARD_ONLY -> target.also { eos.setCaptureDestination(EosProp.CAPTURE_DESTINATION_CARD, involvesHost = false) }
        CaptureTarget.CARD_AND_TABLET -> try {
            eos.setCaptureDestination(EosProp.CAPTURE_DESTINATION_CARD_AND_HOST, involvesHost = true)
            target
        } catch (e: PtpProtocolException) {
            logger.log("Camera: card + tablet not accepted (${e.message}), using card only")
            eos.setCaptureDestination(EosProp.CAPTURE_DESTINATION_CARD, involvesHost = false)
            CaptureTarget.CARD_ONLY
        }
    }.also { logger.log("Camera: capture target $it") }

    private fun releaseStaleObjects(eos: CanonEosCamera) {
        while (true) {
            release(eos, eos.takePendingObject() ?: break, "stale")
        }
    }

    /** Releases an image the booth will not download; never sends TransferComplete twice. */
    private fun release(eos: CanonEosCamera, obj: EosEvent.ObjectAdded, reason: String) {
        val duplicate = obj.handle in completedHandles
        logger.log(
            "Capture: release $reason object 0x%X type=%s name=%s duplicate=%s transferComplete=%s raw=%s".format(
                obj.handle, hex16(obj.type), obj.fileName, duplicate, obj.needsTransferComplete && !duplicate, obj.raw.toHex(64),
            ),
        )
        if (duplicate) return
        if (obj.needsTransferComplete) eos.transferComplete(obj.handle)
        completedHandles += obj.handle
    }

    private fun nextJpeg(eos: CanonEosCamera): EosEvent.ObjectAdded? {
        while (true) {
            val candidate = eos.takePendingObject() ?: return null
            logger.log("Capture: object 0x%X type=%s name=%s format=%s raw=%s".format(
                candidate.handle, hex16(candidate.type), candidate.fileName, candidate.format?.let(::hex16), candidate.raw.toHex(64),
            ))
            if (candidate.handle in completedHandles) {
                // A repeated announcement of an image already downloaded is not the new photo.
                logger.log("Capture: ignoring repeated announcement of 0x%X".format(candidate.handle))
                continue
            }
            if (candidate.isJpeg != false) return candidate
            logger.log("Capture: skipping non JPEG object ${candidate.fileName}")
            if (candidate.needsTransferComplete) eos.transferComplete(candidate.handle)
        }
    }

    private fun refreshBattery(eos: CanonEosCamera) {
        val battery = eos.properties[EosProp.BATTERY_POWER]?.toInt()
        val info = cameraInfo ?: return
        if (battery != info.batteryLevel) {
            cameraInfo = info.copy(batteryLevel = battery)
            publishConnected()
        }
    }

    private fun startKeepAlive() {
        keepAliveJob?.cancel()
        keepAliveJob = scope.launch {
            while (isActive) {
                delay(config().keepAliveIntervalMs)
                runCatching { withCamera { it.keepAlive() } }
            }
        }
    }

    private suspend fun <T> withCamera(block: (CanonEosCamera) -> T): T = mutex.withLock {
        withContext(dispatcher) {
            val eos = camera ?: throw CameraException("Camera not connected")
            try {
                block(eos)
            } catch (e: PtpIoException) {
                dropConnection("USB link lost: ${e.message}")
                throw CameraException("USB link lost", e)
            } catch (e: PtpProtocolException) {
                throw CameraException(e.message ?: "PTP error", e)
            }
        }
    }

    /** Must be called while holding [mutex]. */
    private fun dropConnection(reason: String) {
        if (camera == null) return
        logger.log("Camera: $reason")
        keepAliveJob?.cancel()
        runCatching { transport?.close() }
        val lostDevice = device
        clearConnection()
        _state.value = CameraState.Error(reason)
        if (autoReconnect && lostDevice != null) scheduleReconnect(lostDevice.deviceName)
    }

    /** RNF-06: keep trying while the camera stays attached (it may need a few seconds to recover). */
    private fun scheduleReconnect(deviceName: String) {
        reconnectJob?.cancel()
        reconnectJob = scope.launch {
            RECONNECT_DELAYS_MS.forEachIndexed { attempt, wait ->
                delay(wait)
                if (camera != null) return@launch
                if (usbManager.deviceList.values.none { it.deviceName == deviceName }) {
                    logger.log("Camera: device detached, waiting for it to be plugged again")
                    return@launch
                }
                logger.log("Camera: reconnect attempt ${attempt + 1}/${RECONNECT_DELAYS_MS.size}")
                if (runCatching { connect() }.isSuccess) {
                    logger.log("Camera: reconnected")
                    return@launch
                }
            }
            logger.log("Camera: could not reconnect; turn the camera off and on (check for Err 70)")
        }
    }

    private fun clearConnection() {
        completedHandles.clear()
        camera = null
        transport = null
        device = null
        cameraInfo = null
        liveViewActive = false
    }

    private fun publishConnected() {
        cameraInfo?.let { _state.value = CameraState.Connected(it, liveViewActive) }
    }

    private suspend fun requestPermission(usbDevice: UsbDevice): Boolean {
        _state.value = CameraState.WaitingForPermission
        val request = CompletableDeferred<Boolean>()
        permissionRequest = request
        val intent = Intent(ACTION_USB_PERMISSION).setPackage(appContext.packageName)
        val pendingIntent = PendingIntent.getBroadcast(appContext, 0, intent, PendingIntent.FLAG_MUTABLE)
        usbManager.requestPermission(usbDevice, pendingIntent)
        return request.await().also { permissionRequest = null }
    }

    private fun describe(event: EosEvent): String = when (event) {
        is EosEvent.PropertyChanged -> "prop ${hex16(event.property)}=${event.value} raw=${event.raw.toHex(32)}"
        is EosEvent.ObjectAdded -> "object 0x%X %s".format(event.handle, event.fileName)
        is EosEvent.Other -> "event ${hex16(event.type)} size=${event.size} raw=${event.raw.toHex(64)}"
    }

    companion object {
        private const val ACTION_USB_PERMISSION = "com.manugrafias.photobooth.USB_PERMISSION"
        private const val STAGE_HALF = 1
        private const val STAGE_FULL = 3
        private const val POLL_SLEEP_MS = 50L
        private val RECONNECT_DELAYS_MS = listOf(2_000L, 4_000L, 8_000L, 15_000L, 30_000L)
        private const val RESET_SETTLE_MS = 500L
        private const val MAX_LOGGED_EVENTS = 40

        fun isCanonCamera(device: UsbDevice): Boolean =
            device.vendorId == CANON_USB_VENDOR_ID && UsbPtpTransport.isPtpDevice(device)
    }
}

private fun ByteArray.toHex(max: Int): String =
    take(max).joinToString("") { "%02X".format(it) } + if (size > max) "…" else ""
