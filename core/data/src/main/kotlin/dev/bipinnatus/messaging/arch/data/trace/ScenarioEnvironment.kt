package dev.bipinnatus.messaging.arch.data.trace

import android.content.Context
import dev.bipinnatus.messaging.arch.data.db.ValidationDatabase
import dev.bipinnatus.messaging.arch.data.notification.NotificationPublisher
import dev.bipinnatus.messaging.arch.data.notification.NotificationSink
import dev.bipinnatus.messaging.arch.data.notification.RenderedNotification
import dev.bipinnatus.messaging.arch.data.queue.DeliveryReportProcessor
import dev.bipinnatus.messaging.arch.data.queue.QueueConfig
import dev.bipinnatus.messaging.arch.data.queue.QueueTrigger
import dev.bipinnatus.messaging.arch.data.queue.SendQueueEngine
import dev.bipinnatus.messaging.arch.data.queue.SendReceiptProcessor
import dev.bipinnatus.messaging.arch.data.queue.SendSettler
import dev.bipinnatus.messaging.arch.data.queue.SmsSendRequest
import dev.bipinnatus.messaging.arch.data.queue.SmsTransport
import dev.bipinnatus.messaging.arch.data.queue.TelephonyGateway
import dev.bipinnatus.messaging.arch.data.queue.TransportResult
import dev.bipinnatus.messaging.arch.data.store.IncomingSms
import dev.bipinnatus.messaging.arch.data.store.MessageStore
import dev.bipinnatus.messaging.arch.data.store.ReadQueries
import dev.bipinnatus.messaging.arch.data.sync.ProviderSmsRow
import dev.bipinnatus.messaging.arch.data.sync.SyncEngine
import dev.bipinnatus.messaging.arch.data.sync.TelephonyProviderSource
import dev.bipinnatus.messaging.arch.data.system.PendingInboundStore
import dev.bipinnatus.messaging.arch.data.system.SystemIngress
import dev.bipinnatus.messaging.arch.model.EngineClock
import dev.bipinnatus.messaging.arch.model.MessageProtocol
import dev.bipinnatus.messaging.arch.model.MessageState
import dev.bipinnatus.messaging.arch.model.PlatformSnapshot
import dev.bipinnatus.messaging.arch.model.SimIdentity
import dev.bipinnatus.messaging.arch.model.SmsResultCodes
import java.io.Closeable
import java.io.File
import java.util.UUID

class ControllableClock(initialNow: Long) : EngineClock {
    @Volatile
    var now: Long = initialNow

    override fun nowMillis(): Long = now

    fun advance(ms: Long) {
        now += ms
    }
}

class DeterministicIds {
    private var next = 0
    fun next(): String = "id-${++next}"
}

enum class TraceTransportMode { SUCCESS, NO_SERVICE, GENERIC, NULL_PDU, RADIO_OFF, TIMEOUT }

/** Explicit-mode transport: deterministic, no auto-reset, fully driven by journal events. */
class TraceTransport : SmsTransport {
    @Volatile
    var mode: TraceTransportMode = TraceTransportMode.SUCCESS
    var sends: Int = 0

    override suspend fun send(request: SmsSendRequest): TransportResult {
        sends++
        return when (mode) {
            TraceTransportMode.SUCCESS -> TransportResult(listOf(SmsResultCodes.RESULT_OK))
            TraceTransportMode.NO_SERVICE -> TransportResult(listOf(SmsResultCodes.RESULT_ERROR_NO_SERVICE))
            TraceTransportMode.GENERIC -> TransportResult(listOf(SmsResultCodes.RESULT_ERROR_GENERIC_FAILURE))
            TraceTransportMode.NULL_PDU -> TransportResult(listOf(SmsResultCodes.RESULT_ERROR_NULL_PDU))
            TraceTransportMode.RADIO_OFF -> TransportResult(listOf(SmsResultCodes.RESULT_ERROR_RADIO_OFF))
            TraceTransportMode.TIMEOUT -> TransportResult(timedOut = true)
        }
    }
}

class TraceGateway : TelephonyGateway {
    @Volatile
    var failUpdates: Boolean = false
    val statuses = LinkedHashMap<String, MessageState>()

    override suspend fun updateSmsStatus(messageUri: String, state: MessageState, now: Long): Boolean {
        if (failUpdates) return false
        statuses[messageUri] = state
        return true
    }
}

class TraceTrigger : QueueTrigger {
    var pokeNowCount: Int = 0
    val pokeAfterDelays = ArrayList<Long>()

    override fun pokeNow(subId: Int) {
        pokeNowCount++
    }

    override fun pokeAfter(delayMillis: Long, subId: Int) {
        pokeAfterDelays.add(delayMillis)
    }
}

class TraceSink : NotificationSink {
    val posts = ArrayList<Pair<RenderedNotification, Boolean>>()
    val cancels = ArrayList<Pair<String, Int>>()
    val active = LinkedHashSet<Pair<String, Int>>()

    override fun post(notification: RenderedNotification, alert: Boolean) {
        posts.add(notification to alert)
        active.add(notification.tag to notification.id)
    }

    override fun cancel(tag: String, id: Int) {
        cancels.add(tag to id)
        active.remove(tag to id)
    }

    override fun activeKeys(): Set<Pair<String, Int>> = active.toSet()

    /** Simulates reboot clearing the system notification shade. */
    fun clearShade() {
        active.clear()
    }
}

class TraceProvider : TelephonyProviderSource {
    val rows = ArrayList<ProviderSmsRow>()

    fun add(row: ProviderSmsRow) {
        rows.removeAll { it.id == row.id }
        rows.add(row)
    }

    override suspend fun smsAfter(
        afterDateMillis: Long,
        afterId: Long,
        limit: Int,
    ): List<ProviderSmsRow> = rows.asSequence()
        .filter { it.dateMillis > afterDateMillis || (it.dateMillis == afterDateMillis && it.id > afterId) }
        .sortedWith(compareBy({ it.dateMillis }, { it.id }))
        .take(limit)
        .toList()

    override suspend fun allSmsIds(): List<Long> = rows.map { it.id }
}

/**
 * Deterministic scenario harness: wires every subsystem with injected clock/ids/snapshot
 * against an in-memory Room DB. All external inputs arrive through [execute].
 */
class ScenarioEnvironment(
    context: Context,
    initialSnapshot: PlatformSnapshot = PlatformSnapshot(activeSims = listOf(SimIdentity(0, "sim-A"))),
    initialClock: Long = 1_000_000L,
    private val spoolDir: File = File(context.cacheDir, "trace-spool-${UUID.randomUUID()}"),
) : Closeable {
    private val cacheContext: Context = context.applicationContext

    val db: ValidationDatabase = ValidationDatabase.inMemory(cacheContext)
    val snapshotter = Snapshotter(db)
    val clock = ControllableClock(initialClock)
    val ids = DeterministicIds()
    val store = MessageStore(db, idGenerator = { ids.next() })
    val queries = ReadQueries(db)
    val transport = TraceTransport()
    val gateway = TraceGateway()
    val trigger = TraceTrigger()
    val sink = TraceSink()
    val provider = TraceProvider()
    val spool = PendingInboundStore(spoolDir)
    val ingress = SystemIngress(store, spool, clock, idGenerator = { ids.next() })
    val config = QueueConfig()
    val settler = SendSettler(db, clock, gateway, trigger, config)
    val receipts = SendReceiptProcessor(db, clock, settler, config)
    val delivery = DeliveryReportProcessor(db, clock, gateway)
    val syncEngine = SyncEngine(db, store, provider, clock)

    @Volatile
    var snapshot: PlatformSnapshot = initialSnapshot

    private var ownerCounter = 0
    private var deadOwnerCounter = 0

    @Volatile
    var engine: SendQueueEngine = newEngine()

    @Volatile
    var publisher: NotificationPublisher = newPublisher()

    private fun newEngine(): SendQueueEngine {
        ownerCounter++
        return SendQueueEngine(
            db = db,
            clock = clock,
            snapshot = { snapshot },
            transport = transport,
            gateway = gateway,
            trigger = trigger,
            config = config,
            processOwner = "proc-$ownerCounter",
        )
    }

    private fun newPublisher(): NotificationPublisher = NotificationPublisher(db, clock, sink)

    suspend fun execute(action: TraceAction) {
        when (action) {
            is TraceAction.Incoming -> ingress.receive(
                IncomingSms(
                    threadId = action.threadId,
                    sender = action.sender,
                    body = action.body,
                    receivedAt = action.receivedAt,
                    subId = action.subId,
                    uri = action.uri,
                    intercepted = action.intercepted,
                    suppressAlert = action.suppressAlert,
                ),
                snapshot,
            )
            is TraceAction.Send -> store.createOutgoing(
                conversationId = action.conversationId,
                body = action.body,
                subId = action.subId,
                simId = action.simId,
                now = clock.nowMillis(),
                protocol = MessageProtocol.fromCode(action.protocol),
                mmsExpiry = action.mmsExpiry,
                recipient = action.recipient,
            )
            is TraceAction.SetSnapshot -> snapshot = action.snapshot
            is TraceAction.SetTransportMode -> transport.mode = TraceTransportMode.valueOf(action.mode)
            is TraceAction.SetGatewayFail -> gateway.failUpdates = action.fail
            is TraceAction.Receipt -> receipts.onSentReceipt(
                action.uri, action.epoch, action.attemptId, action.partId, action.code, clock.nowMillis(),
            )
            is TraceAction.DeliveryReport -> delivery.process(
                action.uri, action.resultCode, action.format, clock.nowMillis(),
            )
            is TraceAction.Resend -> store.resend(action.messageId, clock.nowMillis())
            is TraceAction.MarkRead -> store.markConversationRead(action.conversationId)
            is TraceAction.MarkSeen -> store.markConversationSeen(action.conversationId)
            is TraceAction.Dismiss -> publisher.dismissConversation(action.conversationId)
            TraceAction.Reconcile -> {
                engine.reconcile()
                publisher.reconcile(snapshot)
            }
            is TraceAction.AdvanceClock -> clock.advance(action.ms)
            TraceAction.ProcessKill -> {
                engine = newEngine()
                publisher = newPublisher()
            }
            TraceAction.Reboot -> {
                snapshot = snapshot.copy(bootId = snapshot.bootId + 1)
                sink.clearShade()
                engine = newEngine()
                publisher = newPublisher()
            }
            is TraceAction.InterruptInFlight -> {
                val deadOwner = "dead-${++deadOwnerCounter}"
                val now = clock.nowMillis()
                db.openHelper.writableDatabase.execSQL(
                    "UPDATE messages SET status = 5, attempt_id = attempt_id + 1, " +
                        "in_flight_owner = ?, in_flight_boot = ?, last_attempt_at = ?, next_attempt_at = ? " +
                        "WHERE id = ? AND status IN (4, 7)",
                    arrayOf<Any?>(deadOwner, snapshot.bootId, now, now, action.messageId),
                )
                val fresh = db.outboxDao().findById(action.messageId)
                val uri = fresh?.smsMessageUri
                if (fresh != null && uri != null) {
                    // Dispatch arms the receipt expectation before calling the transport.
                    db.outboxDao().armExpectation(uri, fresh.epoch, fresh.attemptId, 1, now)
                }
            }
            is TraceAction.ProviderAdd -> provider.add(
                ProviderSmsRow(
                    id = action.id,
                    threadId = action.threadId,
                    address = action.address,
                    body = action.body,
                    dateMillis = action.dateMillis,
                    subId = action.subId,
                ),
            )
            TraceAction.Sync -> {
                syncEngine.requestSync()
                syncEngine.syncLoop()
            }
            TraceAction.ReconcileUnlock -> ingress.reconcileUnlock(snapshot)
        }
    }

    fun captureSnapshot(): LogicalSnapshot = snapshotter.capture()

    fun captureHash(): String = captureSnapshot().sha256()

    override fun close() {
        db.close()
        spoolDir.deleteRecursively()
    }
}
