package dev.bipinnatus.messaging.core.data.queue

import android.content.ContentValues
import android.content.Context
import dev.bipinnatus.messaging.core.data.BugleDatabase
import dev.bipinnatus.messaging.core.domain.EngineClock
import dev.bipinnatus.messaging.core.domain.FgsWindow
import dev.bipinnatus.messaging.core.domain.MessageState
import dev.bipinnatus.messaging.core.domain.QueueEngineConfig
import dev.bipinnatus.messaging.core.domain.QueueNotifier
import dev.bipinnatus.messaging.core.domain.QueueRetryCounter
import dev.bipinnatus.messaging.core.domain.QueueTrigger
import dev.bipinnatus.messaging.core.domain.SendOutcome
import dev.bipinnatus.messaging.core.domain.SmsSendRequest
import dev.bipinnatus.messaging.core.domain.SmsTransport
import dev.bipinnatus.messaging.core.domain.SubscriptionCatalog
import dev.bipinnatus.messaging.core.domain.TelephonySmsGateway
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.plus
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

/**
 * SendQueueEngine 引擎测试(phase-3 Y2;票面测试清单:串行性、硬超时、重试窗口与退避、
 * 上限转 FAILED、黑洞修正、自愈、通知状态转换、扳机)。
 *
 * 环境复刻 X3/X4 纪律:真实 Room(逐测试独立文件)、全 fake 依赖(时钟/订阅目录/传输器/
 * 网关/通知/扳机/重试计数/FGS 窗口);引擎 scope 用 UnconfinedTestDispatcher(消费协程
 * 立即执行,delay/withTimeout 走 runTest 虚拟时间,硬超时可"快进")。W1b §4.5 教训:
 * 不用真实时钟做时间敏感断言。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SendQueueEngineTest {

    // ------------------------------------------------------------------
    // fakes
    // ------------------------------------------------------------------

    /** 可拨动假时钟(W1d §3:注入时钟推进 = 时间敏感断言抓手)。 */
    private class FakeClock(var now: Long = 10_000L) : EngineClock {
        override fun nowMillis(): Long = now
    }

    private class FakeSubscriptions(var subIds: Set<Int>) : SubscriptionCatalog {
        override fun activeSubIds(): Set<Int> = subIds
    }

    /** 记录型扳机(pokeNow / pokeAfter(delay, subId))。 */
    private class FakeTrigger : QueueTrigger {
        val nowPokes = CopyOnWriteArrayList<Int>()
        val delayedPokes = CopyOnWriteArrayList<Pair<Long, Int>>()
        override fun pokeNow(subId: Int) {
            nowPokes.add(subId)
        }

        override fun pokeAfter(delayMillis: Long, subId: Int) {
            delayedPokes.add(delayMillis to subId)
        }
    }

    /** 内存重试计数(per-subId;语义 = 旧 getNextRetry/setRetry)。 */
    private class FakeRetryCounter : QueueRetryCounter {
        private val counts = ConcurrentHashMap<Int, Int>()
        override suspend fun get(subId: Int): Int = counts[subId] ?: 0
        override suspend fun increment(subId: Int): Int =
            counts.merge(subId, 1, Int::plus) ?: 1

        override suspend fun reset(subId: Int) {
            counts[subId] = 0
        }

        fun preload(subId: Int, value: Int) {
            counts[subId] = value
        }
    }

    /** 记录型通知(事件流 "show:<depth>" / "clear")。 */
    private class FakeNotifier : QueueNotifier {
        val events = CopyOnWriteArrayList<String>()
        override suspend fun showQueueActive(depth: Int) {
            events.add("show:$depth")
        }

        override suspend fun clear() {
            events.add("clear")
        }
    }

    /** 记录型 FGS 窗口(进出配对;block 原样执行)。 */
    private class FakeWindowSession : WindowSession {
        val entered = AtomicInteger()
        val exited = AtomicInteger()
        override suspend fun <T> withWindow(subId: Int, block: suspend () -> T): T {
            entered.incrementAndGet()
            try {
                return block()
            } finally {
                exited.incrementAndGet()
            }
        }
    }

    /**
     * 记录型 telephony 网关:只实现引擎使用的 [updateSmsSendingStatus];[probe] 在每次
     * 回写前抓取 bugle 行状态快照(telephony 先行不变式的证明抓手)。
     */
    private class FakeGateway : TelephonySmsGateway {
        val updateCalls = CopyOnWriteArrayList<Pair<String, MessageState>>()
        val statusSnapshotsAtUpdate = CopyOnWriteArrayList<Int?>()
        var failUpdates: Boolean = false
        var probe: (suspend (smsMessageUri: String) -> Int?)? = null

        override suspend fun updateSmsSendingStatus(
            smsMessageUri: String,
            state: MessageState,
            dateSentMillis: Long,
        ): Boolean {
            statusSnapshotsAtUpdate.add(probe?.invoke(smsMessageUri))
            updateCalls.add(smsMessageUri to state)
            return !failUpdates
        }

        override suspend fun insertInbox(message: TelephonySmsGateway.IncomingSms): String? =
            throw UnsupportedOperationException()

        override suspend fun insertSentMessage(message: TelephonySmsGateway.SentSmsInsert): String? =
            throw UnsupportedOperationException()

        override suspend fun updateSmsDeliveryStatus(
            smsMessageUri: String?,
            telephonyStatus: Int,
            dateSentMillis: Long,
        ) = throw UnsupportedOperationException()

        override suspend fun markThreadRead(threadId: Long, beforeTimestampMillis: Long): Int =
            throw UnsupportedOperationException()

        override suspend fun deleteTelephonyThread(threadId: Long, cutoffTimestampMillis: Long): Int =
            throw UnsupportedOperationException()

        override suspend fun querySmsInWindow(
            fromMillis: Long,
            toMillis: Long,
        ): List<TelephonySmsGateway.TelephonySmsRecord> = throw UnsupportedOperationException()

        override suspend fun countSmsInWindow(fromMillis: Long, toMillis: Long): Int =
            throw UnsupportedOperationException()

        // ---- C2 MMS 读面(引擎测试不触达)----
        override suspend fun queryMmsInWindow(
            fromMillis: Long,
            toMillis: Long,
        ): List<TelephonySmsGateway.MmsRecord> = throw UnsupportedOperationException()

        override suspend fun countMmsInWindow(fromMillis: Long, toMillis: Long): Int =
            throw UnsupportedOperationException()

        override suspend fun queryMmsParts(
            messageIds: List<Long>,
        ): List<TelephonySmsGateway.MmsPartRecord> = throw UnsupportedOperationException()

        override suspend fun queryMmsSenderAddress(mmsId: Long): String? =
            throw UnsupportedOperationException()

        override suspend fun getRecipientsByThread(threadId: Long): List<String> =
            throw UnsupportedOperationException()

        override suspend fun getOrCreateThreadId(recipient: String): Long =
            throw UnsupportedOperationException()

        // S9/T3.1 多收件人形态(fake 面不产群发线程语义)。
        override suspend fun getOrCreateThreadId(recipients: List<String>): Long = -1L

        // S9/T3.2 telephony 删行(fake 面无行可删)。
        override suspend fun deleteTelephonyMessage(uri: String): Int = 0
    }

    /**
     * 记录型传输器:[beforeSend] 为发送前挂起钩子(串行/并行测试的闸门);
     * [outcomeFor] 按请求裁决结局;并发计数证明"同订阅不重叠、异订阅并行"。
     */
    private class RecordingTransport(
        var outcomeFor: (SmsSendRequest) -> SendOutcome = { SendOutcome.SENT },
        var beforeSend: (suspend (SmsSendRequest) -> Unit)? = null,
        var sendDelayMillis: Long = 0L,
    ) : SmsTransport {
        val requests = CopyOnWriteArrayList<SmsSendRequest>()
        val sendOrder = CopyOnWriteArrayList<Long>()
        private val active = AtomicInteger()
        val maxConcurrent = AtomicInteger()

        override suspend fun send(request: SmsSendRequest): SendOutcome {
            val nowActive = active.incrementAndGet()
            maxConcurrent.updateAndGet { prev -> maxOf(prev, nowActive) }
            try {
                requests.add(request)
                sendOrder.add(request.messageId)
                beforeSend?.invoke(request)
                if (sendDelayMillis > 0) delay(sendDelayMillis)
                return outcomeFor(request)
            } finally {
                active.decrementAndGet()
            }
        }
    }

    // ------------------------------------------------------------------
    // fixtures
    // ------------------------------------------------------------------

    private lateinit var context: Context
    private lateinit var db: BugleDatabase
    private lateinit var clock: FakeClock
    private lateinit var gateway: FakeGateway
    private lateinit var trigger: FakeTrigger
    private lateinit var notifier: FakeNotifier
    private lateinit var window: FakeWindowSession
    private lateinit var retryCounter: FakeRetryCounter
    private var destinations = 0

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication() as Context
        db = BugleDatabase.create(context, "y2-engine-test-${System.nanoTime()}")
        clock = FakeClock()
        gateway = FakeGateway()
        trigger = FakeTrigger()
        notifier = FakeNotifier()
        window = FakeWindowSession()
        retryCounter = FakeRetryCounter()
    }

    @After
    fun tearDown() {
        // 先等引擎后台协程退出再关库:否则在途 Room 事务会在库关闭后抛
        // "connection is closed",作为未捕获异常落到下一个 runTest(CI 实测)。
        runCatching {
            runBlocking { withTimeout(2_000L) { backgroundJob?.cancelAndJoin() } }
        }
        db.close()
    }

    private var backgroundJob: Job? = null

    private fun newEngine(
        transport: SmsTransport,
        subscriptions: Set<Int> = setOf(SEED_SUB_ID),
        config: QueueEngineConfig = QueueEngineConfig(),
        emergency: (String) -> Boolean = { false },
        deliveryReports: (subId: Int) -> Boolean = { false },
        testScope: TestScope,
    ): SendQueueEngine {
        backgroundJob = testScope.backgroundScope.coroutineContext[Job]
        return SendQueueEngine(
            database = db,
            gateway = gateway,
            transport = transport,
            fgsWindow = FgsWindowImpl(window),
            notifier = notifier,
            clock = clock,
            subscriptions = FakeSubscriptions(subscriptions),
            retryCounter = retryCounter,
            trigger = trigger,
            config = config,
            isEmergencyNumber = emergency,
            deliveryReportsSource = deliveryReports,
            // backgroundScope:测试结束自动取消消费协程,防泄漏;Unconfined:入队即执行,
            // delay/withTimeout 挂 testScheduler(虚拟时间)。
            scope = testScope.backgroundScope + UnconfinedTestDispatcher(testScope.testScheduler),
        )
    }

    /** 轮询等待(真实墙钟上限 + 虚拟让步;引擎协程在 Room 线程上推进)。 */
    private suspend fun awaitUntil(timeoutMillis: Long = 10_000, condition: suspend () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMillis
        while (!condition()) {
            if (System.currentTimeMillis() > deadline) {
                throw AssertionError("condition not met within ${timeoutMillis}ms")
            }
            delay(1)
        }
    }

    private data class Seed(
        val conversationId: Long,
        val messageId: Long,
        val smsMessageUri: String,
    )

    /** 每 subId 一个 self 参与者行(库内同订阅多消息共享一个 self,与生产形态一致)。 */
    private val selfIds = java.util.concurrent.ConcurrentHashMap<Int, Long>()

    private fun selfIdFor(subId: Int): Long {
        selfIds[subId]?.let { return it }
        val id = db.openHelper.writableDatabase.insert(
            "participants", 0,
            ContentValues().apply {
                put("sub_id", subId)
                put("sim_slot_id", -1) // 默认 self 态:slot 缺失(黑洞修正的判定载体)
                put("normalized_destination", "self-$subId")
                put("send_destination", "self-$subId")
            },
        )
        selfIds[subId] = id
        return id
    }

    /**
     * 造一条待发消息(conversation + self/target 参与者 + 关联 + message + text part)。
     * self 的 sim_slot_id 恒为 -1(bootstrap 默认态,黑洞场景的载体,DatabaseHelper.java:431)。
     */
    private fun seed(
        subId: Int = SEED_SUB_ID,
        received: Long = 1_000L,
        retryStart: Long? = null,
        status: Int = 4,
        recipient: String = "555-0100",
        text: String = "hello",
    ): Seed {
        destinations++
        val writable = db.openHelper.writableDatabase
        val conversationId = writable.insert(
            "conversations", 0,
            ContentValues().apply {
                put("sort_timestamp", received)
            },
        )
        val selfId = selfIdFor(subId)
        val targetId = writable.insert(
            "participants", 0,
            ContentValues().apply {
                put("sub_id", OTHER_SUB_ID_SENTINEL)
                put("sim_slot_id", -1)
                put("normalized_destination", "t-$destinations-$recipient")
                put("send_destination", recipient)
            },
        )
        writable.insert(
            "conversation_participants", 0,
            ContentValues().apply {
                put("conversation_id", conversationId)
                put("participant_id", targetId)
            },
        )
        val uri = "content://sms/${1000 + destinations}"
        val messageId = writable.insert(
            "messages", 0,
            ContentValues().apply {
                put("conversation_id", conversationId)
                put("sender_id", targetId)
                put("self_id", selfId)
                put("sent_timestamp", received)
                put("received_timestamp", received)
                put("message_protocol", 0) // SMS
                put("message_status", status)
                put("seen", 1)
                put("read", 1)
                put("sms_message_uri", uri)
                put("retry_start_timestamp", retryStart ?: received)
            },
        )
        writable.insert(
            "parts", 0,
            ContentValues().apply {
                put("message_id", messageId)
                put("text", text)
                put("content_type", "text/plain")
                put("conversation_id", conversationId)
            },
        )
        return Seed(conversationId, messageId, uri)
    }

    /** 读 bugle 行的 (message_status, seen);行不存在返回 null。 */
    private suspend fun messageStatusAndSeen(messageId: Long): Pair<Int, Int>? {
        db.openHelper.writableDatabase
            .query("SELECT message_status, seen FROM messages WHERE _id = $messageId")
            .use { cursor ->
                if (!cursor.moveToFirst()) return null
                return cursor.getInt(0) to cursor.getInt(1)
            }
    }

    private suspend fun statusOf(messageId: Long): Int? =
        messageStatusAndSeen(messageId)?.first

    // ------------------------------------------------------------------
    // 串行性(同 subId 顺序、不重叠;W1d §2.1 串行不变式的引擎对应物)
    // ------------------------------------------------------------------

    @Test
    fun pokeRecoverable_drainsRecoverableRows_andNoOpsWhenEmpty() = runTest {
        // S11/T11.2:无线电恢复扳机——库内有可续发行(4/7)时逐订阅排水;空库 no-op。
        val engine = newEngine(RecordingTransport(), testScope = this)

        suspend fun pokeSettled(): Boolean = true
        // 空库:不 poke 任何订阅。pokeRecoverable 的 pendingSubIds 查询跑在 Room 真实
        // 执行器(非虚拟调度),用真实墙钟等它完成——否则 tearDown 关库会把在途查询
        // 变成漏进下一测试的未捕获异常。
        engine.pokeRecoverable()
        Thread.sleep(300)
        assertTrue(trigger.nowPokes.isEmpty())

        // 有一条 YET_TO_SEND(4)行 → 恢复扳机唤醒对应订阅并完成发送。
        val seeded = seed(received = 1_000L, recipient = "555-0900")
        engine.pokeRecoverable()
        awaitUntil { statusOf(seeded.messageId) == 1 }
    }

    @Test
    fun sameSubId_sendsInReceivedOrder_withoutOverlap() = runTest {
        val first = seed(received = 1_000L, recipient = "555-0001")
        val second = seed(received = 2_000L, recipient = "555-0002")
        val gate = CompletableDeferred<Unit>()
        val transport = RecordingTransport(
            beforeSend = { request ->
                if (request.messageId == first.messageId) gate.await()
            },
        )
        val engine = newEngine(transport, testScope = this)

        engine.enqueue(first.messageId)
        engine.enqueue(second.messageId)

        // 第一条在途时:第二条必须仍未派发(串行),重叠计数 = 1。
        awaitUntil { transport.sendOrder.contains(first.messageId) }
        awaitUntil { statusOf(first.messageId) == 5 } // SENDING
        assertEquals(listOf<Long>(first.messageId), transport.sendOrder.toList())
        assertEquals(1, transport.maxConcurrent.get())
        assertEquals(4, statusOf(second.messageId)) // 仍 YET_TO_SEND

        gate.complete(Unit)
        awaitUntil { statusOf(first.messageId) == 1 && statusOf(second.messageId) == 1 }
        // 先到先发(received ASC);全程无重叠;窗口进出配对(每条一次)。
        assertEquals(listOf(first.messageId, second.messageId), transport.sendOrder.toList())
        assertEquals(1, transport.maxConcurrent.get())
        assertEquals(2, window.entered.get())
        assertEquals(2, window.exited.get())
    }

    @Test
    fun differentSubIds_runConcurrently() = runTest {
        val sub1 = seed(subId = 1, received = 1_000L, recipient = "555-0011")
        val sub2 = seed(subId = 2, received = 2_000L, recipient = "555-0022")
        // 双闸门:sub1 进入传输器后等 sub2 进入;sub2 等 sub1 进入后才放行自己——
        // 两边必须同时在途,全局串行实现会死锁,测试能跑完且 maxConcurrent>=2
        // 即证明异订阅并行(双卡隔离,W1d §2.1 selfId 隔离语义)。
        val sub1Entered = CompletableDeferred<Unit>()
        val sub2Entered = CompletableDeferred<Unit>()
        val transport = RecordingTransport(
            beforeSend = { request ->
                if (request.subId == 2) {
                    sub1Entered.await()
                    sub2Entered.complete(Unit)
                } else {
                    sub1Entered.complete(Unit)
                    sub2Entered.await()
                }
            },
        )
        val engine = newEngine(transport, subscriptions = setOf(1, 2), testScope = this)

        engine.enqueue(sub1.messageId)
        engine.enqueue(sub2.messageId)

        awaitUntil { statusOf(sub1.messageId) == 1 && statusOf(sub2.messageId) == 1 }
        assertTrue(transport.maxConcurrent.get() >= 2)
    }

    // ------------------------------------------------------------------
    // 硬超时(ADR-0002 决定 3:超时按旧语义落 AWAITING_RETRY + 退避扳机)
    // ------------------------------------------------------------------

    @Test
    fun hardTimeout_landsAwaitingRetry_withBackoffPoke() = runTest {
        val seeded = seed(received = 1_000L)
        val transport = RecordingTransport(sendDelayMillis = 60_000L) // 虚拟时间快进用
        val engine = newEngine(
            transport,
            config = QueueEngineConfig(sendTimeoutMs = 1_000L),
            testScope = this,
        )

        engine.enqueue(seeded.messageId)

        awaitUntil { statusOf(seeded.messageId) == 7 } // AWAITING_RETRY(超时 ≠ 终态)
        assertEquals(1, retryCounter.get(SEED_SUB_ID))
        assertEquals(listOf(5_000L to SEED_SUB_ID), trigger.delayedPokes) // 旧退避初值 5s
        // telephony 序列:SENDING 回写 → AWAITING_RETRY 回写(TYPE_SENT 档,W1b §6.4)
        assertEquals(
            listOf(
                MessageState.OUTGOING_SENDING,
                MessageState.OUTGOING_AWAITING_RETRY,
            ),
            gateway.updateCalls.map { it.second },
        )
        // seen 不动(W1b §3.7:AUTO_RETRY 路径 failed=false → clearSeen=false)
        assertEquals(7 to 1, messageStatusAndSeen(seeded.messageId))
    }

    // ------------------------------------------------------------------
    // 重试窗口(W1d §2.1:基准 retry_start_timestamp,过期不卡队)
    // ------------------------------------------------------------------

    @Test
    fun retryWindowExpired_candidateFailedWithoutTransport() = runTest {
        // retry_start 早于窗口上限(now - 20min):W1d §4.2 同型(0 哨兵/上古行即刻超窗)。
        val expired = seed(received = 1_000L, retryStart = clock.now - 21L * 60L * 1000L)
        val fresh = seed(received = 2_000L)
        val transport = RecordingTransport()
        val engine = newEngine(transport, testScope = this)

        engine.enqueue(expired.messageId)

        awaitUntil { statusOf(fresh.messageId) == 1 }
        assertEquals(8, statusOf(expired.messageId)) // 超窗逐个转 FAILED,循环继续
        assertEquals(listOf(fresh.messageId), transport.sendOrder) // 过期行未触传输器
    }

    @Test
    fun temporaryFailure_retriesWithDoublingBackoff_andPerSubCounter() = runTest {
        val seeded = seed(received = 1_000L)
        val transport = RecordingTransport(outcomeFor = { SendOutcome.FAILED_RETRY })
        val engine = newEngine(transport, testScope = this)

        engine.enqueue(seeded.messageId)
        awaitUntil { statusOf(seeded.messageId) == 7 } // 首次失败 → AWAITING_RETRY(终态快照)
        // 状态落库与退避扳机是两次外部效果,慢 runner 上后者可能晚一帧(CI 实测)。
        awaitUntil { trigger.delayedPokes.isNotEmpty() }
        assertEquals(1, retryCounter.get(SEED_SUB_ID))
        assertEquals(listOf(5_000L to SEED_SUB_ID), trigger.delayedPokes.toList())

        // 退避扳机回程(经 enqueue 再排水,等价 WM 到期):第 2 次尝试退避翻倍。
        engine.enqueue(seeded.messageId)
        awaitUntil { trigger.delayedPokes.size == 2 } // 第 2 次失败的退避已排
        assertEquals(2, retryCounter.get(SEED_SUB_ID))
        assertEquals(
            listOf(5_000L to SEED_SUB_ID, 10_000L to SEED_SUB_ID),
            trigger.delayedPokes.toList(),
        )
        // 重发行 retry_start 不动(窗口从首发起连续计时,MessageData.java:764-767)
        assertEquals(2, transport.requests.size)
    }

    @Test
    fun retryBudgetExhausted_failsTerminal_withSeenCleared() = runTest {
        val seeded = seed(received = 1_000L)
        val transport = RecordingTransport(outcomeFor = { SendOutcome.FAILED_RETRY })
        val engine = newEngine(
            transport,
            config = QueueEngineConfig(maxSendRetries = 1),
            testScope = this,
        )

        engine.enqueue(seeded.messageId)
        awaitUntil { statusOf(seeded.messageId) == 7 } // 第 1 次尝试在预算内 → AWAITING_RETRY

        engine.enqueue(seeded.messageId)
        awaitUntil { statusOf(seeded.messageId) == 8 } // 第 2 次尝试超预算 → 终态 FAILED
        assertEquals(8 to 0, messageStatusAndSeen(seeded.messageId)) // seen=0(失败通知候选)
        assertEquals(
            listOf(MessageState.OUTGOING_FAILED),
            gateway.updateCalls.map { it.second }.takeLast(1),
        )
        assertTrue(trigger.delayedPokes.size == 1) // 终态不再排退避
        assertEquals(2, transport.requests.size)
    }

    @Test
    fun permanentFailure_failsTerminalWithoutRetry() = runTest {
        val seeded = seed(received = 1_000L)
        val transport = RecordingTransport(outcomeFor = { SendOutcome.FAILED_PERMANENT })
        val engine = newEngine(transport, testScope = this)

        engine.enqueue(seeded.messageId)

        awaitUntil { statusOf(seeded.messageId) == 8 }
        assertEquals(8 to 0, messageStatusAndSeen(seeded.messageId))
        assertTrue(trigger.delayedPokes.isEmpty()) // 永久失败无自动重试(W1b §6.2 映射)
        assertEquals(1, transport.requests.size)
    }

    @Test
    fun emergencyRecipient_failsTerminal_evenOnRetryableOutcome() = runTest {
        val seeded = seed(received = 1_000L, recipient = "911")
        val transport = RecordingTransport(outcomeFor = { SendOutcome.FAILED_RETRY })
        val engine = newEngine(
            transport,
            emergency = { it == "911" },
            testScope = this,
        )

        engine.enqueue(seeded.messageId)

        awaitUntil { statusOf(seeded.messageId) == 9 } // FAILED_EMERGENCY_NUMBER
        assertEquals(9 to 0, messageStatusAndSeen(seeded.messageId))
        assertTrue(trigger.delayedPokes.isEmpty()) // 连 AUTO_RETRY 也被紧急号覆盖(旧 :254-268)
    }

    // ------------------------------------------------------------------
    // 黑洞修正(就绪判定 = 订阅有效性,不依赖 sim_slot_id)
    // ------------------------------------------------------------------

    @Test
    fun blackHoleFix_slotMissingButSubscriptionActive_stillSends() = runTest {
        // self 行 sim_slot_id = -1(bootstrap 默认,旧 isActiveSubscription=false ⇒ 队列黑洞,
        // W1d §4.1);订阅 1 在活动列表 ⇒ 照发(修正后的就绪判定)。
        val seeded = seed(subId = 1) // seed 恒写 sim_slot_id = -1
        val transport = RecordingTransport()
        val engine = newEngine(transport, subscriptions = setOf(1), testScope = this)

        engine.enqueue(seeded.messageId)

        awaitUntil { statusOf(seeded.messageId) == 1 }
        assertEquals(1, transport.requests.size)
        assertEquals(1, transport.requests[0].subId)
    }

    @Test
    fun subscriptionInvalid_leavesQueueUndispatched() = runTest {
        val seeded = seed(subId = 1)
        val transport = RecordingTransport()
        val engine = newEngine(transport, subscriptions = emptySet(), testScope = this)

        engine.enqueue(seeded.messageId)

        // 不调度(行留队,不裁决、不传输、不排退避);黑洞修正同时否定旧
        // "非活跃 self 全部候选立即置 FAILED" 的处决(ProcessPendingMessagesAction.java:337-355)。
        awaitUntil { trigger.nowPokes.isNotEmpty() } // enqueue 扳机已发出
        assertEquals(4, statusOf(seeded.messageId))
        assertTrue(transport.requests.isEmpty())
        assertTrue(trigger.delayedPokes.isEmpty())
    }

    // ------------------------------------------------------------------
    // 送达报告偏好(S6/C6:per-sub 源 → SmsSendRequest.deliveryReportRequired)
    // ------------------------------------------------------------------

    @Test
    fun deliveryReportsPreference_ridesTheSendRequest_perSub() = runTest {
        // 偏好源:订阅 1 开、订阅 2 关(生产 = SettingsRepository per-sub 的窄源对应物)。
        val on = seed(subId = 1, received = 1_000L, recipient = "555-0011")
        val off = seed(subId = 2, received = 2_000L, recipient = "555-0022")
        val transport = RecordingTransport()
        val engine = newEngine(
            transport,
            subscriptions = setOf(1, 2),
            deliveryReports = { it == 1 },
            testScope = this,
        )

        engine.enqueue(on.messageId)
        engine.enqueue(off.messageId)

        awaitUntil { transport.requests.size == 2 }
        assertEquals(
            mapOf(
                on.messageId to true, // 开偏好卡 → deliveryReportRequired=true
                off.messageId to false, // 关偏好卡 → false(旧 delivery_reports_pref_default)
            ),
            transport.requests.associate { it.messageId to it.deliveryReportRequired },
        )
    }

    // ------------------------------------------------------------------
    // 启动自愈(W1d §2.2 Fixup 语义 + 缺陷修正 b:SMS 侧不直接 FAILED)
    // ------------------------------------------------------------------

    @Test
    fun healOnStartup_staleSending_becomesAwaitingRetry_andPokesNow() = runTest {
        val stale = seed(received = 1_000L, status = 5) // SENDING 残骸(进程重启)
        val transport = RecordingTransport()
        val engine = newEngine(transport, testScope = this)

        engine.healOnStartup()

        assertEquals(7, statusOf(stale.messageId)) // AWAITING_RETRY,不直接 FAILED(修正 b)
        assertEquals(1, retryCounter.get(SEED_SUB_ID)) // 每修复计一次(无进展重启可终态)
        assertEquals(listOf(SEED_SUB_ID), trigger.nowPokes.toList()) // 立即拉起,不等退避
    }

    @Test
    fun healOnStartup_overBudget_becomesFailed() = runTest {
        val stale = seed(received = 1_000L, status = 5)
        retryCounter.preload(SEED_SUB_ID, 3) // 已用尽预算(默认 3)
        val transport = RecordingTransport()
        val engine = newEngine(transport, testScope = this)

        engine.healOnStartup()

        assertEquals(8 to 0, messageStatusAndSeen(stale.messageId)) // FAILED + seen=0
        assertTrue(trigger.nowPokes.isEmpty())
        assertTrue(trigger.delayedPokes.isEmpty())
    }

    // ------------------------------------------------------------------
    // 通知状态转换(ADR-0002 决定 4:非空显示 / 空清除)
    // ------------------------------------------------------------------

    @Test
    fun notification_showsWhilePending_clearsWhenEmpty() = runTest {
        val seeded = seed(received = 1_000L)
        val gate = CompletableDeferred<Unit>()
        val transport = RecordingTransport(
            beforeSend = { gate.await() },
        )
        val engine = newEngine(transport, testScope = this)

        engine.enqueue(seeded.messageId)
        awaitUntil { notifier.events.isNotEmpty() } // SENDING 时队列深度 1 → 显示
        assertEquals("show:1", notifier.events[0])

        gate.complete(Unit)
        awaitUntil { statusOf(seeded.messageId) == 1 }
        awaitUntil { notifier.events.last() == "clear" } // 排空 → 撤
        assertEquals("clear", notifier.events.last())
    }

    @Test
    fun observeQueueDepth_tracksQueueLifecycle() = runTest {
        val seeded = seed(received = 1_000L)
        val gate = CompletableDeferred<Unit>()
        val transport = RecordingTransport(beforeSend = { gate.await() })
        val engine = newEngine(transport, testScope = this)

        assertEquals(1, engine.observeQueueDepth().first())
        engine.enqueue(seeded.messageId)
        awaitUntil { statusOf(seeded.messageId) == 5 } // SENDING 仍计 pending
        assertEquals(1, engine.observeQueueDepth().first())

        gate.complete(Unit)
        awaitUntil { statusOf(seeded.messageId) == 1 }
        assertEquals(0, engine.observeQueueDepth().first())
    }

    // ------------------------------------------------------------------
    // 扳机(enqueue → WorkManager 扳机一次;poke 回程入口)
    // ------------------------------------------------------------------

    @Test
    fun enqueue_pokesWorkManagerTriggerExactlyOnce() = runTest {
        val seeded = seed(received = 1_000L)
        val transport = RecordingTransport()
        val engine = newEngine(transport, testScope = this)

        engine.enqueue(seeded.messageId)

        awaitUntil { statusOf(seeded.messageId) == 1 }
        // markComplete 与 retryCounter.reset 是两步,后者可能晚一帧(CI 实测)。
        awaitUntil { retryCounter.get(SEED_SUB_ID) == 0 }
        assertEquals(listOf(SEED_SUB_ID), trigger.nowPokes.toList()) // 恰一次(ADR-0002 决定 2)
        assertTrue(trigger.delayedPokes.isEmpty()) // 成功路径无退避
        // 成功清零重试计数(旧 setRetry(0),ProcessPendingMessagesAction.java:86)
        assertEquals(0, retryCounter.get(SEED_SUB_ID))
    }

    @Test
    fun pokeEntry_resumesRetryQueue_fromWorkManagerCallbackShape() = runTest {
        val seeded = seed(received = 1_000L)
        val transport = RecordingTransport(outcomeFor = { SendOutcome.FAILED_RETRY })
        val engine = newEngine(
            transport,
            config = QueueEngineConfig(maxSendRetries = 5),
            testScope = this,
        )
        engine.enqueue(seeded.messageId)
        awaitUntil { retryCounter.get(SEED_SUB_ID) == 1 }

        // Y3 接线形态:QueuePokeWorker.onPoke = engine::poke → 第二次排水。
        engine.poke(SEED_SUB_ID)
        awaitUntil { statusOf(seeded.messageId) == 7 && transport.requests.size == 2 }

        assertEquals(2, retryCounter.get(SEED_SUB_ID))
    }

    // ------------------------------------------------------------------
    // telephony 先行 + telephony 行丢失兜底(W1b §6.4 / SendMessageAction.java:131-134)
    // ------------------------------------------------------------------

    @Test
    fun telephonyUpdateLost_failsLocally_withoutTransportCall() = runTest {
        val seeded = seed(received = 1_000L)
        gateway.failUpdates = true
        val transport = RecordingTransport()
        val engine = newEngine(transport, testScope = this)

        engine.enqueue(seeded.messageId)

        awaitUntil { statusOf(seeded.messageId) == 8 }
        assertTrue(transport.requests.isEmpty()) // 行已丢,不发送
        assertEquals(1, gateway.updateCalls.size) // 仅 SENDING 一次回写尝试
    }

    @Test
    fun telephonyWriteHappensBeforeLocalStatusAdvance() = runTest {
        val seeded = seed(received = 1_000L)
        // 快照钩子:回写 telephony 那一刻抓 bugle 行状态——必须是 4(SENDING 尚未落本地)。
        gateway.probe = { uri ->
            if (uri == seeded.smsMessageUri) statusOf(seeded.messageId) else null
        }
        val transport = RecordingTransport()
        val engine = newEngine(transport, testScope = this)

        engine.enqueue(seeded.messageId)
        awaitUntil { statusOf(seeded.messageId) == 1 }

        assertEquals(listOf(4), gateway.statusSnapshotsAtUpdate.filterNotNull().take(1))
        assertFalse(gateway.statusSnapshotsAtUpdate.isEmpty())
    }

    private companion object {
        const val SEED_SUB_ID: Int = 1
        /** 非自身参与者的 sub 哨兵(ParticipantData.OTHER_THAN_SELF_SUB_ID = -2)。 */
        const val OTHER_SUB_ID_SENTINEL: Int = -2
    }
}
