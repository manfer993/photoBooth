package com.manugrafias.photobooth.poc.tests

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import com.manugrafias.photobooth.camera.CameraState
import com.manugrafias.photobooth.poc.core.CsvWriter
import com.manugrafias.photobooth.poc.core.PocLog
import com.manugrafias.photobooth.poc.core.timestampForFiles
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File

data class BatterySample(
    val atMs: Long,
    val levelPercent: Int,
    val status: String,
    val plugged: String,
    /** Instant current in mA as reported by the fuel gauge; the sign convention varies by device. */
    val currentMa: Int?,
    val voltageMv: Int,
    val temperatureC: Double,
    val cameraConnected: Boolean,
)

data class BatteryProgress(
    val running: Boolean = false,
    val startedAt: Long = 0,
    val targetHours: Int = 3,
    val first: BatterySample? = null,
    val last: BatterySample? = null,
    val samples: Int = 0,
    val ratePercentPerHour: Double = 0.0,
    val verdict: String? = null,
    val outputFile: String = "",
)

/**
 * Test 3 of phase 0: logs battery level, charging status and current while the camera is on the
 * USB-C hub, to prove the tablet keeps charging in host mode during a 3 hour event.
 */
class BatteryMonitor(
    private val context: Context,
    private val outputRoot: File,
    private val cameraState: StateFlow<CameraState>,
    private val log: PocLog,
    private val scope: CoroutineScope,
) {
    private val batteryManager = context.getSystemService(BatteryManager::class.java)
    private val _progress = MutableStateFlow(BatteryProgress())
    val progress: StateFlow<BatteryProgress> = _progress.asStateFlow()
    private var job: Job? = null

    fun read(): BatterySample {
        val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = intent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        val current = batteryManager.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW)
        return BatterySample(
            atMs = System.currentTimeMillis(),
            levelPercent = if (level >= 0) level * 100 / scale else -1,
            status = statusName(intent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1),
            plugged = pluggedName(intent?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0),
            currentMa = current.takeIf { it != Int.MIN_VALUE }?.div(1000),
            voltageMv = intent?.getIntExtra(BatteryManager.EXTRA_VOLTAGE, 0) ?: 0,
            temperatureC = (intent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0) / 10.0,
            cameraConnected = cameraState.value is CameraState.Connected,
        )
    }

    fun start(intervalSeconds: Int, targetHours: Int) {
        if (job?.isActive == true) return
        val file = File(outputRoot, "prueba3-${timestampForFiles()}/battery.csv")
        val csv = CsvWriter(file, listOf("time_ms", "level_pct", "status", "plugged", "current_ma", "voltage_mv", "temp_c", "camera_connected"))
        val startedAt = System.currentTimeMillis()
        _progress.value = BatteryProgress(running = true, startedAt = startedAt, targetHours = targetHours, outputFile = file.absolutePath)
        log.log("P3", "start interval=${intervalSeconds}s target=${targetHours}h -> ${file.absolutePath}")
        job = scope.launch {
            try {
                while (isActive) {
                    val sample = read()
                    csv.row(sample.atMs, sample.levelPercent, sample.status, sample.plugged, sample.currentMa, sample.voltageMv, sample.temperatureC, sample.cameraConnected)
                    val p = _progress.value
                    val first = p.first ?: sample
                    val hours = (sample.atMs - first.atMs) / 3_600_000.0
                    val rate = if (hours > 0.05) (sample.levelPercent - first.levelPercent) / hours else 0.0
                    val verdict = if (hours >= targetHours) verdict(first, sample) else null
                    _progress.value = p.copy(first = first, last = sample, samples = p.samples + 1, ratePercentPerHour = rate, verdict = verdict)
                    if (verdict != null) {
                        log.log("P3", "finished: $verdict")
                        File(file.parentFile, "summary.txt").writeText(summary(first, sample, rate, verdict))
                        break
                    }
                    delay(intervalSeconds * 1000L)
                }
            } finally {
                _progress.value = _progress.value.copy(running = false)
            }
        }
    }

    fun stop() {
        job?.cancel()
    }

    private fun verdict(first: BatterySample, last: BatterySample): String {
        val drop = first.levelPercent - last.levelPercent
        return when {
            last.status == "lleno" || drop <= ALLOWED_DROP_PERCENT -> "PASA (variación ${-drop}%)"
            else -> "NO PASA: la batería bajó $drop%"
        }
    }

    private fun summary(first: BatterySample, last: BatterySample, rate: Double, verdict: String) = """
        Prueba 3 — carga con la cámara conectada al hub
        Inicio: ${first.levelPercent}% (${first.status}, ${first.plugged})
        Fin: ${last.levelPercent}% (${last.status}, ${last.plugged})
        Tasa: ${"%.1f".format(rate)} %/h
        Resultado: $verdict
    """.trimIndent() + "\n"

    private fun statusName(status: Int) = when (status) {
        BatteryManager.BATTERY_STATUS_CHARGING -> "cargando"
        BatteryManager.BATTERY_STATUS_DISCHARGING -> "descargando"
        BatteryManager.BATTERY_STATUS_FULL -> "lleno"
        BatteryManager.BATTERY_STATUS_NOT_CHARGING -> "sin_carga"
        else -> "desconocido"
    }

    private fun pluggedName(plugged: Int) = when {
        plugged == 0 -> "sin_cargador"
        plugged and BatteryManager.BATTERY_PLUGGED_AC != 0 -> "ac"
        plugged and BatteryManager.BATTERY_PLUGGED_USB != 0 -> "usb"
        plugged and BatteryManager.BATTERY_PLUGGED_DOCK != 0 -> "dock"
        plugged and BatteryManager.BATTERY_PLUGGED_WIRELESS != 0 -> "inalambrico"
        else -> "otro"
    }

    companion object {
        private const val ALLOWED_DROP_PERCENT = 1
    }
}
