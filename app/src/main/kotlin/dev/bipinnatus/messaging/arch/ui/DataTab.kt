package dev.bipinnatus.messaging.arch.ui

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
import androidx.compose.material3.OutlinedTextField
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
import dev.bipinnatus.messaging.arch.data.dataset.DatasetPreset
import dev.bipinnatus.messaging.arch.model.Message
import dev.bipinnatus.messaging.arch.model.MessageState

@Composable
fun DataTab(ui: UiState, controller: AppController) {
    if (ui.selectedId != null) {
        ChatView(ui, controller)
    } else {
        DataHome(ui, controller)
    }
}

@Composable
private fun DataHome(ui: UiState, controller: AppController) {
    LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        item {
            Text("真实感测试数据", style = MaterialTheme.typography.titleMedium)
            Button(onClick = { controller.selectTab(1) }) { Text("新建消息 / 模拟收件（操作台）") }
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                OutlinedTextField(
                    value = ui.datasetSeed,
                    onValueChange = { controller.setDatasetSeed(it) },
                    label = { Text("随机种子") },
                    modifier = Modifier.weight(1f),
                    singleLine = true,
                )
            }
            DatasetPreset.entries.forEach { preset ->
                Button(
                    onClick = { controller.loadDataset(preset, ui.datasetSeed) },
                    enabled = !ui.datasetBusy,
                ) { Text("生成 ${preset.label}") }
            }
            ui.datasetStats?.let { stats ->
                Text(
                    "已生成：${stats.conversations} 会话 / ${stats.messages} 消息 / 未读 ${stats.unread} / " +
                        "失败 ${stats.failed} / 彩信 ${stats.mms} / 用时 ${stats.elapsedMs}ms（seed=${stats.seed}）",
                    style = MaterialTheme.typography.labelSmall,
                )
            }
            if (ui.datasetBusy) Text("正在生成数据…", style = MaterialTheme.typography.labelSmall)
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                OutlinedTextField(
                    value = ui.searchQuery,
                    onValueChange = { controller.updateSearchQuery(it) },
                    label = { Text("搜索消息内容") },
                    modifier = Modifier.weight(1f),
                    singleLine = true,
                )
                Button(onClick = { controller.runSearch() }) { Text("搜索") }
            }
            if (ui.searchResults.isNotEmpty()) {
                Text("搜索结果（${ui.searchResults.size}）", style = MaterialTheme.typography.titleSmall)
            }
        }
        if (ui.searchResults.isNotEmpty()) {
            items(ui.searchResults.take(20), key = { "s-${it.id}" }) { msg ->
                SearchResultRow(msg) { controller.selectConversation(msg.conversationId) }
            }
            item { Text("仅显示前 20 条", style = MaterialTheme.typography.labelSmall) }
        }
        item {
            Text("会话（显示 ${ui.conversations.size}）", style = MaterialTheme.typography.titleSmall)
        }
        items(ui.conversations, key = { it.id }) { conv ->
            Column(
                Modifier
                    .fillMaxWidth()
                    .clickable { controller.selectConversation(conv.id) }
                    .padding(vertical = 6.dp),
            ) {
                Text(
                    "${if (conv.unread) "● 未读  " else ""}${conv.title}  (#${conv.id})",
                    style = MaterialTheme.typography.titleSmall,
                )
                Text(conv.snippet ?: "", style = MaterialTheme.typography.bodySmall)
            }
        }
        if (ui.conversations.size >= ui.conversationLimit) {
            item {
                TextButton(onClick = { controller.loadMoreConversations() }) {
                    Text("加载更多会话（+50）")
                }
            }
        }
    }
}

@Composable
private fun SearchResultRow(msg: Message, onClick: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 4.dp),
    ) {
        Text("会话 #${msg.conversationId} · ${StatusText.message(msg)}", style = MaterialTheme.typography.labelSmall)
        Text(msg.text ?: "", style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun ChatView(ui: UiState, controller: AppController) {
    val conversation = ui.conversations.firstOrNull { it.id == ui.selectedId }
    var draft by remember { mutableStateOf("") }
    var incomingDraft by remember { mutableStateOf("") }
    Column(Modifier.fillMaxSize()) {
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            TextButton(onClick = { controller.closeConversation() }) { Text("← 会话列表") }
            Text(
                conversation?.title ?: "会话 #${ui.selectedId}",
                style = MaterialTheme.typography.titleMedium,
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            TextButton(onClick = { controller.markSelectedRead() }) { Text("标记已读") }
            TextButton(onClick = { controller.markSelectedSeen() }) { Text("标记已见") }
            TextButton(onClick = { controller.dismissSelectedNotification() }) { Text("划掉通知") }
        }
        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            items(ui.messages, key = { it.id }) { msg ->
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(6.dp)) {
                        Text(
                            "${if (msg.isOutgoing) "发出" else "收到"} · ${StatusText.message(msg, ui.clockNow, ui.snapshot)}",
                            style = MaterialTheme.typography.labelSmall,
                        )
                        Text(msg.text ?: "(无文本)", style = MaterialTheme.typography.bodyMedium)
                        if (msg.isOutgoing && msg.state == MessageState.OUTGOING_FAILED) {
                            TextButton(onClick = { controller.resendMessage(msg.id) }) { Text("重发") }
                        }
                        if (msg.isOutgoing && msg.state == MessageState.OUTGOING_COMPLETE) {
                            TextButton(onClick = { controller.simulateDeliveryReport(msg.id, success = true) }) {
                                Text("模拟送达成功")
                            }
                            TextButton(onClick = { controller.simulateDeliveryReport(msg.id, success = false) }) {
                                Text("模拟送达失败")
                            }
                        }
                        if (!msg.isOutgoing && (msg.state == MessageState.INCOMING_YET_TO_MANUAL_DOWNLOAD ||
                                msg.state == MessageState.INCOMING_DOWNLOAD_FAILED)
                        ) {
                            TextButton(onClick = { controller.downloadMms(msg.id) }) { Text("下载彩信") }
                        }
                    }
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            OutlinedTextField(
                value = incomingDraft,
                onValueChange = { incomingDraft = it },
                label = { Text("模拟收到新短信") },
                modifier = Modifier.weight(1f),
                singleLine = true,
            )
            Button(onClick = {
                controller.simulateIncomingToSelected(incomingDraft)
                incomingDraft = ""
            }) { Text("收信") }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            OutlinedTextField(
                value = draft,
                onValueChange = { draft = it },
                label = { Text("输入短信") },
                modifier = Modifier.weight(1f),
                singleLine = true,
            )
            Button(onClick = {
                controller.sendMessage(draft)
                draft = ""
            }) { Text("发送") }
        }
    }
}
