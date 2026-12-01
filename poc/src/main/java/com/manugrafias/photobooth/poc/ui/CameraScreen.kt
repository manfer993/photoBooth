@file:OptIn(ExperimentalMaterial3Api::class)

package com.manugrafias.photobooth.poc.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.manugrafias.photobooth.camera.CameraState
import com.manugrafias.photobooth.camera.CaptureTarget
import com.manugrafias.photobooth.camera.ptp.hex16
import com.manugrafias.photobooth.poc.PocGraph
import com.manugrafias.photobooth.poc.R

@Composable
fun CameraScreen(graph: PocGraph) {
    val cameraState by graph.camera.state.collectAsStateWithLifecycle()
    val stats by graph.liveView.stats.collectAsStateWithLifecycle()
    val ui by graph.cameraController.state.collectAsStateWithLifecycle()
    val config by graph.cameraConfig.collectAsStateWithLifecycle()
    val controller = graph.cameraController
    val connected = cameraState is CameraState.Connected

    Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Column(Modifier.weight(2f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            LiveView(graph, focusPoint = ui.focusPoint, onTap = { x, y -> controller.focusAt(x, y) }, modifier = Modifier.weight(1f))
            Text(
                stringResource(
                    R.string.live_view_stats, stats.fps, stats.lastFetchMs.toInt(), stats.lastDecodeMs.toInt(),
                    stats.frameWidth, stats.frameHeight, stats.frames.toInt(), stats.errors,
                ),
                style = MaterialTheme.typography.bodySmall,
            )
            Text(stringResource(R.string.tap_to_focus), style = MaterialTheme.typography.bodySmall)
        }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Section(stringResource(R.string.tab_camera)) {
                Text(cameraStateText(cameraState))
                val error = (cameraState as? CameraState.Error)?.message.orEmpty() + ui.message.orEmpty()
                if ("USB write failed at 0/" in error || "USB read failed" in error) {
                    Text(stringResource(R.string.camera_hint_usb_refused), color = MaterialTheme.colorScheme.error)
                }
                Buttons {
                    if (connected) {
                        OutlinedButton(onClick = controller::disconnect, enabled = !ui.busy) { Text(stringResource(R.string.disconnect)) }
                    } else {
                        Button(onClick = controller::connect, enabled = !ui.busy) { Text(stringResource(R.string.connect)) }
                    }
                    if (stats.running) {
                        OutlinedButton(onClick = graph.liveView::stop) { Text(stringResource(R.string.stop_live_view)) }
                    } else {
                        Button(onClick = graph.liveView::start, enabled = connected) { Text(stringResource(R.string.start_live_view)) }
                    }
                }
                Buttons {
                    Button(onClick = controller::autoFocus, enabled = connected && !ui.busy) { Text(stringResource(R.string.autofocus)) }
                    Button(onClick = controller::capture, enabled = connected && !ui.busy) { Text(stringResource(R.string.capture)) }
                }
                Buttons {
                    listOf(1, 5, 10).forEach { level ->
                        FilterChip(
                            selected = ui.zoom == level,
                            onClick = { controller.zoom(level) },
                            enabled = connected && !ui.busy,
                            label = { Text(stringResource(R.string.zoom, level)) },
                        )
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Switch(checked = ui.autoFocusBeforeCapture, onCheckedChange = controller::setAutoFocusBeforeCapture)
                    Text(stringResource(R.string.af_before_capture), Modifier.padding(start = 8.dp))
                }
                ui.lastFocus?.let {
                    Text(stringResource(R.string.focus_result, it.status.name, it.durationMs.toInt(), hex16(it.responseCode)))
                }
                ui.lastCaptureSummary?.let { Text(stringResource(R.string.last_capture, it), style = MaterialTheme.typography.bodySmall) }
                ui.lastCaptureThumbnail?.let {
                    Image(it, contentDescription = null, modifier = Modifier.fillMaxWidth().height(160.dp), contentScale = ContentScale.Fit)
                }
                ui.message?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
            Section(stringResource(R.string.settings)) {
                Text(stringResource(R.string.capture_target))
                Buttons {
                    listOf(
                        CaptureTarget.CARD_AND_TABLET to R.string.capture_target_both,
                        CaptureTarget.CARD_ONLY to R.string.capture_target_card,
                        CaptureTarget.TABLET_ONLY to R.string.capture_target_tablet,
                    ).forEach { (target, label) ->
                        FilterChip(
                            selected = config.captureTarget == target,
                            onClick = { graph.cameraConfig.value = config.copy(captureTarget = target) },
                            label = { Text(stringResource(label)) },
                        )
                    }
                }
                (cameraState as? CameraState.Connected)?.info?.captureTarget?.let { active ->
                    Text(stringResource(R.string.capture_target_active, stringResource(captureTargetLabel(active))), style = MaterialTheme.typography.bodySmall)
                }
                Text(stringResource(R.string.capture_target_sd_hint), style = MaterialTheme.typography.bodySmall)
                Text(stringResource(R.string.settings_reconnect_hint), style = MaterialTheme.typography.bodySmall)
                Text(stringResource(R.string.full_press_af))
                Buttons {
                    FilterChip(
                        selected = config.fullPressAfParam == 0,
                        onClick = { graph.cameraConfig.value = config.copy(fullPressAfParam = 0) },
                        label = { Text(stringResource(R.string.full_press_af_on)) },
                    )
                    FilterChip(
                        selected = config.fullPressAfParam == 1,
                        onClick = { graph.cameraConfig.value = config.copy(fullPressAfParam = 1) },
                        label = { Text(stringResource(R.string.full_press_af_off)) },
                    )
                }
            }
        }
    }
}

/** Live view image (letterboxed) that reports taps as normalized image coordinates. */
@Composable
fun LiveView(
    graph: PocGraph,
    modifier: Modifier = Modifier,
    focusPoint: Pair<Float, Float>? = null,
    onTap: ((Float, Float) -> Unit)? = null,
) {
    val frame by graph.liveView.frame.collectAsStateWithLifecycle()
    Box(modifier.fillMaxWidth().background(Color.Black), contentAlignment = Alignment.Center) {
        val image: ImageBitmap? = frame
        if (image == null) {
            Text(stringResource(R.string.no_live_view), color = Color.White)
            return@Box
        }
        Image(image, contentDescription = null, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())
        Canvas(
            Modifier.fillMaxSize().pointerInput(image.width, image.height) {
                detectTapGestures { offset ->
                    val rect = fitRect(size.width.toFloat(), size.height.toFloat(), image.width, image.height)
                    val x = (offset.x - rect.first) / rect.third
                    val y = (offset.y - rect.second) / (rect.third * image.height / image.width)
                    if (x in 0f..1f && y in 0f..1f) onTap?.invoke(x, y)
                }
            },
        ) {
            val point = focusPoint ?: return@Canvas
            val rect = fitRect(size.width, size.height, image.width, image.height)
            val center = Offset(rect.first + point.first * rect.third, rect.second + point.second * rect.third * image.height / image.width)
            val half = rect.third / 16
            drawRect(
                Color(0xFF00E676),
                topLeft = Offset(center.x - half, center.y - half),
                size = androidx.compose.ui.geometry.Size(half * 2, half * 2),
                style = Stroke(width = 4f),
            )
        }
    }
}

/** Returns (left, top, width) of an image of the given size fitted inside the container. */
private fun fitRect(containerW: Float, containerH: Float, imageW: Int, imageH: Int): Triple<Float, Float, Float> {
    val scale = minOf(containerW / imageW, containerH / imageH)
    val w = imageW * scale
    val h = imageH * scale
    return Triple((containerW - w) / 2, (containerH - h) / 2, w)
}

private fun captureTargetLabel(target: CaptureTarget): Int = when (target) {
    CaptureTarget.CARD_AND_TABLET -> R.string.capture_target_both
    CaptureTarget.CARD_ONLY -> R.string.capture_target_card
    CaptureTarget.TABLET_ONLY -> R.string.capture_target_tablet
}

@Composable
fun cameraStateText(state: CameraState): String = when (state) {
    CameraState.Disconnected -> stringResource(R.string.camera_disconnected)
    CameraState.WaitingForPermission -> stringResource(R.string.camera_waiting_permission)
    CameraState.Connecting -> stringResource(R.string.camera_connecting)
    is CameraState.Connected -> stringResource(
        R.string.camera_connected,
        state.info.model,
        state.info.firmware,
        state.info.batteryLevel?.toString() ?: "?",
    )
    is CameraState.Error -> stringResource(R.string.camera_error, state.message)
}
