package dev.bipinnatus.messaging.arch.ui

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.bipinnatus.messaging.arch.AppController

@Composable
fun ValidationScreen(controller: AppController) {
    val ui by controller.state.collectAsState()
    var tab by remember { mutableStateOf(0) }
    LaunchedEffect(Unit) { controller.start() }
    MaterialTheme {
        Column(Modifier.fillMaxSize().padding(8.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TabButton("场景", 0, tab) { tab = it }
                TabButton("数据", 1, tab) { tab = it }
                TabButton("真机验收", 2, tab) { tab = it }
                TabButton("高级", 3, tab) { tab = it }
            }
            when (tab) {
                0 -> ScenarioTab(ui, controller)
                1 -> DataTab(ui, controller)
                2 -> ChecklistTab(ui, controller)
                else -> AdvancedTab(ui, controller)
            }
        }
    }
}

@Composable
private fun TabButton(label: String, index: Int, current: Int, onSelect: (Int) -> Unit) {
    Button(onClick = { onSelect(index) }, enabled = current != index) { Text(label) }
}
