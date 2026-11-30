package com.manugrafias.photobooth.poc.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.manugrafias.photobooth.poc.PocGraph
import com.manugrafias.photobooth.poc.R
import com.manugrafias.photobooth.poc.tests.BatterySample
import kotlinx.coroutines.delay

@Composable
fun BatteryScreen(graph: PocGraph) {
    val progress by graph.battery.progress.collectAsStateWithLifecycle()
    val cameraState by graph.camera.state.collectAsStateWithLifecycle()
    var hours by rememberSaveable { mutableStateOf("3") }
    var interval by rememberSaveable { mutableStateOf("60") }
    var now by androidx.compose.runtime.remember { mutableStateOf<BatterySample?>(null) }

    LaunchedEffect(Unit) {
        while (true) {
            now = graph.battery.read()
            delay(5_000)
        }
    }

    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Section(stringResource(R.string.test3_title)) {
            Text(stringResource(R.string.test3_description), style = MaterialTheme.typography.bodyMedium)
            Text(cameraStateText(cameraState), style = MaterialTheme.typography.bodySmall)
            now?.let { Text(sampleText(it)) }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    hours, { hours = it.filter(Char::isDigit) }, label = { Text(stringResource(R.string.target_hours)) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.width(180.dp), enabled = !progress.running,
                )
                OutlinedTextField(
                    interval, { interval = it.filter(Char::isDigit) }, label = { Text(stringResource(R.string.sample_interval)) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.width(180.dp), enabled = !progress.running,
                )
            }
            if (progress.running) {
                OutlinedButton(onClick = graph.battery::stop) { Text(stringResource(R.string.stop_test)) }
            } else {
                Button(onClick = {
                    graph.battery.start(interval.toIntOrNull()?.coerceAtLeast(5) ?: 60, hours.toIntOrNull()?.coerceAtLeast(1) ?: 3)
                }) { Text(stringResource(R.string.start_test)) }
            }
        }
        val first = progress.first
        val last = progress.last
        if (first != null && last != null) {
            Section(stringResource(R.string.verdict, progress.verdict ?: "…")) {
                Text(stringResource(R.string.elapsed, formatDuration((last.atMs - first.atMs) / 1000), formatDuration(progress.targetHours * 3600L)))
                Text(stringResource(R.string.battery_progress, first.levelPercent, last.levelPercent, progress.ratePercentPerHour, progress.samples))
                Text(sampleText(last))
                Text(stringResource(R.string.output_dir, progress.outputFile), style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@Composable
private fun sampleText(sample: BatterySample) = stringResource(
    R.string.battery_now, sample.levelPercent, sample.status, sample.plugged,
    sample.currentMa?.toString() ?: "?", sample.temperatureC,
)
