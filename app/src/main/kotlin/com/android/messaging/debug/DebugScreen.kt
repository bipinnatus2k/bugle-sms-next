package com.android.messaging.debug

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.bipinnatus.messaging.core.data.dao.DebugConversationRow
import dev.bipinnatus.messaging.core.data.dao.DebugDao
import dev.bipinnatus.messaging.core.data.dao.DebugMessageRow
import dev.bipinnatus.messaging.core.data.dao.DebugParticipantRow
import dev.bipinnatus.messaging.core.data.dao.DebugPendingRow
import dev.bipinnatus.messaging.core.data.dao.NotificationDao
import dev.bipinnatus.messaging.core.data.dao.NOTIFICATION_MAX_AGE_MS
import dev.bipinnatus.messaging.core.data.debug.RingLog
import dev.bipinnatus.messaging.core.data.receive.ReceiveSmsUseCaseResult
import dev.bipinnatus.messaging.core.domain.MessageState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState as rememberHScrollState

/** Compose 测试锚点(响应式导航两形态 / 导航项 / 页头 / 关键按钮 / 面板)。 */
object DebugScreenTags {
    const val NAV_BAR = "debug_nav_bottom_bar"
    const val NAV_RAIL = "debug_nav_rail"
    const val NAV_INJECT = "debug_nav_inject"
    const val NAV_INSPECT = "debug_nav_inspect"
    const val NAV_LOGS = "debug_nav_logs"
    const val PAGE_TITLE = "debug_page_title"
    const val PANEL_INJECT_ANALYZE = "debug_panel_inject_analyze"
    const val FORCE_ID_FIELD = "debug_force_id_field"
    const val INJECT_BUTTON = "debug_inject_button"
    const val FORCE_REQUEST_BUTTON = "debug_force_request_button"
}

private fun navTagOf(section: DebugSection): String = when (section) {
    DebugSection.INJECT -> DebugScreenTags.NAV_INJECT
    DebugSection.INSPECT -> DebugScreenTags.NAV_INSPECT
    DebugSection.LOGS -> DebugScreenTags.NAV_LOGS
}

/**
 * D1 调试屏(重设计版,原型定稿):
 * - 标题栏内嵌状态指标(在途/未读/失败第二行常驻);
 * - 响应式分区导航:窄竖屏 NavigationBar(底栏),横屏/大屏 NavigationRail(侧栏),同一状态驱动;
 * - 滚动页签定页 + Pager 一次一页(分析预览/注入短信/强制状态/在途队列/通知面/三表/环形日志/环境/同步);
 * - 每页操作条置顶(页头下、列表/表单上方);
 * - ⓘ 说明 = Tooltip(非模态,无关闭钮,点外/Esc/再点关闭);
 * - 强制写入走二次确认弹层(确认前不落库)。
 * 数据缝与旧版一致(DebugDao/NotificationDao/ReceiveSmsUseCase/RingLog),不新增旁路。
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
    analyzePreview: suspend (body: String) -> String = { "" },
    runUpdateErrors: suspend () -> Unit = {},
    onBack: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val navState = remember { mutableStateOf(DebugNavState.initial()) }
    val forceId = remember { mutableStateOf("") }
    val forceOption = remember { mutableStateOf(DebugForceOptions.default) }
    val confirmOpen = remember { mutableStateOf(false) }
    val infoOpenKey = remember { mutableStateOf<DebugInfoKey?>(null) }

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
    var sender by remember { mutableStateOf("+8613800138000") }
    var body by remember { mutableStateOf("D1 调试注入的测试短信") }
    var subIdText by remember { mutableStateOf("-1") }
    var previewText by remember { mutableStateOf("【双11】全场五折促销，回T退订") }

    fun refresh() {
        scope.launch {
            withContext(Dispatchers.IO) {
                pending = debugDao.pendingMessages()
                unreadCount = notificationDao.unreadMessages(
                    System.currentTimeMillis() - NOTIFICATION_MAX_AGE_MS,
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

    LaunchedEffect(Unit) { refresh() }

    fun bringToForce(id: Long) {
        navState.value = navState.value.goTo(DebugSection.INJECT, DebugPage.FORCE_STATUS)
        forceId.value = id.toString()
    }

    // ---- 响应式导航模式(宽度断点;容器宽度即窗口宽,调试页全屏) ----
    val navMode = DebugNav.navModeForWidth(
        LocalConfiguration.current.screenWidthDp.toFloat(),
    )

    Column(modifier = Modifier.fillMaxSize()) {
        DebugTopBar(
            pendingCount = pending.size,
            unreadCount = unreadCount,
            failedCount = failedCount,
            onBack = onBack,
            onRefresh = { refresh() },
        )

        Row(modifier = Modifier.fillMaxSize().weight(1f)) {
            if (navMode == DebugNavMode.RAIL) {
                DebugNavRail(
                    selected = navState.value.section,
                    onSelect = { navState.value = navState.value.goTo(it, null) },
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                DebugPageTabs(
                    section = navState.value.section,
                    page = navState.value.page,
                    onPageSelect = { navState.value = navState.value.goTo(navState.value.section, it) },
                )
                DebugPager(
                    navState = navState.value,
                    pending = pending,
                    conversations = conversations,
                    messages = messages,
                    participants = participants,
                    participantCount = participantCount,
                    env = env,
                    sync = sync,
                    notifs = notifs,
                    ringDump = ringDump,
                    sender = sender, onSenderChange = { sender = it },
                    body = body, onBodyChange = { body = it },
                    subIdText = subIdText, onSubIdChange = { subIdText = it },
                    previewText = previewText, onPreviewTextChange = { previewText = it },
                    previewResult = previewResult,
                    onAnalyze = {
                        scope.launch {
                            previewResult = withContext(Dispatchers.IO) { analyzePreview(previewText) }
                        }
                    },
                    lastResult = lastResult,
                    onInject = {
                        scope.launch {
                            val result = withContext(Dispatchers.IO) {
                                receiveSms(sender, body, subIdText.toIntOrNull() ?: -1)
                            }
                            lastResult = "conv=${result.conversationId} msg=${result.messageId} " +
                                "inserted=${result.inserted} spam=${result.spamVerdict}"
                            refresh()
                        }
                    },
                    forceId = forceId.value, onForceIdChange = { forceId.value = it },
                    forceOption = forceOption.value, onForceOptionChange = { forceOption.value = it },
                    onForceRequest = { confirmOpen.value = true },
                    infoOpenKey = infoOpenKey.value,
                    onInfoOpen = { infoOpenKey.value = it },
                    onInfoDismiss = { infoOpenKey.value = null },
                    onPendingRowClick = { bringToForce(it) },
                    onNotifyCheck = {
                        scope.launch {
                            withContext(Dispatchers.IO) { runUpdateErrors() }
                            notifs = activeNotifications()
                        }
                    },
                    onClearRing = { RingLog.clear(); refresh() },
                )
            }
        }

        if (navMode == DebugNavMode.BOTTOM_BAR) {
            DebugNavBar(
                selected = navState.value.section,
                onSelect = { navState.value = navState.value.goTo(it, null) },
            )
        }
    }

    if (confirmOpen.value) {
        AlertDialog(
            onDismissRequest = { confirmOpen.value = false },
            title = { Text("确认强制改写状态？") },
            text = {
                Text(
                    "将把消息 #${forceId.value.ifEmpty { "?" }} 的状态改写为 " +
                        "${forceOption.value.labelZh}（${forceOption.value.state.name} = " +
                        "${forceOption.value.state.legacyValue}）。${forceOption.value.effect} " +
                        "此操作直写数据库，确认后立即生效。",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmOpen.value = false
                    val id = forceId.value.toLongOrNull()
                    if (id != null) {
                        scope.launch {
                            withContext(Dispatchers.IO) {
                                debugDao.forceMessageStatus(id, forceOption.value.state.legacyValue)
                            }
                            refresh()
                        }
                    }
                }) { Text("强制写入") }
            },
            dismissButton = {
                TextButton(onClick = { confirmOpen.value = false }) { Text("取消") }
            },
        )
    }
}

/** 标题栏:返回/标题/刷新 + 第二行状态指标(原型定稿:并入标题栏)。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DebugTopBar(
    pendingCount: Int,
    unreadCount: Int,
    failedCount: Int,
    onBack: () -> Unit,
    onRefresh: () -> Unit,
) {
    TopAppBar(
        title = {
            Column {
                Text("调试工具", style = MaterialTheme.typography.titleLarge)
                Row(
                    modifier = Modifier.padding(top = 2.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    DebugMetric("在途", pendingCount.toString(), bad = false)
                    DebugMetric("未读", unreadCount.toString(), bad = unreadCount > 0)
                    DebugMetric("失败待处理", failedCount.toString(), bad = failedCount > 0)
                }
            }
        },
        navigationIcon = {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回设置")
            }
        },
        actions = {
            IconButton(onClick = onRefresh) {
                Icon(Icons.Default.Refresh, contentDescription = "刷新全部数据")
            }
        },
        colors = TopAppBarDefaults.topAppBarColors(
            containerColor = MaterialTheme.colorScheme.surface,
        ),
    )
}

@Composable
private fun DebugMetric(label: String, value: String, bad: Boolean) {
    val bg = if (bad) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.surfaceVariant
    val fg = if (bad) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onSurfaceVariant
    Text(
        text = "$label $value",
        style = MaterialTheme.typography.labelMedium,
        color = fg,
        modifier = Modifier
            .background(bg, RoundedCornerShape(6.dp))
            .padding(horizontal = 6.dp, vertical = 2.dp),
    )
}

/** 分区导航(底栏形态,窄竖屏)。 */
@Composable
private fun DebugNavBar(
    selected: DebugSection,
    onSelect: (DebugSection) -> Unit,
) {
    NavigationBar(modifier = Modifier.testTag(DebugScreenTags.NAV_BAR)) {
        DebugSection.entries.forEach { section ->
            NavigationBarItem(
                selected = section == selected,
                onClick = { onSelect(section) },
                icon = { Icon(DebugNavIcon.of(section), contentDescription = null) },
                label = { Text(section.label) },
                modifier = Modifier.testTag(navTagOf(section)),
            )
        }
    }
}

/** 分区导航(侧栏形态,横屏/大屏)。 */
@Composable
private fun DebugNavRail(
    selected: DebugSection,
    onSelect: (DebugSection) -> Unit,
) {
    NavigationRail(modifier = Modifier.testTag(DebugScreenTags.NAV_RAIL)) {
        DebugSection.entries.forEach { section ->
            NavigationRailItem(
                selected = section == selected,
                onClick = { onSelect(section) },
                icon = { Icon(DebugNavIcon.of(section), contentDescription = null) },
                label = { Text(section.label) },
                modifier = Modifier.testTag(navTagOf(section)),
            )
        }
    }
}

private object DebugNavIcon {
    @Composable
    fun of(section: DebugSection) = when (section) {
        DebugSection.INJECT -> Icons.Default.Add
        DebugSection.INSPECT -> Icons.Default.Notifications
        DebugSection.LOGS -> Icons.Default.Bolt
    }
}

/** 滚动页签:当前区内的页,选中态驱动 Pager。 */
@Composable
private fun DebugPageTabs(
    section: DebugSection,
    page: DebugPage,
    onPageSelect: (DebugPage) -> Unit,
) {
    val pages = DebugNav.pagesOf(section)
    val selectedIndex = pages.indexOf(page).coerceAtLeast(0)
    ScrollableTabRow(
        selectedTabIndex = selectedIndex,
        edgePadding = 16.dp,
    ) {
        pages.forEach { candidate ->
            Tab(
                selected = candidate == page,
                onClick = { onPageSelect(candidate) },
                text = { Text(candidate.label) },
            )
        }
    }
}

/** Pager(一页一面板;一次只渲染当前页)。 */
@Composable
private fun DebugPager(
    navState: DebugNavState,
    pending: List<DebugPendingRow>,
    conversations: List<DebugConversationRow>,
    messages: List<DebugMessageRow>,
    participants: List<DebugParticipantRow>,
    participantCount: Int,
    env: String,
    sync: String,
    notifs: String,
    ringDump: String,
    sender: String, onSenderChange: (String) -> Unit,
    body: String, onBodyChange: (String) -> Unit,
    subIdText: String, onSubIdChange: (String) -> Unit,
    previewText: String, onPreviewTextChange: (String) -> Unit,
    previewResult: String,
    onAnalyze: () -> Unit,
    lastResult: String,
    onInject: () -> Unit,
    forceId: String, onForceIdChange: (String) -> Unit,
    forceOption: DebugForceOptions.Option, onForceOptionChange: (DebugForceOptions.Option) -> Unit,
    onForceRequest: () -> Unit,
    infoOpenKey: DebugInfoKey?,
    onInfoOpen: (DebugInfoKey?) -> Unit,
    onInfoDismiss: () -> Unit,
    onPendingRowClick: (Long) -> Unit,
    onNotifyCheck: () -> Unit,
    onClearRing: () -> Unit,
) {
    when (navState.page) {
        DebugPage.ANALYZE -> DebugPanelScaffold(
            tag = DebugScreenTags.PANEL_INJECT_ANALYZE,
            page = DebugPage.ANALYZE,
            infoOpenKey = infoOpenKey,
            onInfoOpen = onInfoOpen,
            onInfoDismiss = onInfoDismiss,
            actions = {
                Button(onClick = onAnalyze) { Text("分析") }
            },
        ) {
            OutlinedTextField(
                value = previewText,
                onValueChange = onPreviewTextChange,
                label = { Text("待分析正文") },
                modifier = Modifier.fillMaxWidth(),
            )
            if (previewResult.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                MonoBlock(previewResult)
            }
        }

        DebugPage.INJECT_SMS -> DebugPanelScaffold(
            page = DebugPage.INJECT_SMS,
            infoOpenKey = infoOpenKey,
            onInfoOpen = onInfoOpen,
            onInfoDismiss = onInfoDismiss,
            actions = {
                Button(
                    onClick = onInject,
                    modifier = Modifier.testTag(DebugScreenTags.INJECT_BUTTON),
                ) { Text("注入") }
            },
        ) {
            OutlinedTextField(
                value = sender, onValueChange = onSenderChange,
                label = { Text("发件人") }, singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = body, onValueChange = onBodyChange,
                label = { Text("正文") },
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = subIdText, onValueChange = onSubIdChange,
                label = { Text("订阅 subId(-1 = 默认卡)") }, singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            if (lastResult.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                MonoBlock(lastResult)
            }
        }

        DebugPage.FORCE_STATUS -> DebugPanelScaffold(
            page = DebugPage.FORCE_STATUS,
            infoOpenKey = infoOpenKey,
            onInfoOpen = onInfoOpen,
            onInfoDismiss = onInfoDismiss,
            actions = {
                Button(
                    onClick = onForceRequest,
                    modifier = Modifier.testTag(DebugScreenTags.FORCE_REQUEST_BUTTON),
                ) { Text("强制写入…") }
            },
        ) {
            OutlinedTextField(
                value = forceId, onValueChange = onForceIdChange,
                label = { Text("消息 ID") }, singleLine = true,
                modifier = Modifier.fillMaxWidth().testTag(DebugScreenTags.FORCE_ID_FIELD),
            )
            Spacer(Modifier.height(8.dp))
            ForceOptionChips(forceOption, onForceOptionChange)
        }

        DebugPage.PENDING_QUEUE -> DebugPanelScaffold(
            page = DebugPage.PENDING_QUEUE,
            infoOpenKey = infoOpenKey,
            onInfoOpen = onInfoOpen,
            onInfoDismiss = onInfoDismiss,
            countLabel = "${pending.size} 条",
            actions = {},
        ) {
            if (pending.isEmpty()) {
                Text("(空)队列已空,这是正常态。", style = MaterialTheme.typography.bodySmall)
            } else {
                Column(modifier = Modifier.fillMaxWidth()) {
                    pending.forEach { row ->
                        PendingRow(row, onClick = { onPendingRowClick(row.id) })
                    }
                }
            }
        }

        DebugPage.NOTIFICATIONS -> DebugPanelScaffold(
            page = DebugPage.NOTIFICATIONS,
            infoOpenKey = infoOpenKey,
            onInfoOpen = onInfoOpen,
            onInfoDismiss = onInfoDismiss,
            actions = {
                OutlinedButton(onClick = onNotifyCheck) { Text("重新检查失败通知") }
            },
        ) {
            MonoBlock(notifs.ifEmpty { "(无活动通知)" })
        }

        DebugPage.CONVERSATIONS -> DebugPanelScaffold(
            page = DebugPage.CONVERSATIONS,
            infoOpenKey = infoOpenKey,
            onInfoOpen = onInfoOpen,
            onInfoDismiss = onInfoDismiss,
            countLabel = conversations.size.toString(),
            copyText = {
                conversations.map { c ->
                    "#${c.id} [${c.archiveStatus ?: 0}] ${c.name ?: "?"} | ${c.snippetText ?: ""}"
                }.joinToString("\n")
            },
        ) {
            DataTable(conversations.map { c ->
                "#${c.id} [${c.archiveStatus ?: 0}] ${c.name ?: "?"} | ${c.snippetText ?: ""}"
            })
        }

        DebugPage.MESSAGES -> DebugPanelScaffold(
            page = DebugPage.MESSAGES,
            infoOpenKey = infoOpenKey,
            onInfoOpen = onInfoOpen,
            onInfoDismiss = onInfoDismiss,
            countLabel = messages.size.toString(),
            copyText = {
                messages.map { m ->
                    "#${m.id} conv=${m.conversationId} ts=${formatTs(m.receivedTimestamp)} " +
                        "${stateName(m.status)} seen=${m.seen} read=${m.read} uri=${m.smsUri ?: "-"}"
                }.joinToString("\n")
            },
        ) {
            DataTable(messages.map { m ->
                "#${m.id} conv=${m.conversationId} ts=${formatTs(m.receivedTimestamp)} " +
                    "${stateName(m.status)} seen=${m.seen} read=${m.read} uri=${m.smsUri ?: "-"}"
            })
        }

        DebugPage.PARTICIPANTS -> DebugPanelScaffold(
            page = DebugPage.PARTICIPANTS,
            infoOpenKey = infoOpenKey,
            onInfoOpen = onInfoOpen,
            onInfoDismiss = onInfoDismiss,
            countLabel = "共 $participantCount · 示 ${participants.size}",
            copyText = {
                participants.map { p ->
                    "#${p.id} sub=${p.subId} blocked=${p.blocked} norm=${p.normalized ?: "∅"} " +
                        "send=${p.send ?: "∅"} disp=${p.display ?: "∅"} name=${p.fullName ?: "∅"} " +
                        "contactId=${p.contactId ?: "∅"}"
                }.joinToString("\n")
            },
        ) {
            DataTable(participants.map { p ->
                "#${p.id} sub=${p.subId} blocked=${p.blocked} norm=${p.normalized ?: "∅"} " +
                    "send=${p.send ?: "∅"} disp=${p.display ?: "∅"} name=${p.fullName ?: "∅"} " +
                    "contactId=${p.contactId ?: "∅"}"
            })
        }

        DebugPage.RING_LOG -> DebugPanelScaffold(
            page = DebugPage.RING_LOG,
            infoOpenKey = infoOpenKey,
            onInfoOpen = onInfoOpen,
            onInfoDismiss = onInfoDismiss,
            copyText = { ringDump },
            actions = {
                OutlinedButton(onClick = onClearRing) { Text("清空") }
            },
        ) {
            MonoBlock(ringDump.ifEmpty { "(空)" })
        }

        DebugPage.ENVIRONMENT -> DebugPanelScaffold(
            page = DebugPage.ENVIRONMENT,
            infoOpenKey = infoOpenKey,
            onInfoOpen = onInfoOpen,
            onInfoDismiss = onInfoDismiss,
            copyText = { env },
        ) {
            MonoBlock(env)
        }

        DebugPage.SYNC_STATUS -> DebugPanelScaffold(
            page = DebugPage.SYNC_STATUS,
            infoOpenKey = infoOpenKey,
            onInfoOpen = onInfoOpen,
            onInfoDismiss = onInfoDismiss,
            copyText = { sync },
        ) {
            MonoBlock(sync)
        }
    }
}

/** 面板骨架:页头(长名+计数+可选 ⓘ)+置顶操作条(真复制)+内容区;ⓘ 开启时叠加 Tooltip。 */
@Composable
private fun DebugPanelScaffold(
    page: DebugPage,
    infoOpenKey: DebugInfoKey?,
    onInfoOpen: (DebugInfoKey?) -> Unit,
    onInfoDismiss: () -> Unit,
    actions: @Composable () -> Unit = {},
    countLabel: String? = null,
    tag: String? = null,
    copyText: (() -> String)? = null,
    content: @Composable () -> Unit,
) {
    val clipboard = LocalClipboardManager.current
    val infoKey = DebugInfoKey.forPage(page)
    val showInfo = infoKey != null && infoOpenKey == infoKey
    val rootModifier = if (tag != null) Modifier.fillMaxSize().testTag(tag) else Modifier.fillMaxSize()

    Box(modifier = rootModifier) {
        Column(modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    page.headerTitle,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f).testTag(DebugScreenTags.PAGE_TITLE),
                )
                if (countLabel != null) {
                    Text(countLabel, style = MaterialTheme.typography.labelMedium)
                }
                if (infoKey != null) {
                    IconButton(
                        onClick = {
                            if (showInfo) onInfoDismiss() else onInfoOpen(infoKey)
                        },
                    ) {
                        Icon(Icons.Default.Info, contentDescription = "${page.label}说明")
                    }
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                actions()
                if (copyText != null) {
                    OutlinedButton(onClick = { clipboard.setText(AnnotatedString(copyText())) }) {
                        Text(if (page in TABLE_PAGES) "复制本表" else "复制本页")
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
            Column(modifier = Modifier.padding(horizontal = 16.dp)) {
                content()
            }
            Spacer(Modifier.height(20.dp))
        }

        if (showInfo) {
            // 点外关闭捕获层(非模态:外部任何点击即 dismiss,浮层内点击不受影响)。
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .pointerInput(infoKey) { detectTapGestures { onInfoDismiss() } },
            )
            DebugInfoTooltip(infoKey = infoKey, modifier = Modifier.align(Alignment.TopEnd))
        }
    }
}

private val TABLE_PAGES = setOf(DebugPage.CONVERSATIONS, DebugPage.MESSAGES, DebugPage.PARTICIPANTS)

/** ⓘ Tooltip:非模态深色浮层,无关闭钮(原型定稿);定位 = 内容区右上。 */
@Composable
private fun DebugInfoTooltip(infoKey: DebugInfoKey, modifier: Modifier = Modifier) {
    Card(
        modifier = modifier.padding(horizontal = 12.dp, vertical = 8.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.inverseSurface),
    ) {
        Column(modifier = Modifier.padding(12.dp).width(280.dp)) {
            Text(
                infoKey.title,
                color = MaterialTheme.colorScheme.inverseOnSurface,
                style = MaterialTheme.typography.titleSmall,
            )
            Spacer(Modifier.height(6.dp))
            infoKey.paragraphs.forEach { paragraph ->
                Text(
                    paragraph,
                    color = MaterialTheme.colorScheme.inverseOnSurface.copy(alpha = 0.85f),
                    style = MaterialTheme.typography.bodySmall,
                )
                Spacer(Modifier.height(4.dp))
            }
        }
    }
}

/** 强制状态档位选择(完整标签胶囊;点选即选)。 */
@Composable
private fun ForceOptionChips(
    selected: DebugForceOptions.Option,
    onSelect: (DebugForceOptions.Option) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        DebugForceOptions.all.forEach { option ->
            val isSel = option == selected
            val bg = if (isSel) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surface
            val fg = if (isSel) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurface
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(bg, RoundedCornerShape(18.dp))
                    .clickable { onSelect(option) }
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "${option.labelZh} · ${option.state.name} · ${option.state.legacyValue}",
                    style = MaterialTheme.typography.bodySmall,
                    color = fg,
                )
            }
        }
    }
}

@Composable
private fun PendingRow(row: DebugPendingRow, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("#${row.id}", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.width(10.dp))
        Text("会话 #${row.conversationId}", style = MaterialTheme.typography.bodySmall)
        Spacer(Modifier.width(10.dp))
        Text("${stateName(row.status)} retry@${row.retryStart ?: "—"}", style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun DataTable(lines: List<String>) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        lines.forEach { line -> MonoBlock(line) }
    }
}

@Composable
private fun MonoBlock(text: String) {
    Text(
        text,
        fontFamily = FontFamily.Monospace,
        style = MaterialTheme.typography.bodySmall,
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(8.dp))
            .padding(10.dp),
    )
}

private fun formatTs(millis: Long?): String =
    java.text.SimpleDateFormat("MM-dd HH:mm:ss", java.util.Locale.US)
        .format(java.util.Date(millis ?: 0L))

private fun stateName(status: Int?): String =
    status?.let { MessageState.fromLegacyValue(it)?.name ?: "未知($it)" } ?: "null"
