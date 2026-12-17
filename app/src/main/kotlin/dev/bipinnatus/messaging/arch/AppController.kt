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
import dev.bipinnatus.messaging.arch.model.LockState
import dev.bipinnatus.messaging.arch.model.Message
import dev.bipinnatus.messaging.arch.model.PlatformSnapshot
import dev.bipinnatus.messaging.arch.model.SimIdentity
import dev.bipinnatus.messaging.arch.model.SmsRole
import dev.bipinnatus.messaging.arch.model.UserRole
import dev.bipinnatus.messaging.arch.model.canMutateMessages
import dev.bipinnatus.messaging.arch.platform.AppPermissions
import dev.bipinnatus.messaging.arch.selfcheck.ChecklistEntry
import dev.bipinnatus.messaging.arch.selfcheck.DeviceChecklist
import dev.bipinnatus.messaging.arch.selfcheck.SelfCheckResult
import dev.bipinnatus.messaging.arch.selfcheck.SelfChecks
import java.io.File
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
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

    fun start() = runAsync {
        loadChecklist()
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
        val now = graph.clock.nowMillis()
        val incoming = IncomingSms(
            threadId = 9001,
            sender = "+8613800138000",
            body = body,
            receivedAt = now,
            subId = AppGraph.SUB_ID,
            uri = "content://sms/live-${UUID.randomUUID()}",
        )
        val result = graph.ingress.receive(incoming, graph.snapshot)
        addLog("incoming -> $result")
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
        graph.publisher.reconcile(graph.snapshot)
        addLog("reconciled queue+notifications")
    }

    fun advanceClock(ms: Long) = runAsync {
        graph.clock.advance(ms)
        addLog("clock +${ms}ms")
        graph.engine.reconcile()
        graph.publisher.reconcile(graph.snapshot)
    }

    fun setSim(sim: SimIdentity?) = runAsync {
        graph.updateSnapshot { it.copy(activeSims = if (sim == null) emptyList() else listOf(sim)) }
        addLog("active sim -> ${sim?.simId ?: "none"}")
        graph.engine.reconcile()
    }

    fun setDefaultSmsRole(role: SmsRole) = runAsync {
        graph.updateSnapshot { it.copy(smsRole = role) }
        addLog("smsRole -> $role")
        graph.engine.reconcile()
        graph.publisher.reconcile(graph.snapshot)
    }

    fun setUserRole(role: UserRole) = runAsync {
        graph.updateSnapshot { it.copy(userRole = role) }
        addLog("userRole -> $role")
        graph.engine.reconcile()
        graph.publisher.reconcile(graph.snapshot)
    }

    fun setLockState(lockState: LockState) = runAsync {
        graph.updateSnapshot { it.copy(lockState = lockState) }
        addLog("lockState -> $lockState")
        graph.publisher.reconcile(graph.snapshot)
    }

    fun toggleRadio() = runAsync {
        graph.updateSnapshot {
            it.copy(
                radioState = if (it.radioState == dev.bipinnatus.messaging.arch.model.RadioState.ON) {
                    dev.bipinnatus.messaging.arch.model.RadioState.OFF
                } else {
                    dev.bipinnatus.messaging.arch.model.RadioState.ON
                },
            )
        }
        addLog("radio -> ${graph.snapshot.radioState}")
        graph.engine.reconcile()
    }

    fun toggleNetwork() = runAsync {
        graph.updateSnapshot {
            it.copy(
                networkState = if (it.networkState == dev.bipinnatus.messaging.arch.model.NetworkState.CONNECTED) {
                    dev.bipinnatus.messaging.arch.model.NetworkState.DISCONNECTED
                } else {
                    dev.bipinnatus.messaging.arch.model.NetworkState.CONNECTED
                },
            )
        }
        addLog("network -> ${graph.snapshot.networkState}")
        graph.engine.reconcile()
    }

    fun setTransportMode(mode: TransportMode) = runAsync {
        graph.transport.mode = mode
        addLog("transport mode -> ${mode.label}")
    }

    fun setGatewayFail(fail: Boolean) = runAsync {
        graph.gateway.failUpdates = fail
        addLog("gateway failUpdates -> $fail")
    }

    fun setSmsSendPermission(granted: Boolean) = runAsync {
        graph.updateSnapshot { it.copy(permissions = it.permissions.copy(smsSend = granted)) }
        addLog("permission smsSend -> $granted")
        graph.engine.reconcile()
        graph.publisher.reconcile(graph.snapshot)
    }

    fun setSmsReceivePermission(granted: Boolean) = runAsync {
        graph.updateSnapshot { it.copy(permissions = it.permissions.copy(smsReceive = granted)) }
        addLog("permission smsReceive -> $granted")
        graph.engine.reconcile()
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
        graph.engine.reconcile()
        graph.publisher.reconcile(graph.snapshot)
    }

    fun simulateReboot() = runAsync {
        graph.updateSnapshot { it.copy(bootId = it.bootId + 1) }
        graph.sink.clearAllForSimulation()
        graph.recreateProcess()
        addLog("reboot simulated: bootId=${graph.snapshot.bootId}, shade cleared")
        graph.engine.reconcile()
        graph.publisher.reconcile(graph.snapshot)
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
        addLog("exported device checklist report")
    }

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
            )
        }
    }
}
