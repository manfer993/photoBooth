package com.manugrafias.photobooth.poc

import android.app.Application
import com.manugrafias.photobooth.camera.CameraConfig
import com.manugrafias.photobooth.camera.CapturedPhoto
import com.manugrafias.photobooth.camera.fake.FakeCameraService
import com.manugrafias.photobooth.camera.usb.UsbCanonCameraService
import com.manugrafias.photobooth.poc.core.CameraController
import com.manugrafias.photobooth.poc.core.LiveViewPipeline
import com.manugrafias.photobooth.poc.core.PocLog
import com.manugrafias.photobooth.poc.core.ResultsExporter
import com.manugrafias.photobooth.poc.core.SwitchableCameraService
import com.manugrafias.photobooth.poc.core.SwitchablePrinterService
import com.manugrafias.photobooth.poc.tests.BatteryMonitor
import com.manugrafias.photobooth.poc.tests.PrintTestController
import com.manugrafias.photobooth.poc.tests.SoakTestRunner
import com.manugrafias.photobooth.printer.PrinterTarget
import com.manugrafias.photobooth.printer.fake.FakePrinterService
import com.manugrafias.photobooth.printer.ipp.IppPrinterService
import com.manugrafias.photobooth.printer.ipp.PrinterDiscovery
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import java.io.File

/** Manual dependency graph of the phase 0 test app (no DI framework needed at this size). */
class PocGraph(app: Application) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** App specific external storage: readable with `adb pull /sdcard/Android/data/<pkg>/files`. */
    val outputRoot: File = app.getExternalFilesDir(null) ?: app.filesDir
    val log = PocLog(File(outputRoot, "logs"))
    val exporter = ResultsExporter(app, outputRoot, log)

    val useSimulatedHardware = MutableStateFlow(false)
    val cameraConfig = MutableStateFlow(CameraConfig())
    val printerTarget = MutableStateFlow<PrinterTarget?>(null)
    val lastCapture = MutableStateFlow<CapturedPhoto?>(null)

    private val usbCamera = UsbCanonCameraService(app, { cameraConfig.value }) { log.log("PTP", it) }
    val camera = SwitchableCameraService(usbCamera, FakeCameraService(), useSimulatedHardware, scope)

    private val ippPrinter = IppPrinterService(app, { printerTarget.value }) { log.log("IPP", it) }
    private val fakePrinter = FakePrinterService()
    val printer = SwitchablePrinterService(ippPrinter, fakePrinter, useSimulatedHardware)

    val liveView = LiveViewPipeline(camera, scope, log)
    val cameraController = CameraController(camera, cameraConfig, lastCapture, outputRoot, log, scope)
    val soakTest = SoakTestRunner(camera, liveView, outputRoot, log, scope)
    val battery = BatteryMonitor(app, outputRoot, camera.state, log, scope)
    val printTest = PrintTestController(
        printer = printer,
        attributesSource = {
            if (useSimulatedHardware.value) fakePrinter.queryStatus().attributes else ippPrinter.printerAttributes()
        },
        discovery = PrinterDiscovery(app),
        target = printerTarget,
        lastCapture = { lastCapture.value?.jpeg },
        outputRoot = outputRoot,
        log = log,
        scope = scope,
    )
}
