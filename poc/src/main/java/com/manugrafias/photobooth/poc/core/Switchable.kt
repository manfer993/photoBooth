package com.manugrafias.photobooth.poc.core

import com.manugrafias.photobooth.camera.CameraService
import com.manugrafias.photobooth.camera.CameraState
import com.manugrafias.photobooth.printer.PrintDocument
import com.manugrafias.photobooth.printer.PrintOptions
import com.manugrafias.photobooth.printer.PrinterService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn

/** Routes calls to the real camera or the simulated one, so the PoC also runs without hardware. */
@OptIn(ExperimentalCoroutinesApi::class)
class SwitchableCameraService(
    private val real: CameraService,
    private val simulated: CameraService,
    private val useSimulated: StateFlow<Boolean>,
    scope: CoroutineScope,
) : CameraService {
    private val current: CameraService get() = if (useSimulated.value) simulated else real

    override val state: StateFlow<CameraState> = useSimulated
        .flatMapLatest { if (it) simulated.state else real.state }
        .stateIn(scope, SharingStarted.Eagerly, CameraState.Disconnected)

    override suspend fun connect() = current.connect()
    override suspend fun disconnect() = current.disconnect()
    override suspend fun startLiveView() = current.startLiveView()
    override suspend fun stopLiveView() = current.stopLiveView()
    override suspend fun fetchLiveViewFrame() = current.fetchLiveViewFrame()
    override suspend fun autoFocus() = current.autoFocus()
    override suspend fun setFocusPoint(x: Float, y: Float) = current.setFocusPoint(x, y)
    override suspend fun setLiveViewZoom(level: Int) = current.setLiveViewZoom(level)
    override suspend fun capture() = current.capture()
    override suspend fun setCaptureTarget(target: com.manugrafias.photobooth.camera.CaptureTarget) = current.setCaptureTarget(target)
}

class SwitchablePrinterService(
    private val real: PrinterService,
    private val simulated: PrinterService,
    private val useSimulated: StateFlow<Boolean>,
) : PrinterService {
    private val current: PrinterService get() = if (useSimulated.value) simulated else real

    override suspend fun queryStatus() = current.queryStatus()
    override suspend fun print(document: PrintDocument, options: PrintOptions) = current.print(document, options)
    override suspend fun jobStatus(jobId: Int) = current.jobStatus(jobId)
}
