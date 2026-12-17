package dev.bipinnatus.messaging.arch.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.bipinnatus.messaging.arch.AppController
import dev.bipinnatus.messaging.arch.UiState
import dev.bipinnatus.messaging.arch.data.scenario.ScenarioDefinition
import dev.bipinnatus.messaging.arch.data.scenario.ScenarioResult
import dev.bipinnatus.messaging.arch.data.scenario.ScenarioStepResult

@Composable
fun ScenarioTab(ui: UiState, controller: AppController) {
    val selected = ui.selectedScenarioId?.let { id -> ui.scenarios.firstOrNull { it.id == id } }
    var exportScenarioId by remember { mutableStateOf<String?>(null) }
    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json"),
    ) { uri ->
        val id = exportScenarioId
        if (uri != null && id != null) controller.exportReproPackUri(id, uri)
    }
    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) controller.importReproPackUri(uri)
    }
    Column(Modifier.fillMaxSize()) {
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            TextButton(onClick = { importLauncher.launch(arrayOf("application/json", "text/*", "*/*")) }) {
                Text("导入复现包")
            }
            if (selected != null && ui.scenarioResults[selected.id] != null) {
                TextButton(onClick = {
                    exportScenarioId = selected.id
                    exportLauncher.launch("repro-${selected.id}.json")
                }) { Text("导出复现包") }
            }
        }
        ui.packStatus?.let { status ->
            Text(status, style = MaterialTheme.typography.labelSmall)
        }
        ui.packReplay?.let { replay ->
            Text(
                if (replay.ok) "回放结果：一致（${replay.steps.size} 步）" else "回放结果：分叉（${replay.failures.size} 项）",
                style = MaterialTheme.typography.titleSmall,
            )
            replay.failures.forEach { failure ->
                Text("· $failure", style = MaterialTheme.typography.labelSmall)
            }
        }
        if (selected == null) {
            ScenarioList(ui, controller)
        } else {
            ScenarioDetail(ui, selected, controller)
        }
    }
}

@Composable
private fun ScenarioList(ui: UiState, controller: AppController) {
    LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        items(ui.scenarios, key = { it.id }) { def ->
            val result = ui.scenarioResults[def.id]
            Card(Modifier.fillMaxWidth().clickable { controller.selectScenario(def.id) }) {
                Column(Modifier.padding(10.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("${def.category.label} · ${def.title}", style = MaterialTheme.typography.titleSmall)
                    }
                    Text(def.purpose, style = MaterialTheme.typography.bodySmall)
                    Text("预期：${def.expected}", style = MaterialTheme.typography.bodySmall)
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        val badge = when {
                            ui.runningScenarioId == def.id -> "运行中…"
                            result == null -> "未运行"
                            result.passed -> "通过"
                            else -> "失败（${result.failures.size} 项）"
                        }
                        Text(badge, style = MaterialTheme.typography.labelMedium)
                        Button(onClick = { controller.runScenario(def.id) }) { Text("运行") }
                        TextButton(onClick = { controller.selectScenario(def.id) }) { Text("查看步骤") }
                    }
                }
            }
        }
    }
}

@Composable
private fun ScenarioDetail(ui: UiState, def: ScenarioDefinition, controller: AppController) {
    val result: ScenarioResult? = ui.scenarioResults[def.id]
    LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(onClick = { controller.selectScenario(null) }) { Text("← 返回列表") }
                Button(onClick = { controller.runScenario(def.id) }) { Text("重新运行") }
            }
            Text("${def.category.label} · ${def.title}", style = MaterialTheme.typography.titleMedium)
            Text("目的：${def.purpose}", style = MaterialTheme.typography.bodySmall)
            Text("预期：${def.expected}", style = MaterialTheme.typography.bodySmall)
            def.manualChecks.forEach { check ->
                Text("人工观察：$check", style = MaterialTheme.typography.labelSmall)
            }
        }
        item {
            Text("步骤脚本（${def.steps.size} 步）", style = MaterialTheme.typography.titleSmall)
            def.steps.forEachIndexed { index, step ->
                Text("${index + 1}. ${step.label}", style = MaterialTheme.typography.labelSmall)
            }
        }
        item {
            val summary = when {
                ui.runningScenarioId == def.id -> "运行中…"
                result == null -> "尚未运行"
                result.passed -> "通过：${result.summary.removePrefix("通过：")}"
                else -> "失败（${result.failures.size} 项）：${result.failures.joinToString("；")}"
            }
            Text(summary, style = MaterialTheme.typography.titleSmall)
        }
        if (result != null) {
            item {
                Text("时间线 / 每步状态变化", style = MaterialTheme.typography.titleSmall)
            }
            items(result.stepResults, key = { it.stepIndex }) { step ->
                StepResultBlock(step)
            }
        }
    }
}

private fun ScenarioResult.expectedOrSummary(): String = summary.removePrefix("通过：")

@Composable
private fun StepResultBlock(step: ScenarioStepResult) {
    Column(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
        Text(
            "${step.stepIndex + 1}. ${step.label}  [${step.stateHash.take(8)}]",
            style = MaterialTheme.typography.labelMedium,
        )
        step.diff.take(8).forEach { line ->
            Text("   $line", style = MaterialTheme.typography.labelSmall)
        }
        if (step.diff.size > 8) {
            Text("   … 还有 ${step.diff.size - 8} 行变化", style = MaterialTheme.typography.labelSmall)
        }
    }
}
