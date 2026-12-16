package dev.bipinnatus.messaging.arch.data.queue

import dev.bipinnatus.messaging.arch.data.db.MessageEntity
import dev.bipinnatus.messaging.arch.data.db.OutboxDao
import dev.bipinnatus.messaging.arch.data.db.ValidationDatabase
import dev.bipinnatus.messaging.arch.data.store.IncomingSms
import dev.bipinnatus.messaging.arch.data.store.MessageStore
import dev.bipinnatus.messaging.arch.model.EngineClock
import dev.bipinnatus.messaging.arch.model.MessageState
import dev.bipinnatus.messaging.arch.model.PlatformSnapshot
import dev.bipinnatus.messaging.arch.model.SimIdentity
import kotlinx.coroutines.delay
import org.junit.After
import org.junit.Before
import org.robolectric.RuntimeEnvironment

const val TEST_SUB_ID = 1
const val TEST_SIM_ID = "sim-1"

class MutableClock(var now: Long = 1_000_000L) : EngineClock {
    override fun nowMillis(): Long = now
}

class RecordingGateway : TelephonyGateway {
    val states = mutableMapOf<String, MessageState>()
    val calls = mutableListOf<Pair<String, MessageState>>()
    var fail = false

    override suspend fun updateSmsStatus(
        messageUri: String,
        state: MessageState,
        now: Long,
    ): Boolean {
        calls.add(messageUri to state)
        if (fail) return false
        states[messageUri] = state
        return true
    }
}

class RecordingTrigger : QueueTrigger {
    val pokesNow = mutableListOf<Int>()
    val pokesAfter = mutableListOf<Pair<Long, Int>>()

    override fun pokeNow(subId: Int) {
        pokesNow.add(subId)
    }

    override fun pokeAfter(delayMillis: Long, subId: Int) {
        pokesAfter.add(delayMillis to subId)
    }
}

class ScriptedTransport : SmsTransport {
    val requests = mutableListOf<SmsSendRequest>()
    private val handlers = ArrayDeque<suspend (SmsSendRequest) -> TransportResult>()

    fun enqueue(result: TransportResult) {
        handlers.addLast { result }
    }

    fun enqueueCodes(vararg codes: Int) {
        enqueue(TransportResult(codes.toList()))
    }

    fun enqueueThrow(error: Throwable) {
        handlers.addLast { throw error }
    }

    fun enqueueDelay(delayMs: Long, result: TransportResult) {
        handlers.addLast {
            delay(delayMs)
            result
        }
    }

    fun enqueueHandler(handler: suspend (SmsSendRequest) -> TransportResult) {
        handlers.addLast(handler)
    }

    override suspend fun send(request: SmsSendRequest): TransportResult {
        requests.add(request)
        val next = handlers.removeFirstOrNull() ?: return TransportResult(listOf(-1))
        return next(request)
    }
}

abstract class OutboxTestBase {
    protected lateinit var db: ValidationDatabase
    protected lateinit var store: MessageStore
    protected lateinit var outbox: OutboxDao
    protected val clock = MutableClock()
    protected val gateway = RecordingGateway()
    protected val trigger = RecordingTrigger()
    protected val transport = ScriptedTransport()
    protected var snapshot =
        PlatformSnapshot(activeSims = listOf(SimIdentity(TEST_SUB_ID, TEST_SIM_ID)))
    private var seq = 0L

    @Before
    fun openDb() {
        db = ValidationDatabase.inMemory(RuntimeEnvironment.getApplication())
        store = MessageStore(db)
        outbox = db.outboxDao()
    }

    @After
    fun closeDb() {
        db.close()
    }

    protected fun engine(
        config: QueueConfig = QueueConfig(),
        owner: String = "engine-a",
    ): SendQueueEngine =
        SendQueueEngine(db, clock, { snapshot }, transport, gateway, trigger, config, owner)

    protected fun receiptProcessor(config: QueueConfig = QueueConfig()): SendReceiptProcessor {
        val settler = SendSettler(db, clock, gateway, trigger, config)
        return SendReceiptProcessor(db, clock, settler, config)
    }

    protected suspend fun conversation(): Long {
        val n = ++seq
        val outcome = store.ingestIncoming(
            IncomingSms(
                threadId = n,
                sender = "+15550001111",
                body = "incoming $n",
                receivedAt = clock.now,
                subId = TEST_SUB_ID,
                uri = "content://sms/in-$n",
            ),
        )
        return outcome.conversationId
    }

    protected suspend fun newOutgoing(
        body: String = "hello",
        recipient: String? = "+15550002222",
        subId: Int = TEST_SUB_ID,
        simId: String = TEST_SIM_ID,
        now: Long = clock.now,
    ): Long {
        val conversationId = conversation()
        val id = store.createOutgoing(
            conversationId = conversationId,
            body = body,
            subId = subId,
            simId = simId,
            now = now,
            recipient = recipient,
        )
        return requireNotNull(id)
    }

    protected suspend fun row(id: Long): MessageEntity = requireNotNull(outbox.findById(id))

    protected suspend fun uriOf(id: Long): String = requireNotNull(row(id).smsMessageUri)
}
