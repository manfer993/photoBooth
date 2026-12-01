package com.manugrafias.photobooth.poc.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.manugrafias.photobooth.poc.PocGraph
import com.manugrafias.photobooth.poc.R

@Composable
fun LogScreen(graph: PocGraph) {
    val lines by graph.log.lines.collectAsStateWithLifecycle()
    Column(Modifier.fillMaxSize()) {
        Text(stringResource(R.string.log_file, graph.log.file.absolutePath), style = MaterialTheme.typography.bodySmall)
        LazyColumn(Modifier.fillMaxSize(), reverseLayout = true) {
            items(lines.asReversed()) { line ->
                Text(line, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
            }
        }
    }
}
