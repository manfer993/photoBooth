package com.manugrafias.photobooth.camera

import kotlinx.coroutines.flow.StateFlow

/**
 * Abstraction over the physical camera. The rest of the app only talks to this interface so the
 * camera model (or a simulated camera) can be swapped without touching the UI or the session logic.
 *
 * All methods are safe to call from any coroutine; implementations serialize access to the device.
 */
interface CameraService {
    val state: StateFlow<CameraState>

    /** Opens the device and prepares it for remote control. Throws [CameraException] on failure. */
    suspend fun connect()

    suspend fun disconnect()

    suspend fun startLiveView()

    suspend fun stopLiveView()

    /** Returns the latest live view JPEG frame, or null when the camera has no new frame yet. */
    suspend fun fetchLiveViewFrame(): ByteArray?

    /** Runs autofocus at the current focus point and reports whether the camera locked focus. */
    suspend fun autoFocus(): FocusResult

    /**
     * Moves the live view AF frame to a point. Coordinates are normalized (0..1) over the live
     * view image, origin at the top-left corner.
     */
    suspend fun setFocusPoint(x: Float, y: Float)

    /** Live view magnification used by the focus tool (1 = normal, 5 and 10 = zoomed in). */
    suspend fun setLiveViewZoom(level: Int)

    /** Triggers the shutter and downloads the full resolution JPEG. */
    suspend fun capture(): CapturedPhoto

    /** Changes where photos are kept, effective immediately. Returns the target actually applied. */
    suspend fun setCaptureTarget(target: CaptureTarget): CaptureTarget
}

sealed interface CameraState {
    data object Disconnected : CameraState
    data object WaitingForPermission : CameraState
    data object Connecting : CameraState
    data class Connected(val info: CameraInfo, val liveViewActive: Boolean) : CameraState
    data class Error(val message: String) : CameraState
}

data class CameraInfo(
    val manufacturer: String,
    val model: String,
    val firmware: String,
    val serialNumber: String,
    /** Battery level as reported by the camera (vendor specific scale), null when unknown. */
    val batteryLevel: Int? = null,
    /** Capture target actually applied (it can fall back to CARD_ONLY). */
    val captureTarget: CaptureTarget? = null,
)

enum class FocusStatus { FOCUSED, FAILED, UNKNOWN }

data class FocusResult(
    val status: FocusStatus,
    val durationMs: Long,
    val responseCode: Int,
    /** Raw diagnostic notes (events seen while focusing), used to tune focus detection in phase 0. */
    val diagnostics: List<String> = emptyList(),
)

class CapturedPhoto(
    val jpeg: ByteArray,
    val fileName: String,
    val timings: CaptureTimings,
)

data class CaptureTimings(
    /** Time from pressing the shutter until the camera announced the new image. */
    val shutterToObjectMs: Long,
    /** Time spent downloading the image over USB. */
    val downloadMs: Long,
    val totalMs: Long,
)

class CameraException(message: String, cause: Throwable? = null) : Exception(message, cause)
