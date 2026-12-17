package dev.bipinnatus.messaging.arch.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.bipinnatus.messaging.arch.AppController
import dev.bipinnatus.messaging.arch.UiState
import dev.bipinnatus.messaging.arch.selfcheck.ChecklistEntry
import dev.bipinnatus.messaging.arch.selfcheck.ChecklistKind
import dev.bipinnatus.messaging.arch.selfcheck.DeviceChecklist

@Composable
fun ChecklistTab(ui: UiState, controller: AppController) {
    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/plain"),
    ) { uri ->
        if (uri != null) controller.exportChecklistReportUri(uri)
    }
    val recorded = DeviceChecklist.items.count { ui.checklist[it.id]?.passed != null }
    val passed = DeviceChecklist.items.count { ui.checklist[it.id]?.passed == true }
    LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        item {
            Text("真机验收清单（约 10–15 分钟）", style = MaterialTheme.typography.titleMedium)
            Text(
                "已记录 $recorded/${DeviceChecklist.items.size}，通过 $passed。每项都给出可执行入口（操作台/系统通知栏）；结果自动保存。",
                style = MaterialTheme.typography.bodySmall,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                OutlinedButton(onClick = { exportLauncher.launch("device-checklist-report.txt") }) {
                    Text("导出验收报告")
                }
                OutlinedButton(onClick = { controller.selectTab(1) }) { Text("去操作台") }
            }
            ui.packStatus?.let { Text(it, style = MaterialTheme.typography.labelSmall) }
            Text(
                "标签：[${ChecklistKind.REAL_SYSTEM.label}] 走真实 Android 通知/权限/回复/划掉；[${ChecklistKind.SIMULATED.label}] 走快照/假传输/假 Provider。",
                style = MaterialTheme.typography.labelSmall,
            )
        }
        items(DeviceChecklist.items, key = { it.id }) { item ->
            val entry = ui.checklist[item.id] ?: ChecklistEntry()
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("[${item.kind.label}] ${item.title}", style = MaterialTheme.typography.titleSmall)
                    Text("预期：${item.expected}", style = MaterialTheme.typography.bodySmall)
                    item.steps.forEachIndexed { index, step ->
                        Text("  ${index + 1}. $step", style = MaterialTheme.typography.labelSmall)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        val status = when (entry.passed) {
                            true -> "结果：通过"
                            false -> "结果：失败"
                            null -> "结果：未记录"
                        }
                        Text(status, style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(top = 10.dp))
                        Button(onClick = { controller.selectChecklistResult(item.id, true) }) { Text("通过") }
                        OutlinedButton(onClick = { controller.selectChecklistResult(item.id, false) }) { Text("失败") }
                        TextButton(onClick = { controller.selectChecklistResult(item.id, null) }) { Text("清除") }
                    }
                    OutlinedTextField(
                        value = entry.note,
                        onValueChange = { controller.setChecklistNote(item.id, it) },
                        label = { Text("备注（机型/运营商/现象）") },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
        item {
            Text("\n${DeviceChecklist.NOT_WIRED_NOTE}", style = MaterialTheme.typography.labelSmall)
        }
    }
}
