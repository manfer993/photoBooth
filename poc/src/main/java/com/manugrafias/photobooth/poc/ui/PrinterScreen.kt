@file:OptIn(ExperimentalMaterial3Api::class)

package com.manugrafias.photobooth.poc.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.manugrafias.photobooth.poc.PocGraph
import com.manugrafias.photobooth.poc.R
import com.manugrafias.photobooth.poc.tests.PrintCanvas
import com.manugrafias.photobooth.poc.tests.PrintSource
import com.manugrafias.photobooth.printer.DocumentFormat

private val KEY_ATTRIBUTES = listOf(
    "printer-make-and-model", "printer-state", "printer-state-reasons", "ipp-versions-supported",
    "document-format-supported", "media-ready", "media-default", "media-supported", "media-col-ready",
    "print-scaling-supported", "print-scaling-default", "printer-resolution-supported",
    "marker-names", "marker-levels",
)

@Composable
fun PrinterScreen(graph: PocGraph) {
    val s by graph.printTest.state.collectAsStateWithLifecycle()
    val lastCapture by graph.lastCapture.collectAsStateWithLifecycle()
    val controller = graph.printTest

    Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Section(stringResource(R.string.test2_title)) {
                Text(stringResource(R.string.test2_description), style = MaterialTheme.typography.bodyMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(s.host, { v -> controller.update { it.copy(host = v) } }, label = { Text(stringResource(R.string.host)) }, modifier = Modifier.width(220.dp), singleLine = true)
                    OutlinedTextField(
                        s.port, { v -> controller.update { it.copy(port = v.filter(Char::isDigit)) } }, label = { Text(stringResource(R.string.port)) },
                        modifier = Modifier.width(110.dp), singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    )
                    OutlinedTextField(s.path, { v -> controller.update { it.copy(path = v) } }, label = { Text(stringResource(R.string.path)) }, modifier = Modifier.width(160.dp), singleLine = true)
                }
                Buttons {
                    OutlinedButton(onClick = controller::discover, enabled = !s.discovering) {
                        Text(stringResource(if (s.discovering) R.string.discovering else R.string.discover))
                    }
                    Button(onClick = controller::queryStatus, enabled = !s.busy && s.host.isNotBlank()) { Text(stringResource(R.string.query_status)) }
                }
                s.discovered.forEach { found ->
                    OutlinedButton(onClick = { controller.select(found) }) { Text("${found.name} · ${found.target.httpUrl}") }
                }
                s.message?.let { Text(it, color = MaterialTheme.colorScheme.secondary) }
            }

            Section(stringResource(R.string.print_chart)) {
                Text(stringResource(R.string.format))
                Buttons {
                    DocumentFormat.entries.forEach { format ->
                        val supported = s.formats.isEmpty() || format.mimeType in s.formats
                        FilterChip(
                            selected = s.format == format,
                            onClick = { controller.update { it.copy(format = format) } },
                            label = { Text(format.mimeType + if (supported) "" else " (no anunciado)") },
                        )
                    }
                }
                Text(stringResource(R.string.canvas))
                Buttons {
                    PrintCanvas.entries.forEach { canvas ->
                        FilterChip(selected = s.canvas == canvas, onClick = { controller.update { it.copy(canvas = canvas) } }, label = { Text(canvas.label) })
                    }
                }
                Text(stringResource(R.string.media))
                MediaPicker(s.media, s.mediaOptions) { media -> controller.update { it.copy(media = media) } }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Switch(checked = s.borderless, onCheckedChange = { v -> controller.update { it.copy(borderless = v) } })
                    Text(stringResource(R.string.borderless), Modifier.padding(start = 8.dp))
                }
                Text(stringResource(R.string.scaling))
                Buttons {
                    FilterChip(selected = s.scaling == null, onClick = { controller.update { it.copy(scaling = null) } }, label = { Text(stringResource(R.string.scaling_omit)) })
                    (s.scalingOptions.ifEmpty { listOf("auto", "fit", "fill", "none") }).forEach { option ->
                        FilterChip(selected = s.scaling == option, onClick = { controller.update { it.copy(scaling = option) } }, label = { Text(option) })
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { controller.update { it.copy(copies = (it.copies - 1).coerceAtLeast(1)) } }) { Text("−") }
                    Text(stringResource(R.string.copies, s.copies))
                    OutlinedButton(onClick = { controller.update { it.copy(copies = (it.copies + 1).coerceAtMost(5)) } }) { Text("+") }
                }
                Buttons {
                    Button(onClick = { controller.print(PrintSource.CHART) }, enabled = !s.busy && s.host.isNotBlank()) { Text(stringResource(R.string.print_chart)) }
                    Button(onClick = { controller.print(PrintSource.LAST_CAPTURE) }, enabled = !s.busy && s.host.isNotBlank() && lastCapture != null) {
                        Text(stringResource(R.string.print_last_capture))
                    }
                }
                s.job?.let { job ->
                    val dash = stringResource(R.string.not_yet)
                    Text(
                        stringResource(
                            R.string.job_progress, job.jobId, job.state.name, job.acceptedMs.toInt(),
                            job.processingMs?.let { "$it ms" } ?: dash, job.completedMs?.let { "$it ms" } ?: dash,
                        ),
                    )
                    if (job.reasons.isNotEmpty()) Text(stringResource(R.string.job_reasons, job.reasons.joinToString()))
                }
                Text(stringResource(R.string.output_dir, s.outputDir), style = MaterialTheme.typography.bodySmall)
            }
        }

        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            s.status?.let { status ->
                Section(stringResource(R.string.query_status)) {
                    if (status.errors.isNotEmpty()) {
                        Text(stringResource(R.string.printer_errors, status.errors.joinToString()), color = MaterialTheme.colorScheme.error)
                    }
                    KEY_ATTRIBUTES.forEach { key ->
                        status.attributes[key]?.let { values ->
                            Text("$key: ${values.joinToString(", ")}", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MediaPicker(selected: String?, options: List<String>, onSelect: (String?) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        OutlinedButton(onClick = { open = true }) { Text(selected ?: stringResource(R.string.media_auto)) }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(text = { Text(stringResource(R.string.media_auto)) }, onClick = { onSelect(null); open = false })
            options.forEach { media ->
                DropdownMenuItem(text = { Text(media) }, onClick = { onSelect(media); open = false })
            }
        }
    }
}
