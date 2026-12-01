package com.manugrafias.photobooth.poc.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.manugrafias.photobooth.poc.PocGraph
import com.manugrafias.photobooth.poc.BuildConfig
import com.manugrafias.photobooth.poc.R

@Composable
fun PocApp(graph: PocGraph) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    val simulated by graph.useSimulatedHardware.collectAsStateWithLifecycle()
    val tabs = listOf(R.string.tab_camera, R.string.tab_test1, R.string.tab_test2, R.string.tab_test3, R.string.tab_log)

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.fillMaxSize()) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(verticalAlignment = Alignment.Bottom) {
                    Text(stringResource(R.string.app_name), style = MaterialTheme.typography.titleLarge)
                    Text("  v${BuildConfig.VERSION_NAME}", style = MaterialTheme.typography.bodySmall)
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.simulated_hardware))
                    Switch(checked = simulated, onCheckedChange = { graph.useSimulatedHardware.value = it }, modifier = Modifier.padding(start = 8.dp))
                }
            }
            ScrollableTabRow(selectedTabIndex = tab, edgePadding = 16.dp) {
                tabs.forEachIndexed { index, title ->
                    Tab(selected = tab == index, onClick = { tab = index }, text = { Text(stringResource(title)) })
                }
            }
            Column(Modifier.weight(1f).fillMaxWidth().padding(16.dp)) {
                when (tab) {
                    0 -> CameraScreen(graph)
                    1 -> SoakScreen(graph)
                    2 -> PrinterScreen(graph)
                    3 -> BatteryScreen(graph)
                    else -> LogScreen(graph)
                }
            }
            ExportBar(graph)
        }
    }
}
