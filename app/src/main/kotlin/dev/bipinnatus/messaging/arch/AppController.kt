package dev.bipinnatus.messaging.arch

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import dev.bipinnatus.messaging.arch.data.dataset.DatasetGenerator
import dev.bipinnatus.messaging.arch.data.dataset.DatasetPreset
import dev.bipinnatus.messaging.arch.data.dataset.DatasetStats
import dev.bipinnatus.messaging.arch.data.scenario.PackReplay
import dev.bipinnatus.messaging.arch.data.scenario.ReproPack
import dev.bipinnatus.messaging.arch.data.scenario.ScenarioCatalog
import dev.bipinnatus.messaging.arch.data.scenario.ScenarioDefinition
import dev.bipinnatus.messaging.arch.data.scenario.ScenarioResult
import dev.bipinnatus.messaging.arch.data.scenario.ScenarioRunner
import dev.bipinnatus.messaging.arch.data.store.IncomingSms
import dev.bipinnatus.messaging.arch.data.store.LedgerDiagRow
import dev.bipinnatus.messaging.arch.data.store.OutboxDiagRow
import dev.bipinnatus.messaging.arch.data.system.SystemIngress
import dev.bipinnatus.messaging.arch.model.ClassZeroEvent
import dev.bipinnatus.messaging.arch.model.ClassZeroMessage
import dev.bipinnatus.messaging.arch.model.MessageProtocol
import dev.bipinnatus.messaging.arch.model.MessageState
import dev.bipinnatus.messaging.arch.model.LockState
import dev.bipinnatus.messaging.arch.model.Message
import dev.bipinnatus.messaging.arch.model.PlatformSnapshot
import dev.bipinnatus.messaging.arch.model.SimIdentity
import dev.bipinnatus.messaging.arch.model.SmsRole
import dev.bipinnatus.messaging.arch.model.UserRole
import dev.bipinnatus.messaging.arch.model.canMutateMessages
import dev.bipinnatus.messaging.arch.platform.ActiveNotificationInfo
import dev.bipinnatus.messaging.arch.platform.AppPermissions
import dev.bipinnatus.messaging.arch.platform.NotificationDebugEvent
import dev.bipinnatus.messaging.arch.selfcheck.ChecklistEntry
import dev.bipinnatus.messaging.arch.selfcheck.DeviceChecklist
import dev.bipinnatus.messaging.arch.selfcheck.SelfCheckResult
import dev.bipinnatus.messaging.arch.selfcheck.SelfChecks
import dev.bipinnatus.messaging.arch.ui.StatusText
import java.io.File
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class UiState(
    val conversations: List<dev.bipinnatus.messaging.arch.model.Conversation> = emptyList(),
    val selectedId: Long? = null,
    val messages: List<dev.bipinnatus.messaging.arch.model.Message> = emptyList(),
    val snapshot: PlatformSnapshot = PlatformSnapshot(),
    val outbox: List<OutboxDiagRow> = emptyList(),
    val ledger: List<LedgerDiagRow> = emptyList(),
    val log: List<String> = emptyList(),
    val selfChecks: List<SelfCheckResult> = emptyList(),
    val transportMode: TransportMode = TransportMode.SUCCESS,
    val sendCount: Int = 0,
    val clockNow: Long = 0L,
    val spoolCount: Int = 0,
    val triggerDelay: Long? = null,
    val triggerCount: Int = 0,
    val gatewayFail: Boolean = false,
    val notificationPermissionGranted: Boolean = false,
    val notificationsAvailable: Boolean = false,
    val conversationLimit: Int = 50,
    // ---- human-facing test layers ----
    val scenarios: List<ScenarioDefinition> = ScenarioCatalog.all(),
    val scenarioResults: Map<String, ScenarioResult> = emptyMap(),
    val selectedScenarioId: String? = null,
    val runningScenarioId: String? = null,
    val packReplay: PackReplay? = null,
    val packStatus: String? = null,
    val datasetStats: DatasetStats? = null,
    val datasetBusy: Boolean = false,
    val datasetSeed: String = "42",
    val checklist: Map<String, ChecklistEntry> = DeviceChecklist.initialEntries(),
    val searchQuery: String = "",
    val searchResults: List<Message> = emptyList(),
    // ---- lab / realistic entries ----
    val selectedTab: Int = 0,
    val lastAction: String? = null,
    val classZeroVisible: ClassZeroMessage? = null,
    val classZeroQueued: Int = 0,
    val classZeroAutoSaveAt: Long? = null,
    val mmsTransportMode: MmsTransportMode = MmsTransportMode.SUCCESS,
    val notificationEvents: List<NotificationDebugEvent> = emptyList(),
    val activeNotifications: List<ActiveNotificationInfo> = emptyList(),
    val notificationChannelReport: String = "",
)

/** Screen-facing orchestration: every action calls the same use cases as the unit tests. */
class AppController(private val graph: AppGraph) {

    private val _state = MutableStateFlow(
        UiState(snapshot = graph.snapshot, clockNow = graph.clock.nowMillis()),
    )
    val state: StateFlow<UiState> = _state.asStateFlow()

    private val logLines = ArrayDeque<String>()
    private val scenarioRunner = ScenarioRunner(graph.appContext)
    private val checklistFile: File get() = File(graph.appContext.filesDir, "device-checklist.json")
    private var tickerJob: Job? = null
    private val classZeroLock = Any()
    private var classZeroIdCounter = 0L
    private var lastHadPendingWork = false

    fun start() = runAsync {
        loadChecklist()
        // A real process start reconciles persisted outbox/Downloads/notifications.
        graph.engine.reconcile()
        graph.mmsEngine.reconcile()
        graph.publisher.reconcile(graph.snapshot)
        startTicker()
    }

    private fun startTicker() {
        if (tickerJob?.isActive == true) return
        tickerJob = graph.scope.launch {
            while (isActive) {
                delay(1_000)
                try {
                    tickInternal()
                } catch (t: Throwable) {
                    addLog("TICK ERROR ${t.javaClass.simpleName}: ${t.message}")
                }
            }
        }
    }

    /** Wall-clock driven background simulation: retry/backoff, MMS retry, Class 0 auto-save. */
    private suspend fun tickInternal() {
        val now = graph.clock.nowMillis()
        var changed = false
        val pendingSends = graph.db.outboxDao().pendingRows().isNotEmpty()
        val pendingDownloads = graph.db.outboxDao().pendingDownloadSubIds().isNotEmpty()
        val classZeroVisible = synchronized(classZeroLock) { graph.classZero.visible != null }
        val hasPending = pendingSends || pendingDownloads
        if (pendingSends || pendingDownloads) {
            graph.engine.reconcile()
            graph.mmsEngine.reconcile()
            graph.publisher.reconcile(graph.snapshot)
            changed = true
        }
        val events = synchronized(classZeroLock) { graph.classZero.tick(now) }
        if (events.isNotEmpty()) {
            handleClassZeroEvents(events)
            changed = true
        }
        if (changed || hasPending || lastHadPendingWork || classZeroVisible) {
            refreshInternal()
        } else {
            _state.update { it.copy(clockNow = now) }
        }
        lastHadPendingWork = hasPending || classZeroVisible
    }

    fun selectTab(index: Int) {
        _state.update { it.copy(selectedTab = index) }
    }

    fun handleNotificationIntent(intent: Intent?) {
        if (intent?.action != MainActivity.ACTION_OPEN_CONVERSATION) return
        val conversationId = intent.getLongExtra(MainActivity.EXTRA_CONVERSATION_ID, -1L)
        if (conversationId >= 0L) openConversationFromNotification(conversationId)
    }

    fun openConversationFromNotification(conversationId: Long) = runAsync {
        val changed = graph.store.markConversationRead(conversationId)
        graph.publisher.reconcile(graph.snapshot)
        _state.update {
            it.copy(selectedTab = 2, selectedId = conversationId, lastAction = "从通知进入会话 #$conversationId（已读 $changed 条）")
        }
        addLog("notification open conversation=$conversationId read=$changed")
    }

    fun quickReplyFromNotification(conversationId: Long, text: String, onDone: () -> Unit = {}) {
        runAsync(onDone) {
            val body = text.trim()
            if (body.isEmpty()) return@runAsync
            val sim = graph.snapshot.activeSims.firstOrNull() ?: AppGraph.SIM_A
            val result = graph.quickReply.reply(
                conversationId = conversationId,
                body = body,
                subId = sim.subId,
                simId = sim.simId,
                snapshot = graph.snapshot,
            )
            addLog("quick reply conv=$conversationId -> $result")
            when (result) {
                is dev.bipinnatus.messaging.arch.data.system.QuickReplyUseCase.ReplyResult.Queued -> {
                    graph.store.markConversationRead(conversationId)
                    graph.engine.reconcile()
                    graph.publisher.reconcile(graph.snapshot)
                    _state.update { it.copy(lastAction = "通知快捷回复已排队：#${result.messageId}") }
                }
                else -> _state.update {
                    it.copy(
                        lastAction = "快捷回复被拒绝：" +
                            (StatusText.waitHint(graph.snapshot) ?: "当前角色/权限不允许发送"),
                    )
                }
            }
        }
    }

    fun markConversationReadFromNotification(conversationId: Long, onDone: () -> Unit = {}) {
        runAsync(onDone) {
            val changed = graph.store.markConversationRead(conversationId)
            graph.publisher.reconcile(graph.snapshot)
            addLog("notification mark read conv=$conversationId rows=$changed")
        }
    }

    internal fun runAsync(onDone: (() -> Unit)? = null, block: suspend () -> Unit) {
        graph.scope.launch {
            try {
                block()
            } catch (t: Throwable) {
                addLog("ERROR ${t.javaClass.simpleName}: ${t.message}")
            }
            try {
                refreshInternal()
            } catch (t: Throwable) {
                addLog("REFRESH ERROR ${t.javaClass.simpleName}: ${t.message}")
            }
            onDone?.invoke()
        }
    }

    private fun addLog(line: String) {
        synchronized(logLines) {
            logLines.addLast(line)
            while (logLines.size > 100) logLines.removeFirst()
        }
    }

    fun selectConversation(id: Long) = runAsync {
        _state.update { it.copy(selectedId = id) }
        refreshInternal()
    }

    fun closeConversation() {
        _state.update { it.copy(selectedId = null, messages = emptyList()) }
    }

    fun seedDemo() = runAsync {
        val now = graph.clock.nowMillis()
        val seeds = listOf(
            IncomingSms(9001, "+8613800138000", "您的验证码是 8848，5分钟内有效", now - 120_000, AppGraph.SUB_ID, "content://sms/demo-1"),
            IncomingSms(9002, "+8613900139000", "晚上一起吃饭吗？", now - 60_000, AppGraph.SUB_ID, "content://sms/demo-2"),
            IncomingSms(9001, "+8613800138000", "第二条跟进消息", now - 30_000, AppGraph.SUB_ID, "content://sms/demo-3"),
        )
        for (seed in seeds) {
            graph.ingress.receive(seed, graph.snapshot)
        }
        graph.publisher.reconcile(graph.snapshot)
        addLog("seeded ${seeds.size} incoming messages")
    }

    fun simulateIncoming(body: String) = runAsync {
        if (body.isBlank()) return@runAsync
        deliverIncomingSms("+8613800138000", body)
    }

    private fun threadIdFor(sender: String): Long =
        700_000L + (sender.hashCode().toLong() and 0x0fff_ffffL)

    private suspend fun deliverIncomingSms(sender: String, body: String) {
        val now = graph.clock.nowMillis()
        val existing = graph.queries.conversationByTitle(sender)
        val threadId = existing?.threadId ?: threadIdFor(sender)
        val subId = graph.snapshot.activeSims.firstOrNull()?.subId ?: AppGraph.SUB_ID
        val incoming = IncomingSms(
            threadId = threadId,
            sender = sender,
            body = body,
            receivedAt = now,
            subId = subId,
            uri = "content://sms/live-${UUID.randomUUID()}",
        )
        val result = graph.ingress.receive(incoming, graph.snapshot)
        val outcome = when (result) {
            is SystemIngress.Result.Stored -> {
                _state.update { it.copy(selectedId = result.conversationId) }
                "已入库（会话 #${result.conversationId}，未读）"
            }
            SystemIngress.Result.Spooled -> "设备锁定：已暂存到 spool，解锁后导入"
            SystemIngress.Result.NotifyOnly -> "副用户模式：仅通知，不落库"
            SystemIngress.Result.Denied -> "被拒绝：缺少接收权限或不是默认短信应用"
        }
        _state.update { it.copy(lastAction = "模拟收到短信（$sender）：$outcome") }
        addLog("incoming sms $sender -> $result")
        graph.publisher.reconcile(graph.snapshot)
    }

    /** "New conversation" composer: pick recipient/SIM/type and optionally schedule after delay. */
    fun sendFromComposer(
        recipient: String,
        body: String,
        subId: Int,
        simId: String,
        protocol: MessageProtocol,
        delaySeconds: Int,
    ) = runAsync {
        val to = recipient.trim()
        val text = body.trim()
        if (to.isEmpty() || text.isEmpty()) {
            _state.update { it.copy(lastAction = "请填写收件人和短信内容") }
            return@runAsync
        }
        val snap = graph.snapshot
        if (!snap.canMutateMessages()) {
            val why = StatusText.waitHint(snap, protocol, subId, simId) ?: "当前状态不允许发送"
            _state.update { it.copy(lastAction = "已拒绝发送：$why") }
            addLog("composer rejected: $why")
            return@runAsync
        }
        val now = graph.clock.nowMillis()
        val conversationId = graph.store.openConversation(to, now)
        val delayMs = delaySeconds.coerceAtLeast(0) * 1000L
        val notBefore = if (delayMs > 0) now + delayMs else null
        val id = graph.store.createOutgoing(
            conversationId = conversationId,
            body = text,
            subId = subId,
            simId = simId,
            now = now,
            protocol = protocol,
            recipient = to,
            notBefore = notBefore,
        )
        if (id == null) {
            _state.update { it.copy(lastAction = "创建消息失败（会话不存在）") }
            return@runAsync
        }
        addLog("composer send #$id to=$to delay=${delaySeconds}s protocol=${protocol.name}")
        if (delayMs > 0) graph.trigger.pokeAfter(delayMs, subId)
        graph.engine.reconcile()
        graph.publisher.reconcile(graph.snapshot)
        val after = graph.queries.message(id)
        val waitHint = if (after?.state == dev.bipinnatus.messaging.arch.model.MessageState.OUTGOING_YET_TO_SEND) {
            StatusText.waitHint(graph.snapshot, protocol, subId, simId)
        } else {
            null
        }
        val prefix = when {
            waitHint != null -> "消息 #$id 保持待发送（等待：$waitHint）"
            delayMs > 0 -> "已创建定时消息 #$id 给 $to：约 ${delaySeconds} 秒后自动发送（${protocol.name}，SIM=$simId）"
            else -> "已创建消息 #$id 给 $to（${protocol.name}，SIM=$simId，传输模式=${graph.transport.mode.label}，当前状态=${after?.state?.name ?: "?"}）"
        }
        _state.update { it.copy(selectedId = conversationId, lastAction = prefix) }
    }

    /** Simulate an incoming SMS to an arbitrary sender, optionally after a delay. */
    fun simulateIncomingSms(sender: String, body: String, delaySeconds: Int) = runAsync {
        val from = sender.trim().ifEmpty { "+10086" }
        val text = body.trim()
        if (text.isEmpty()) {
            _state.update { it.copy(lastAction = "请填写短信内容") }
            return@runAsync
        }
        val delayMs = delaySeconds.coerceAtLeast(0) * 1000L
        if (delayMs > 0) {
            _state.update { it.copy(lastAction = "计划 $delaySeconds 秒后收到来自 $from 的短信") }
            addLog("scheduled incoming sms from=$from in ${delaySeconds}s")
            delay(delayMs)
        }
        deliverIncomingSms(from, text)
    }

    /** Simulate an incoming MMS placeholder (auto/manual download, expired), optionally delayed. */
    fun simulateIncomingMms(
        sender: String,
        body: String,
        autoDownload: Boolean,
        expired: Boolean,
        delaySeconds: Int = 0,
    ) = runAsync {
        val from = sender.trim().ifEmpty { "+10086" }
        val text = body.trim().ifEmpty { "彩信：图片/视频占位内容" }
        val delayMs = delaySeconds.coerceAtLeast(0) * 1000L
        if (delayMs > 0) {
            _state.update { it.copy(lastAction = "计划 $delaySeconds 秒后收到来自 $from 的彩信") }
            addLog("scheduled incoming mms from=$from in ${delaySeconds}s")
            delay(delayMs)
        }
        val now = graph.clock.nowMillis()
        val existing = graph.queries.conversationByTitle(from)
        val threadId = existing?.threadId ?: threadIdFor(from)
        val sim = graph.snapshot.activeSims.firstOrNull() ?: AppGraph.SIM_A
        val expiry = if (expired) now - 1_000L else now + 5L * 60L * 1000L
        val id = graph.store.createMmsPlaceholder(
            threadId = threadId,
            sender = from,
            text = text,
            receivedAt = now,
            subId = sim.subId,
            simId = sim.simId,
            mmsExpiry = expiry,
            autoDownload = autoDownload,
        )
        val message = graph.queries.message(id)
        _state.update {
            it.copy(
                selectedId = message?.conversationId ?: existing?.id ?: it.selectedId,
                lastAction = "已生成彩信占位 #$id（${if (expired) "已过期" else if (autoDownload) "自动下载" else "手动下载"}）",
            )
        }
        addLog("mms incoming #$id from=$from auto=$autoDownload expired=$expired")
        graph.mmsEngine.reconcile()
        graph.publisher.reconcile(graph.snapshot)
    }

    fun downloadMms(messageId: Long) = runAsync {
        val now = graph.clock.nowMillis()
        val changed = graph.db.outboxDao().requestManualDownload(messageId, now)
        if (changed == 0) {
            _state.update { it.copy(lastAction = "彩信 #$messageId 当前状态不可手动下载") }
            return@runAsync
        }
        _state.update { it.copy(lastAction = "开始下载彩信 #$messageId（模式：${graph.mmsTransport.mode.label}）") }
        addLog("manual mms download #$messageId")
        graph.mmsEngine.reconcile()
        graph.publisher.reconcile(graph.snapshot)
    }

    fun setMmsTransportMode(mode: MmsTransportMode) = runAsync {
        graph.mmsTransport.mode = mode
        _state.update { it.copy(lastAction = "彩信下载模式 → ${mode.label}") }
        addLog("mms transport mode -> $mode")
    }

    fun simulateDeliveryReport(messageId: Long, success: Boolean) = runAsync {
        val message = graph.queries.message(messageId)
        val uri = message?.smsMessageUri
        if (uri == null) {
            _state.update { it.copy(lastAction = "消息 #$messageId 没有可用的回执 URI") }
            return@runAsync
        }
        val outcome = graph.delivery.process(
            messageUri = uri,
            resultCode = if (success) 0 else 64,
            format = "3gpp",
            now = graph.clock.nowMillis(),
        )
        _state.update {
            it.copy(lastAction = "送达报告（${if (success) "成功" else "失败"}）→ $outcome（消息 #$messageId）")
        }
        addLog("delivery report #$messageId success=$success -> $outcome")
        graph.publisher.reconcile(graph.snapshot)
    }

    // ---- Class 0 (flash SMS) simulation ----------------------------------

    fun simulateClassZero(sender: String, body: String, delaySeconds: Int = 0) = runAsync {
        val from = sender.trim().ifEmpty { "+10086" }
        val text = body.trim()
        if (text.isEmpty()) {
            _state.update { it.copy(lastAction = "请填写 Class 0 闪信内容") }
            return@runAsync
        }
        val delayMs = delaySeconds.coerceAtLeast(0) * 1000L
        if (delayMs > 0) {
            _state.update { it.copy(lastAction = "计划 $delaySeconds 秒后收到来自 $from 的 Class 0 闪信") }
            delay(delayMs)
        }
        val now = graph.clock.nowMillis()
        val subId = graph.snapshot.activeSims.firstOrNull()?.subId ?: AppGraph.SUB_ID
        classZeroIdCounter++
        val message = ClassZeroMessage(
            id = classZeroIdCounter,
            sender = from,
            body = text,
            receivedAt = now,
            subId = subId,
            uri = "content://sms/class0-${UUID.randomUUID()}",
        )
        val events = synchronized(classZeroLock) { graph.classZero.enqueue(message, now) }
        handleClassZeroEvents(events)
        _state.update { it.copy(lastAction = "收到 Class 0 闪信（来自 $from）") }
        addLog("class0 incoming from=$from visible=${graph.classZero.visible?.id}")
    }

    fun saveClassZero() = runAsync {
        val current = synchronized(classZeroLock) { graph.classZero.visible }
        if (current == null) return@runAsync
        persistClassZero(current)
        val events = synchronized(classZeroLock) { graph.classZero.userSaved(graph.clock.nowMillis()) }
        handleClassZeroEvents(events)
        _state.update { it.copy(lastAction = "已保存 Class 0 闪信（来自 ${current.sender}）") }
        addLog("class0 saved #${current.id}")
    }

    fun discardClassZero() = runAsync {
        val current = synchronized(classZeroLock) { graph.classZero.visible }
        if (current == null) return@runAsync
        val events = synchronized(classZeroLock) { graph.classZero.discard(graph.clock.nowMillis()) }
        handleClassZeroEvents(events)
        _state.update { it.copy(lastAction = "已丢弃 Class 0 闪信（来自 ${current.sender}）") }
        addLog("class0 discarded #${current.id}")
    }

    private suspend fun handleClassZeroEvents(events: List<ClassZeroEvent>) {
        for (event in events) {
            when (event) {
                is ClassZeroEvent.Show -> addLog("class0 show #${event.message.id}")
                is ClassZeroEvent.AutoSaved -> {
                    persistClassZero(event.message)
                    addLog("class0 auto-saved #${event.message.id}")
                }
            }
        }
        _state.update {
            it.copy(
                classZeroVisible = graph.classZero.visible,
                classZeroQueued = graph.classZero.queued.size,
                classZeroAutoSaveAt = graph.classZero.autoSaveAt,
            )
        }
    }

    private suspend fun persistClassZero(message: ClassZeroMessage) {
        val existing = graph.queries.conversationByTitle(message.sender)
        val threadId = existing?.threadId ?: threadIdFor(message.sender)
        graph.store.ingestIncoming(
            IncomingSms(
                threadId = threadId,
                sender = message.sender,
                body = message.body,
                receivedAt = message.receivedAt,
                subId = message.subId,
                uri = message.uri,
                suppressAlert = true,
            ),
        )
        graph.publisher.reconcile(graph.snapshot)
    }

    fun sendMessage(text: String) = runAsync {
        if (text.isBlank()) return@runAsync
        val snap = graph.snapshot
        if (!snap.canMutateMessages()) {
            addLog("send blocked: role=${snap.userRole}/${snap.smsRole}")
            return@runAsync
        }
        val conversationId = _state.value.selectedId
        if (conversationId == null) {
            addLog("send: no conversation selected")
            return@runAsync
        }
        val sim = snap.activeSims.firstOrNull()
        if (sim == null) {
            addLog("send: no active SIM")
            return@runAsync
        }
        val conversation = graph.queries.conversation(conversationId)
        val id = graph.store.createOutgoing(
            conversationId = conversationId,
            body = text,
            subId = sim.subId,
            simId = sim.simId,
            now = graph.clock.nowMillis(),
            recipient = conversation?.title,
        )
        addLog("queued outgoing #$id")
        graph.engine.reconcile()
        graph.publisher.reconcile(graph.snapshot)
    }

    fun resendMessage(messageId: Long) = runAsync {
        val ok = graph.store.resend(messageId, graph.clock.nowMillis())
        addLog("resend #$messageId -> $ok")
        if (ok) {
            graph.engine.reconcile()
            graph.publisher.reconcile(graph.snapshot)
        }
    }

    fun markSelectedRead() = runAsync {
        val id = _state.value.selectedId ?: return@runAsync
        val changed = graph.store.markConversationRead(id)
        addLog("marked read conv=$id rows=$changed")
        graph.publisher.reconcile(graph.snapshot)
    }

    fun markSelectedSeen() = runAsync {
        val id = _state.value.selectedId ?: return@runAsync
        val changed = graph.store.markConversationSeen(id)
        addLog("marked seen conv=$id rows=$changed")
        graph.publisher.reconcile(graph.snapshot)
    }

    fun reconcileAll() = runAsync {
        graph.engine.reconcile()
        graph.mmsEngine.reconcile()
        graph.publisher.reconcile(graph.snapshot)
        addLog("reconciled queue+download+notifications")
    }

    fun advanceClock(ms: Long) = runAsync {
        graph.clock.advance(ms)
        addLog("clock +${ms}ms")
        val events = synchronized(classZeroLock) { graph.classZero.tick(graph.clock.nowMillis()) }
        if (events.isNotEmpty()) handleClassZeroEvents(events)
        graph.engine.reconcile()
        graph.mmsEngine.reconcile()
        graph.publisher.reconcile(graph.snapshot)
    }

    fun setSim(sim: SimIdentity?) = runAsync {
        graph.updateSnapshot { it.copy(activeSims = if (sim == null) emptyList() else listOf(sim)) }
        addLog("active sim -> ${sim?.simId ?: "none"}")
        graph.engine.reconcile()
        graph.mmsEngine.reconcile()
        graph.publisher.reconcile(graph.snapshot)
    }

    fun setDefaultSmsRole(role: SmsRole) = runAsync {
        graph.updateSnapshot { it.copy(smsRole = role) }
        addLog("smsRole -> $role")
        graph.engine.reconcile()
        graph.mmsEngine.reconcile()
        graph.publisher.reconcile(graph.snapshot)
    }

    fun setUserRole(role: UserRole) = runAsync {
        graph.updateSnapshot { it.copy(userRole = role) }
        addLog("userRole -> $role")
        graph.engine.reconcile()
        graph.mmsEngine.reconcile()
        graph.publisher.reconcile(graph.snapshot)
    }

    fun setLockState(lockState: LockState) = runAsync {
        graph.updateSnapshot { it.copy(lockState = lockState) }
        addLog("lockState -> $lockState")
        if (lockState == LockState.LOCKED) {
            _state.update {
                it.copy(lastAction = "设备未解锁（首次解锁前/Direct Boot）：新短信进 spool，发送/快捷回复被阻止")
            }
        } else {
            val imported = graph.ingress.reconcileUnlock(graph.snapshot)
            _state.update {
                it.copy(
                    lastAction = if (imported > 0) {
                        "已解锁：从 spool 导入 $imported 条短信（静默），待发消息继续发送"
                    } else {
                        "已解锁（首次解锁完成）：发送/通知恢复完整功能"
                    },
                )
            }
            addLog("unlock spool imported=$imported")
        }
        graph.engine.reconcile()
        graph.mmsEngine.reconcile()
        graph.publisher.reconcile(graph.snapshot)
    }

    fun setRadio(state: dev.bipinnatus.messaging.arch.model.RadioState) = runAsync {
        graph.updateSnapshot { it.copy(radioState = state) }
        _state.update {
            it.copy(
                lastAction = if (state == dev.bipinnatus.messaging.arch.model.RadioState.OFF) {
                    "飞行模式已开启（radio 关）：待发消息保持等待，不耗重试预算"
                } else {
                    "radio 已开启（正常信号）：恢复发送"
                },
            )
        }
        addLog("radio -> $state")
        graph.engine.reconcile()
        graph.mmsEngine.reconcile()
        graph.publisher.reconcile(graph.snapshot)
    }

    fun toggleRadio() = setRadio(
        if (graph.snapshot.radioState == dev.bipinnatus.messaging.arch.model.RadioState.ON) {
            dev.bipinnatus.messaging.arch.model.RadioState.OFF
        } else {
            dev.bipinnatus.messaging.arch.model.RadioState.ON
        },
    )

    fun setNetwork(state: dev.bipinnatus.messaging.arch.model.NetworkState) = runAsync {
        graph.updateSnapshot { it.copy(networkState = state) }
        _state.update {
            it.copy(
                lastAction = if (state == dev.bipinnatus.messaging.arch.model.NetworkState.DISCONNECTED) {
                    "网络已断开：彩信下载/发送保持等待"
                } else {
                    "网络已连接：恢复彩信下载/发送"
                },
            )
        }
        addLog("network -> $state")
        graph.engine.reconcile()
        graph.mmsEngine.reconcile()
        graph.publisher.reconcile(graph.snapshot)
    }

    fun toggleNetwork() = setNetwork(
        if (graph.snapshot.networkState == dev.bipinnatus.messaging.arch.model.NetworkState.CONNECTED) {
            dev.bipinnatus.messaging.arch.model.NetworkState.DISCONNECTED
        } else {
            dev.bipinnatus.messaging.arch.model.NetworkState.CONNECTED
        },
    )

    fun setTransportMode(mode: TransportMode) = runAsync {
        graph.transport.mode = mode
        _state.update { it.copy(lastAction = "短信传输模式 → ${mode.label}") }
        addLog("transport mode -> ${mode.label}")
    }

    fun setGatewayFail(fail: Boolean) = runAsync {
        graph.gateway.failUpdates = fail
        _state.update { it.copy(lastAction = "Telephony 状态回写失败 → $fail") }
        addLog("gateway failUpdates -> $fail")
    }

    fun setSmsSendPermission(granted: Boolean) = runAsync {
        graph.updateSnapshot { it.copy(permissions = it.permissions.copy(smsSend = granted)) }
        addLog("permission smsSend -> $granted")
        graph.engine.reconcile()
        graph.mmsEngine.reconcile()
        graph.publisher.reconcile(graph.snapshot)
    }

    fun setSmsReceivePermission(granted: Boolean) = runAsync {
        graph.updateSnapshot { it.copy(permissions = it.permissions.copy(smsReceive = granted)) }
        addLog("permission smsReceive -> $granted")
        graph.engine.reconcile()
        graph.mmsEngine.reconcile()
        graph.publisher.reconcile(graph.snapshot)
    }

    fun refreshPermissions() = runAsync { }

    fun openNotificationSettings() = runAsync {
        val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
            .putExtra(Settings.EXTRA_APP_PACKAGE, graph.appContext.packageName)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { graph.appContext.startActivity(intent) }
            .onFailure { addLog("cannot open notification settings: ${it.message}") }
    }

    fun simulateProcessKill() = runAsync {
        graph.recreateProcess()
        addLog("process killed -> new owner, same DB")
        graph.reconcileAllInternal()
    }

    fun simulateReboot() = runAsync {
        graph.updateSnapshot { it.copy(bootId = it.bootId + 1) }
        graph.sink.clearAllForSimulation()
        graph.recreateProcess()
        addLog("reboot simulated: bootId=${graph.snapshot.bootId}, shade cleared")
        graph.reconcileAllInternal()
    }

    fun dismissSelectedNotification() = runAsync {
        val id = _state.value.selectedId ?: return@runAsync
        graph.publisher.dismissConversation(id)
        graph.publisher.reconcile(graph.snapshot)
        addLog("dismissed notification conv=$id")
    }

    fun dismissFromNotification(conversationId: Long, onDone: () -> Unit) {
        runAsync(onDone) {
            graph.publisher.dismissConversation(conversationId)
            graph.publisher.reconcile(graph.snapshot)
            addLog("swipe-dismissed notification conv=$conversationId")
        }
    }

    fun syncProviderDemo() = runAsync {
        val now = graph.clock.nowMillis()
        graph.provider.add(7001, "+8613900139000", "provider import A", now - 2_000)
        graph.provider.add(7002, "+8613900139001", "provider import B", now - 1_000)
        graph.syncEngine.requestSync()
        val imported = graph.syncEngine.syncLoop()
        graph.publisher.reconcile(graph.snapshot)
        addLog("provider sync imported=$imported")
    }

    fun runSelfChecks() = runAsync {
        addLog("running self checks...")
        val results = SelfChecks.run(graph.appContext)
        _state.update { it.copy(selfChecks = results) }
        addLog("self checks done: ${results.count { it.passed }}/${results.size} passed")
    }

    // ---- human-facing test layers -----------------------------------------

    fun selectScenario(id: String?) {
        _state.update { it.copy(selectedScenarioId = id, packReplay = null) }
    }

    fun runScenario(id: String) = runAsync {
        val definition = ScenarioCatalog.byId(id) ?: return@runAsync
        _state.update { it.copy(selectedScenarioId = id, runningScenarioId = id, packReplay = null) }
        try {
            val result = scenarioRunner.run(definition)
            _state.update {
                it.copy(
                    scenarioResults = it.scenarioResults + (id to result),
                    runningScenarioId = null,
                )
            }
            addLog("scenario ${definition.id} -> ${if (result.passed) "PASS" else "FAIL"}")
        } finally {
            _state.update { it.copy(runningScenarioId = null) }
        }
    }

    private fun buildReproPackJson(scenarioId: String): String? {
        val result = _state.value.scenarioResults[scenarioId] ?: return null
        val base = ReproPack.fromResult(result)
        val pack = ReproPack(
            journal = base.journal,
            metadata = base.metadata + mapOf(
                "exportedAt" to graph.clock.nowMillis().toString(),
                "app" to "arch-validation",
            ),
        )
        return pack.toJson(includeCheckpoints = true)
    }

    fun exportReproPackUri(scenarioId: String, uri: Uri) = runAsync {
        val json = buildReproPackJson(scenarioId)
        if (json == null) {
            _state.update { it.copy(packStatus = "没有可导出的结果，请先运行场景") }
            return@runAsync
        }
        graph.appContext.contentResolver.openOutputStream(uri)?.bufferedWriter()?.use { it.write(json) }
            ?: error("无法打开导出文件")
        _state.update { it.copy(packStatus = "已导出复现包（${json.length} 字节）") }
        addLog("exported repro pack for $scenarioId (${json.length} bytes)")
    }

    fun importReproPackUri(uri: Uri) = runAsync {
        _state.update { it.copy(packStatus = "正在导入回放…") }
        val text = graph.appContext.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
        if (text == null) {
            _state.update { it.copy(packStatus = "无法读取导入文件") }
            return@runAsync
        }
        try {
            val replay = scenarioRunner.replayPack(text)
            _state.update {
                it.copy(
                    packReplay = replay,
                    packStatus = if (replay.ok) {
                        "回放通过：${replay.steps.size} 步状态 hash 全部一致"
                    } else {
                        "回放发现分叉：${replay.failures.joinToString("；")}"
                    },
                    selectedScenarioId = replay.metadata["scenarioId"] ?: it.selectedScenarioId,
                )
            }
            addLog("imported repro pack: ok=${replay.ok} steps=${replay.steps.size}")
        } catch (t: Throwable) {
            _state.update { it.copy(packStatus = "导入失败：${t.javaClass.simpleName}: ${t.message}") }
            addLog("import repro pack failed: ${t.message}")
        }
    }

    fun loadDataset(preset: DatasetPreset, seedText: String) = runAsync {
        val seed = seedText.trim().toIntOrNull() ?: 42
        _state.update { it.copy(datasetBusy = true, datasetSeed = seedText, packStatus = null) }
        try {
            val generator = DatasetGenerator(graph.db, graph.store, graph.clock.nowMillis())
            val stats = generator.generate(preset, seed)
            graph.sink.clearAllForSimulation()
            _state.update {
                it.copy(
                    datasetStats = stats,
                    datasetBusy = false,
                    selectedId = null,
                    conversationLimit = 50,
                    searchQuery = "",
                    searchResults = emptyList(),
                )
            }
            addLog(
                "dataset ${preset.name} seed=$seed conversations=${stats.conversations} " +
                    "messages=${stats.messages} unread=${stats.unread} failed=${stats.failed} " +
                    "mms=${stats.mms} in ${stats.elapsedMs}ms",
            )
        } finally {
            _state.update { it.copy(datasetBusy = false) }
        }
    }

    fun loadMoreConversations() = runAsync {
        _state.update { it.copy(conversationLimit = it.conversationLimit + 50) }
    }

    fun updateSearchQuery(query: String) {
        _state.update { it.copy(searchQuery = query) }
    }

    fun runSearch() = runAsync {
        val query = _state.value.searchQuery
        val hits = if (query.isBlank()) emptyList() else graph.queries.search(query, limit = 100)
        _state.update { it.copy(searchResults = hits) }
        addLog("search \"$query\" -> ${hits.size} hits")
    }

    fun setDatasetSeed(text: String) {
        _state.update { it.copy(datasetSeed = text) }
    }

    /** Appends a simulated incoming message to the currently selected conversation. */
    fun simulateIncomingToSelected(body: String) = runAsync {
        if (body.isBlank()) return@runAsync
        val conversationId = _state.value.selectedId ?: return@runAsync
        val conv = graph.queries.conversation(conversationId) ?: return@runAsync
        val now = graph.clock.nowMillis()
        val incoming = IncomingSms(
            threadId = conv.threadId,
            sender = conv.title,
            body = body,
            receivedAt = now,
            subId = graph.snapshot.activeSims.firstOrNull()?.subId ?: AppGraph.SUB_ID,
            uri = "content://sms/live-${UUID.randomUUID()}",
        )
        val result = graph.ingress.receive(incoming, graph.snapshot)
        addLog("incoming -> $result")
        _state.update { it.copy(lastAction = "模拟收到短信：$result") }
        graph.publisher.reconcile(graph.snapshot)
    }

    fun selectChecklistResult(id: String, passed: Boolean?) {
        val current = _state.value.checklist[id] ?: ChecklistEntry()
        val updated = _state.value.checklist + (id to current.copy(passed = passed))
        _state.update { it.copy(checklist = updated) }
        graph.scope.launch(Dispatchers.IO) { saveChecklist(updated) }
    }

    fun setChecklistNote(id: String, note: String) {
        val current = _state.value.checklist[id] ?: ChecklistEntry()
        val updated = _state.value.checklist + (id to current.copy(note = note))
        _state.update { it.copy(checklist = updated) }
        graph.scope.launch(Dispatchers.IO) { saveChecklist(updated) }
    }

    fun exportChecklistReportUri(uri: Uri) = runAsync {
        val snap = graph.snapshot
        val snapshotText = "user=${snap.userRole} smsRole=${snap.smsRole} lock=${snap.lockState} " +
            "sims=${snap.activeSims.joinToString { "${it.subId}:${it.simId}" }} " +
            "radio=${snap.radioState} network=${snap.networkState} boot=${snap.bootId} " +
            "notifPermission=${AppPermissions.hasNotificationPermission(graph.appContext)} " +
            "notificationsAvailable=${AppPermissions.notificationsAvailable(graph.appContext)}"
        val report = DeviceChecklist.report(_state.value.checklist, snapshotText, graph.clock.nowMillis())
        graph.appContext.contentResolver.openOutputStream(uri)?.bufferedWriter()?.use { it.write(report) }
            ?: error("无法打开导出文件")
        _state.update { it.copy(packStatus = "已导出真机验收报告") }
        addLog("exported device checklist report")    }

    private fun loadChecklist() {
        val entries = runCatching {
            if (checklistFile.exists()) DeviceChecklist.fromJson(checklistFile.readText()) else null
        }.getOrNull()
        if (entries != null) {
            _state.update { it.copy(checklist = entries) }
        }
    }

    private fun saveChecklist(entries: Map<String, ChecklistEntry>) {
        runCatching {
            checklistFile.parentFile?.mkdirs()
            checklistFile.writeText(DeviceChecklist.toJson(entries))
        }.onFailure { addLog("checklist save failed: ${it.message}") }
    }

    private suspend fun refreshInternal() = withContext(Dispatchers.IO) {
        val snap = graph.snapshot
        val selected = _state.value.selectedId
        val limit = _state.value.conversationLimit
        val conversations = runCatching { graph.queries.conversationsPage(limit = limit) }.getOrDefault(emptyList())
        val messages = if (selected == null) {
            emptyList()
        } else {
            runCatching { graph.queries.messageWindowNewest(selected, 100).reversed() }.getOrDefault(emptyList())
        }
        val outbox = runCatching { graph.diagnostics.outboxRows() }.getOrDefault(emptyList())
        val ledger = runCatching { graph.diagnostics.ledgerRows() }.getOrDefault(emptyList())
        val logs = synchronized(logLines) { logLines.toList() }
        val classZeroVisible = synchronized(classZeroLock) { graph.classZero.visible }
        val classZeroQueued = synchronized(classZeroLock) { graph.classZero.queued.size }
        val classZeroAutoSaveAt = synchronized(classZeroLock) { graph.classZero.autoSaveAt }
        val notificationEvents = graph.sink.debugEvents()
        val activeNotifications = graph.sink.activeNotifications()
        val channelReport = graph.sink.channelReport()
        _state.update {
            it.copy(
                conversations = conversations,
                selectedId = selected,
                messages = messages,
                snapshot = snap,
                outbox = outbox,
                ledger = ledger,
                log = logs,
                transportMode = graph.transport.mode,
                sendCount = graph.transport.sends,
                clockNow = graph.clock.nowMillis(),
                spoolCount = graph.spool.count(),
                triggerDelay = graph.trigger.lastDelayMs,
                triggerCount = graph.trigger.pokeAfterCount,
                gatewayFail = graph.gateway.failUpdates,
                notificationPermissionGranted = AppPermissions.hasNotificationPermission(graph.appContext),
                notificationsAvailable = AppPermissions.notificationsAvailable(graph.appContext),
                classZeroVisible = classZeroVisible,
                classZeroQueued = classZeroQueued,
                classZeroAutoSaveAt = classZeroAutoSaveAt,
                mmsTransportMode = graph.mmsTransport.mode,
                notificationEvents = notificationEvents,
                activeNotifications = activeNotifications,
                notificationChannelReport = channelReport,
            )
        }
    }
}
