package dev.bipinnatus.messaging.arch.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.bipinnatus.messaging.arch.AppController
import dev.bipinnatus.messaging.arch.UiState

@Composable
fun ValidationScreen(controller: AppController) {
    val ui by controller.state.collectAsState()
    LaunchedEffect(Unit) { controller.start() }
    MaterialTheme {
        Column(Modifier.fillMaxSize().padding(8.dp)) {
            Row(
                Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                TabButton("场景", 0, ui.selectedTab, controller)
                TabButton("操作台", 1, ui.selectedTab, controller)
                TabButton("数据", 2, ui.selectedTab, controller)
                TabButton("验收", 3, ui.selectedTab, controller)
                TabButton("高级", 4, ui.selectedTab, controller)
            }
            if (!ui.notificationsAvailable && ui.notificationPermissionGranted.not() && ui.snapshot.permissions.notifications) {
                Text(
                    "提示：通知权限未授予/通知被禁用，通知与快捷回复测试不可用（去「操作台」或「高级」授权）",
                    style = MaterialTheme.typography.labelSmall,
                )
            }
            when (ui.selectedTab) {
                0 -> ScenarioTab(ui, controller)
                1 -> LabTab(ui, controller)
                2 -> DataTab(ui, controller)
                3 -> ChecklistTab(ui, controller)
                else -> AdvancedTab(ui, controller)
            }
        }
        if (ui.classZeroVisible != null) {
            ClassZeroDialog(ui, controller)
        }
    }
}

@Composable
private fun TabButton(label: String, index: Int, current: Int, controller: AppController) {
    Button(onClick = { controller.selectTab(index) }, enabled = current != index) { Text(label) }
}

@Composable
private fun ClassZeroDialog(ui: UiState, controller: AppController) {
    val msg = ui.classZeroVisible ?: return
    val remainingSec = ((ui.classZeroAutoSaveAt ?: 0L) - ui.clockNow).coerceAtLeast(0L) / 1000L
    AlertDialog(
        onDismissRequest = {},
        title = { Text("Class 0 零级短信（闪信）") },
        text = {
            Column {
                Text("来自：${msg.sender}", style = MaterialTheme.typography.labelMedium)
                Text(msg.body, style = MaterialTheme.typography.bodyLarge)
                if (ui.classZeroQueued > 0) {
                    Text("队列中还有 ${ui.classZeroQueued} 条等待显示", style = MaterialTheme.typography.labelSmall)
                }
                Text(
                    "不操作将在约 ${remainingSec} 秒后自动保存（5 分钟计时）",
                    style = MaterialTheme.typography.labelSmall,
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { controller.saveClassZero() }) { Text("保存") }
        },
        dismissButton = {
            Row {
                TextButton(onClick = { controller.discardClassZero() }) { Text("丢弃") }
                TextButton(onClick = { controller.advanceClock(5 * 60 * 1000L) }) { Text("快进 5 分钟") }
            }
        },
    )
}
