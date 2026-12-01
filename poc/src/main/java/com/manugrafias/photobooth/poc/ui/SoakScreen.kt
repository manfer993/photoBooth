package com.manugrafias.photobooth.poc.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.manugrafias.photobooth.camera.CameraState
import com.manugrafias.photobooth.poc.PocGraph
import com.manugrafias.photobooth.poc.R
import com.manugrafias.photobooth.poc.tests.SoakConfig

@Composable
fun SoakScreen(graph: PocGraph) {
    val progress by graph.soakTest.progress.collectAsStateWithLifecycle()
    val cameraState by graph.camera.state.collectAsStateWithLifecycle()
    var minutes by rememberSaveable { mutableStateOf("2") }
    var interval by rememberSaveable { mutableStateOf("30") }
    var autoFocus by rememberSaveable { mutableStateOf(true) }

    Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        LiveView(graph, modifier = Modifier.weight(1f).fillMaxSize())
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Section(stringResource(R.string.test1_title)) {
                Text(stringResource(R.string.test1_description), style = MaterialTheme.typography.bodyMedium)
                Text(cameraStateText(cameraState), style = MaterialTheme.typography.bodySmall)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        minutes, { minutes = it.filter(Char::isDigit) }, label = { Text(stringResource(R.string.duration_minutes)) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.width(160.dp),
                        enabled = !progress.running,
                    )
                    OutlinedTextField(
                        interval, { interval = it.filter(Char::isDigit) }, label = { Text(stringResource(R.string.interval_seconds)) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.width(220.dp),
                        enabled = !progress.running,
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Switch(checked = autoFocus, onCheckedChange = { autoFocus = it }, enabled = !progress.running)
                    Text(stringResource(R.string.af_before_capture), Modifier.padding(start = 8.dp))
                }
                if (progress.running) {
                    OutlinedButton(onClick = graph.soakTest::stop) { Text(stringResource(R.string.stop_test)) }
                } else {
                    Button(
                        onClick = {
                            graph.soakTest.start(
                                SoakConfig(
                                    durationMinutes = minutes.toIntOrNull()?.coerceAtLeast(1) ?: 2,
                                    captureIntervalSeconds = interval.toIntOrNull()?.coerceAtLeast(10) ?: 30,
                                    autoFocusBeforeCapture = autoFocus,
                                ),
                            )
                        },
                        enabled = cameraState is CameraState.Connected,
                    ) { Text(stringResource(R.string.start_test)) }
                    if (cameraState !is CameraState.Connected) Text(stringResource(R.string.camera_required), color = MaterialTheme.colorScheme.error)
                }
            }
            if (progress.totalSeconds > 0) {
                Section(stringResource(R.string.verdict, progress.verdict ?: "…")) {
                    LinearProgressIndicator(
                        progress = { (progress.elapsedSeconds.toFloat() / progress.totalSeconds).coerceIn(0f, 1f) },
                        modifier = Modifier.padding(vertical = 4.dp),
                    )
                    Text(stringResource(R.string.elapsed, formatDuration(progress.elapsedSeconds), formatDuration(progress.totalSeconds)))
                    Text(stringResource(R.string.test1_fps, progress.liveViewFps, progress.worstWindowFps, progress.p95FetchMs.toInt(), progress.frames.toInt()))
                    Text(stringResource(R.string.test1_captures, progress.capturesOk, progress.capturesFailed, progress.focusFailures, progress.disconnections))
                    if (progress.lastCapture.isNotEmpty()) Text(stringResource(R.string.last_capture, progress.lastCapture))
                    if (progress.errors.isNotEmpty()) {
                        Text(stringResource(R.string.test1_errors), style = MaterialTheme.typography.titleSmall)
                        progress.errors.forEach { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                    }
                    Text(stringResource(R.string.output_dir, progress.outputDir), style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}
