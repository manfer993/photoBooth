package com.manugrafias.photobooth.poc.ui

import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.manugrafias.photobooth.poc.PocGraph
import com.manugrafias.photobooth.poc.R
import com.manugrafias.photobooth.poc.core.ExportResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun LogScreen(graph: PocGraph) {
    val lines by graph.log.lines.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var exporting by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<ExportResult?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    val shareTitle = stringResource(R.string.share_title)

    fun export(includePhotos: Boolean) {
        exporting = true
        error = null
        scope.launch {
            try {
                result = withContext(Dispatchers.IO) { graph.exporter.export(includePhotos) }
            } catch (e: Exception) {
                error = e.message
            } finally {
                exporting = false
            }
        }
    }

    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(R.string.log_file, graph.log.file.absolutePath), style = MaterialTheme.typography.bodySmall)
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), reverseLayout = true) {
            items(lines.asReversed()) { line ->
                Text(line, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
            }
        }
        result?.let { Text(stringResource(R.string.export_done, it.fileName, it.files), color = MaterialTheme.colorScheme.secondary) }
        error?.let { Text(stringResource(R.string.export_failed, it), color = MaterialTheme.colorScheme.error) }
        Buttons {
            Button(onClick = { export(includePhotos = false) }, enabled = !exporting) {
                Text(stringResource(if (exporting) R.string.exporting else R.string.export_results))
            }
            OutlinedButton(onClick = { export(includePhotos = true) }, enabled = !exporting) {
                Text(stringResource(R.string.export_with_photos))
            }
            result?.let { exported ->
                OutlinedButton(onClick = {
                    val send = Intent(Intent.ACTION_SEND)
                        .setType("application/zip")
                        .putExtra(Intent.EXTRA_STREAM, exported.uri)
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    context.startActivity(Intent.createChooser(send, shareTitle))
                }) { Text(stringResource(R.string.share)) }
            }
        }
    }
}
