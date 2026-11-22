package com.android.messaging.debug

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import dev.bipinnatus.messaging.core.data.dao.DebugConversationRow
import dev.bipinnatus.messaging.core.data.dao.DebugDao
import dev.bipinnatus.messaging.core.data.dao.DebugMessageRow
import dev.bipinnatus.messaging.core.data.dao.DebugParticipantRow
import dev.bipinnatus.messaging.core.data.dao.DebugPendingRow
import dev.bipinnatus.messaging.core.data.dao.NotificationDao
import dev.bipinnatus.messaging.core.data.debug.RingLog
import dev.bipinnatus.messaging.core.data.receive.ReceiveSmsUseCaseResult
import dev.bipinnatus.messaging.core.domain.MessageState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * D1 调试屏:检查器(引擎队列 / 通知面 / 数据库三表 / 环境)+ 注入器
 * (接收短信全链 / 强制消息状态)。全部只读 DAO + 既有用例缝,不旁路生产逻辑。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DebugScreen(
    debugDao: DebugDao,
    notificationDao: NotificationDao,
    receiveSms: suspend (sender: String, body: String, subId: Int) -> ReceiveSmsUseCaseResult,
    transportMode: suspend () -> String,
    envInfo: suspend () -> String,
    syncStatus: suspend () -> String,
    activeNotifications: () -> String,
    /** u9 补充交付:分析预览(body → verdict/hits/验证码文本;直调规则引擎,不落库)。 */
    analyzePreview: suspend (body: String) -> String = { "" },
    runUpdateErrors: suspend () -> Unit = {},
    onBack: () -> Unit,
) {
    val scope = rememberCoroutineScope()

    var pending by remember { mutableStateOf<List<DebugPendingRow>>(emptyList()) }
    var unreadCount by remember { mutableIntStateOf(0) }
    var failedCount by remember { mutableIntStateOf(0) }
    var conversations by remember { mutableStateOf<List<DebugConversationRow>>(emptyList()) }
    var messages by remember { mutableStateOf<List<DebugMessageRow>>(emptyList()) }
    var participants by remember { mutableStateOf<List<DebugParticipantRow>>(emptyList()) }
    var participantCount by remember { mutableIntStateOf(0) }
    var env by remember { mutableStateOf("") }
    var sync by remember { mutableStateOf("") }
    var notifs by remember { mutableStateOf("") }
    var mode by remember { mutableStateOf("") }
    var lastResult by remember { mutableStateOf("") }
    var ringDump by remember { mutableStateOf("") }
    var previewResult by remember { mutableStateOf("") }

    // 注入表单
    var sender by remember { mutableStateOf("+8613800138000") }
    var body by remember { mutableStateOf("D1 调试注入的测试短信") }
    var subIdText by remember { mutableStateOf("-1") }
    var forceMsgId by remember { mutableStateOf("") }
    var forceStatus by remember { mutableStateOf(MessageState.OUTGOING_FAILED) }

    // u9 分析预览文本(与注入表单解耦:预览不该改注入状态;默认带必命中垃圾示例)。
    var previewText by remember { mutableStateOf("【双11】全场五折促销,回T退订") }

    fun refresh() {
        scope.launch {
            withContext(Dispatchers.IO) {
                pending = debugDao.pendingMessages()
                unreadCount = notificationDao.unreadMessages(
                    System.currentTimeMillis() -
                        dev.bipinnatus.messaging.core.data.dao.NOTIFICATION_MAX_AGE_MS,
                ).size
                failedCount = notificationDao.failedMessages().size
                conversations = debugDao.conversations()
                messages = debugDao.recentMessages()
                participants = debugDao.participants()
                participantCount = debugDao.participantsCount()
                env = envInfo()
                sync = syncStatus()
                mode = transportMode()
                ringDump = RingLog.dump()
            }
            notifs = activeNotifications()
        }
    }

    androidx.compose.runtime.LaunchedEffect(Unit) { refresh() }

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedButton(onClick = onBack) { Text("返回") }
            OutlinedButton(onClick = { refresh() }) { Text("刷新") }
        }
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(horizontal = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            // ---- u9:分析预览(直调规则引擎,不落库不通知) ----
            item {
                DebugCard(title = "u9 分析预览(直调规则引擎;判定/命中词条/验证码,不落库)") {
                    OutlinedTextField(
                        value = previewText,
                        onValueChange = { previewText = it },
                        label = { Text("待分析正文") },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Button(onClick = {
                        scope.launch {
                            previewResult = withContext(Dispatchers.IO) {
                                analyzePreview(previewText)
                            }
                        }
                    }) { Text("分析") }
                    if (previewResult.isNotEmpty()) {
                        Mono(previewResult)
                    }
                }
            }

            // ---- 注入:接收短信(全链) ----
            item {
                DebugCard(title = "注入接收短信(走完整接收链:telephony+bugle+通知)") {
                    OutlinedTextField(
                        value = sender, onValueChange = { sender = it },
                        label = { Text("发件人") }, singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = body, onValueChange = { body = it },
                        label = { Text("正文") }, modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = subIdText, onValueChange = { subIdText = it },
                        label = { Text("subId(-1=默认)") }, singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Button(onClick = {
                        scope.launch {
                            val result = withContext(Dispatchers.IO) {
                                receiveSms(
                                    sender, body, subIdText.toIntOrNull() ?: -1,
                                )
                            }
                            // u9:spamVerdict 回显(分析判定观测;intercepted 生效与否 =
                            // verdict × per-sub 开关的交——垃圾不弹通知即拦截生效)。
                            lastResult = "conv=${result.conversationId} " +
                                "msg=${result.messageId} inserted=${result.inserted} " +
                                "spam=${result.spamVerdict}"
                            refresh()
                        }
                    }) { Text("注入") }
                    if (lastResult.isNotEmpty()) {
                        Mono(lastResult)
                    }
                }
            }

            // ---- 注入:强制消息状态(触发重试/自愈) ----
            item {
                DebugCard(title = "强制消息状态(触发引擎重试/自愈路径)") {
                    OutlinedTextField(
                        value = forceMsgId, onValueChange = { forceMsgId = it },
                        label = { Text("消息 id(见下方消息表)") }, singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text(
                        "目标状态:${forceStatus.name}(legacy=${forceStatus.legacyValue})",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        listOf(
                            MessageState.OUTGOING_FAILED,
                            MessageState.OUTGOING_AWAITING_RETRY,
                            MessageState.OUTGOING_YET_TO_SEND,
                            MessageState.OUTGOING_COMPLETE,
                            MessageState.INCOMING_COMPLETE,
                        ).forEach { state ->
                            OutlinedButton(onClick = { forceStatus = state }) {
                                Text(state.name.takeLast(14), style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                    Button(onClick = {
                        val id = forceMsgId.toLongOrNull() ?: return@Button
                        scope.launch {
                            withContext(Dispatchers.IO) {
                                debugDao.forceMessageStatus(id, forceStatus.legacyValue)
                            }
                            refresh()
                        }
                    }) { Text("强制") }
                }
            }

            // ---- 检查:引擎在途队列 ----
            item {
                DebugCard(title = "引擎在途队列(${pending.size} 条,状态 4/5/6/7)") {
                    if (pending.isEmpty()) Mono("(空)") else pending.forEach {
                        Mono("#${it.id} conv=${it.conversationId} ${stateName(it.status)} retry@${it.retryStart}")
                    }
                }
            }

            // ---- 检查:通知面 ----
            item {
                DebugCard(title = "通知面(未读 $unreadCount / 失败 $failedCount / 模式 $mode)") {
                    Mono(notifs.ifEmpty { "(无活动通知)" })
                    Button(onClick = {
                        scope.launch {
                            withContext(Dispatchers.IO) { runUpdateErrors() }
                            notifs = activeNotifications()
                        }
                    }) { Text("手动触发失败通知检查") }
                }
            }

            // ---- 检查:环境 ----
            item {
                DebugCard(title = "环形日志(发送状态机/回执/扳机/自愈取证)") {
                    Mono(ringDump.ifEmpty { "(空)" })
                    val context = androidx.compose.ui.platform.LocalContext.current
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = {
                            val cm = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE)
                                as android.content.ClipboardManager
                            cm.setPrimaryClip(
                                android.content.ClipData.newPlainText("ringlog", RingLog.dump()),
                            )
                        }) { Text("复制全文") }
                        OutlinedButton(onClick = { RingLog.clear(); refresh() }) { Text("清空") }
                    }
                }
            }
            item { DebugCard(title = "环境") { Mono(env) } }

            // ---- 检查:Sync 状态(S6/D1:引擎单飞 + 首启标志 + DataStore 水位)----
            item { DebugCard(title = "Sync 状态") { Mono(sync) } }

            // ---- 检查:会话 ----
            item { DebugCard(title = "会话(${conversations.size})") {
                conversations.take(30).forEach {
                    Mono(
                        "#${it.id} [${it.archiveStatus ?: 0}] ${it.name ?: "?"} " +
                            "| ${it.snippetText ?: ""}",
                    )
                }
            } }

            // ---- 检查:消息(最近 40) ----
            item {
                // 时间戳显示 = 排序键可见化(消息流按 received_timestamp DESC 排序;
                // 若新消息排到历史之前,先看这里的 ts 是否小于历史行)。
                DebugCard(title = "消息(最近 40,新→旧)") {
                messages.take(40).forEach {
                    Mono(
                        "#${it.id} conv=${it.conversationId} " +
                            "ts=${java.text.SimpleDateFormat("MM-dd HH:mm:ss", java.util.Locale.US)
                                .format(java.util.Date(it.receivedTimestamp ?: 0L))} " +
                            "${stateName(it.status)} " +
                            "seen=${it.seen} read=${it.read} uri=${it.smsUri ?: "-"}",
                    )
                }
            } }

            // ---- 检查:参与者 ----
            item {
                // 最近优先(_id DESC):历史同步后参与者可达数百行,升序 + 截断会把
                // 新注入的行(最大 _id)永远藏在列表外(真机 ROUND-4 结论)。
                DebugCard(title = "参与者(共 $participantCount,显示最近 ${participants.size},新行在前)") {
                participants.forEach {
                    // 完整列(诊断参与者数据问题所需:号码三列 + 姓名 + contactId)。
                    Mono(
                        "#${it.id} sub=${it.subId} blocked=${it.blocked} " +
                            "norm=${it.normalized ?: "∅"} send=${it.send ?: "∅"} " +
                            "disp=${it.display ?: "∅"} name=${it.fullName ?: "∅"} " +
                            "contactId=${it.contactId ?: "∅"}",
                    )
                }
            } }
        }
    }
}

@Composable
private fun DebugCard(title: String, content: @Composable () -> Unit) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            content()
        }
    }
}

@Composable
private fun Mono(text: String) {
    Text(
        text = text,
        fontFamily = FontFamily.Monospace,
        style = MaterialTheme.typography.bodySmall,
    )
}

private fun stateName(status: Int?): String =
    status?.let { MessageState.fromLegacyValue(it)?.name ?: "未知($it)" } ?: "null"
