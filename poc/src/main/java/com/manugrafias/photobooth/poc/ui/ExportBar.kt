package com.manugrafias.photobooth.poc.ui

import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.unit.dp
import com.manugrafias.photobooth.poc.PocGraph
import com.manugrafias.photobooth.poc.R
import com.manugrafias.photobooth.poc.core.ExportResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Bottom bar, visible on every tab: zips the results into Downloads/PhotoBooth and shares them. */
@Composable
fun ExportBar(graph: PocGraph, modifier: Modifier = Modifier) {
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

    Column(modifier.fillMaxWidth()) {
        HorizontalDivider()
        Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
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
            result?.let { Text(stringResource(R.string.export_done, it.fileName, it.files), color = MaterialTheme.colorScheme.secondary) }
            error?.let { Text(stringResource(R.string.export_failed, it), color = MaterialTheme.colorScheme.error) }
        }
    }
}
