package dev.bipinnatus.messaging.arch

import android.content.Context
import dev.bipinnatus.messaging.arch.data.db.ValidationDatabase
import dev.bipinnatus.messaging.arch.data.notification.NotificationPublisher
import dev.bipinnatus.messaging.arch.data.notification.NotificationSink
import dev.bipinnatus.messaging.arch.data.queue.QueueConfig
import dev.bipinnatus.messaging.arch.data.queue.QueueTrigger
import dev.bipinnatus.messaging.arch.data.queue.SendQueueEngine
import dev.bipinnatus.messaging.arch.data.queue.SmsSendRequest
import dev.bipinnatus.messaging.arch.data.queue.SmsTransport
import dev.bipinnatus.messaging.arch.data.queue.TelephonyGateway
import dev.bipinnatus.messaging.arch.data.queue.TransportResult
import dev.bipinnatus.messaging.arch.data.store.DiagnosticsQueries
import dev.bipinnatus.messaging.arch.data.store.MessageStore
import dev.bipinnatus.messaging.arch.data.store.ReadQueries
import dev.bipinnatus.messaging.arch.data.sync.ProviderSmsRow
import dev.bipinnatus.messaging.arch.data.sync.SyncEngine
import dev.bipinnatus.messaging.arch.data.sync.TelephonyProviderSource
import dev.bipinnatus.messaging.arch.data.system.PendingInboundStore
import dev.bipinnatus.messaging.arch.data.system.QuickReplyUseCase
import dev.bipinnatus.messaging.arch.data.system.SystemIngress
import dev.bipinnatus.messaging.arch.model.EngineClock
import dev.bipinnatus.messaging.arch.model.MessageState
import dev.bipinnatus.messaging.arch.model.PlatformSnapshot
import dev.bipinnatus.messaging.arch.model.SimIdentity
import dev.bipinnatus.messaging.arch.model.SmsResultCodes
import dev.bipinnatus.messaging.arch.platform.AndroidNotificationSink
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/** Adjustable clock for the diagnostics panel (wall clock + manual offset). */
class MockClock : EngineClock {
    private val offsetMillis = AtomicLong(0L)
    override fun nowMillis(): Long = System.currentTimeMillis() + offsetMillis.get()
    fun advance(ms: Long) {
        offsetMillis.addAndGet(ms)
    }
}

enum class TransportMode(val label: String) {
    SUCCESS("success"),
    NO_SERVICE_ONCE("no-service once"),
    GENERIC_ONCE("generic once"),
    NULL_PDU("null-pdu terminal"),
    RADIO_OFF_ONCE("radio-off once"),
    TIMEOUT_ONCE("timeout once"),
}

/** Deterministic fake transport for the diagnostics screen; unit tests script their own. */
class ScriptedTransport : SmsTransport {
    @Volatile
    var mode: TransportMode = TransportMode.SUCCESS

    @Volatile
    var sends: Int = 0

    override suspend fun send(request: SmsSendRequest): TransportResult {
        sends++
        return when (mode) {
            TransportMode.SUCCESS -> TransportResult(listOf(SmsResultCodes.RESULT_OK))
            TransportMode.NO_SERVICE_ONCE -> {
                mode = TransportMode.SUCCESS
                TransportResult(listOf(SmsResultCodes.RESULT_ERROR_NO_SERVICE))
            }
            TransportMode.GENERIC_ONCE -> {
                mode = TransportMode.SUCCESS
                TransportResult(listOf(SmsResultCodes.RESULT_ERROR_GENERIC_FAILURE))
            }
            TransportMode.NULL_PDU -> TransportResult(listOf(SmsResultCodes.RESULT_ERROR_NULL_PDU))
            TransportMode.RADIO_OFF_ONCE -> {
                mode = TransportMode.SUCCESS
                TransportResult(listOf(SmsResultCodes.RESULT_ERROR_RADIO_OFF))
            }
            TransportMode.TIMEOUT_ONCE -> {
                mode = TransportMode.SUCCESS
                TransportResult(timedOut = true)
            }
        }
    }
}

class FakeTelephonyGateway : TelephonyGateway {
    @Volatile
    var failUpdates: Boolean = false
    private val statusByUri = ConcurrentHashMap<String, MessageState>()

    override suspend fun updateSmsStatus(messageUri: String, state: MessageState, now: Long): Boolean {
        if (failUpdates) return false
        statusByUri[messageUri] = state
        return true
    }

    fun statusOf(uri: String): MessageState? = statusByUri[uri]
}

class RecordingTrigger : QueueTrigger {
    @Volatile var pokeNowCount: Int = 0
    @Volatile var pokeAfterCount: Int = 0
    @Volatile var lastDelayMs: Long? = null

    override fun pokeNow(subId: Int) {
        pokeNowCount++
    }

    override fun pokeAfter(delayMillis: Long, subId: Int) {
        pokeAfterCount++
        lastDelayMs = delayMillis
    }
}

/** In-memory fake telephony provider used by the diagnostics sync button. */
class DemoProvider : TelephonyProviderSource {
    private val rows = ArrayList<ProviderSmsRow>()
    private var nextId = 1L

    @Volatile
    var fetchCalls: Int = 0

    fun add(threadId: Long, address: String, body: String, dateMillis: Long, subId: Int = 0): Long {
        val id = nextId++
        rows.add(ProviderSmsRow(id, threadId, address, body, dateMillis, subId))
        return id
    }

    override suspend fun smsAfter(
        afterDateMillis: Long,
        afterId: Long,
        limit: Int,
    ): List<ProviderSmsRow> {
        fetchCalls++
        return rows.asSequence()
            .filter {
                it.dateMillis > afterDateMillis ||
                    (it.dateMillis == afterDateMillis && it.id > afterId)
            }
            .sortedWith(compareBy({ it.dateMillis }, { it.id }))
            .take(limit)
            .toList()
    }

    override suspend fun allSmsIds(): List<Long> = rows.map { it.id }

    fun removeProviderId(id: Long) {
        rows.removeAll { it.id == id }
    }
}

/**
 * Manual composition root: no Hilt/KSP graph. Every subsystem is constructed explicitly so
 * tests and the diagnostics screen share exactly the same wiring.
 */
class AppGraph(val appContext: Context) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val clock = MockClock()
    val db: ValidationDatabase = ValidationDatabase.build(appContext)
    val store = MessageStore(db)
    val queries = ReadQueries(db)
    val diagnostics = DiagnosticsQueries(db)
    val transport = ScriptedTransport()
    val gateway = FakeTelephonyGateway()
    val trigger = RecordingTrigger()
    val provider = DemoProvider()
    val sink: AndroidNotificationSink = AndroidNotificationSink(appContext)
    val spool = PendingInboundStore(java.io.File(appContext.filesDir, "de_spool").apply { mkdirs() })
    val ingress = SystemIngress(store, spool, clock)
    val syncEngine = SyncEngine(db, store, provider, clock)
    val quickReply = QuickReplyUseCase(db, store, clock)

    @Volatile
    var snapshot: PlatformSnapshot = PlatformSnapshot(
        activeSims = listOf(SimIdentity(SUB_ID, "sim-A")),
    )

    @Volatile
    var engine: SendQueueEngine = newEngine("process-1")

    @Volatile
    var publisher: NotificationPublisher = newPublisher()

    val controller: AppController = AppController(this)

    private fun newEngine(owner: String): SendQueueEngine = SendQueueEngine(
        db = db,
        clock = clock,
        snapshot = { snapshot },
        transport = transport,
        gateway = gateway,
        trigger = trigger,
        config = QueueConfig(),
        processOwner = owner,
    )

    private fun newPublisher(): NotificationPublisher = NotificationPublisher(
        db = db,
        clock = clock,
        sink = sink,
    )

    fun updateSnapshot(transform: (PlatformSnapshot) -> PlatformSnapshot) {
        snapshot = transform(snapshot)
    }

    /** Simulates a process death: new engine owner + fresh publisher, same DB and shade. */
    fun recreateProcess() {
        engine = newEngine("process-${System.nanoTime()}")
        publisher = newPublisher()
    }

    companion object {
        const val SUB_ID = 0
        val SIM_A = SimIdentity(SUB_ID, "sim-A")
        val SIM_B = SimIdentity(SUB_ID, "sim-B")
    }
}
