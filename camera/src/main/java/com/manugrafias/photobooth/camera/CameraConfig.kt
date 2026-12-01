package com.manugrafias.photobooth.camera

/** Where the camera stores the captured image before the tablet downloads it. */
enum class CaptureTarget { CAMERA_RAM, MEMORY_CARD }

/**
 * Tunables for the Canon EOS driver. Several values are exposed on purpose in phase 0 so the
 * field tests can find the combination that works best with the real T7i.
 */
data class CameraConfig(
    val captureTarget: CaptureTarget = CaptureTarget.CAMERA_RAM,
    /**
     * Second parameter of RemoteReleaseOn for the full press (0 = camera runs AF, 1 = no AF).
     * 0 matches libgphoto2's normal capture; with 1 a One Shot AF body may refuse to fire.
     */
    val fullPressAfParam: Int = 0,
    /** How long autofocus may take before it is reported as failed. */
    val autoFocusTimeoutMs: Long = 2_500,
    /** How long to wait for the camera to announce the captured image. */
    val captureTimeoutMs: Long = 10_000,
    /** Event polling interval while live view is running (keeps the camera event queue drained). */
    val eventPollIntervalMs: Long = 500,
    /** Interval of the keep-alive command that prevents the camera from powering off. */
    val keepAliveIntervalMs: Long = 60_000,
    /** Coordinate space of the live view AF frame (T7i sensor is 6000 x 4000). */
    val focusCoordinateWidth: Int = 6000,
    val focusCoordinateHeight: Int = 4000,
)
