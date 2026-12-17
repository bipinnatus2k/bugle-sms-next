package dev.bipinnatus.messaging.arch

import android.content.Intent
import android.provider.Settings
import dev.bipinnatus.messaging.arch.data.store.IncomingSms
import dev.bipinnatus.messaging.arch.data.store.LedgerDiagRow
import dev.bipinnatus.messaging.arch.data.store.OutboxDiagRow
import dev.bipinnatus.messaging.arch.model.LockState
import dev.bipinnatus.messaging.arch.model.PlatformSnapshot
import dev.bipinnatus.messaging.arch.model.SimIdentity
import dev.bipinnatus.messaging.arch.model.SmsRole
import dev.bipinnatus.messaging.arch.model.UserRole
import dev.bipinnatus.messaging.arch.model.canMutateMessages
import dev.bipinnatus.messaging.arch.platform.AppPermissions
import dev.bipinnatus.messaging.arch.selfcheck.SelfCheckResult
import dev.bipinnatus.messaging.arch.selfcheck.SelfChecks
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
)

/** Screen-facing orchestration: every action calls the same use cases as the unit tests. */
class AppController(private val graph: AppGraph) {

    private val _state = MutableStateFlow(
        UiState(snapshot = graph.snapshot, clockNow = graph.clock.nowMillis()),
    )
    val state: StateFlow<UiState> = _state.asStateFlow()

    private val logLines = ArrayDeque<String>()

    fun start() = runAsync { }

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

    private suspend fun refreshInternal() = withContext(Dispatchers.IO) {
        val snap = graph.snapshot
        val selected = _state.value.selectedId
        val conversations = runCatching { graph.queries.conversationsPage(limit = 50) }.getOrDefault(emptyList())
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
