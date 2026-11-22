package com.android.messaging.datamodel.action

import com.android.messaging.CharacterizationTestRule
import dev.bipinnatus.messaging.core.data.TelephonySmsGatewayImpl
import dev.bipinnatus.messaging.core.data.di.QueueEngineAccess
import dev.bipinnatus.messaging.core.domain.FgsWindow
import dev.bipinnatus.messaging.core.domain.QueueEngine
import dev.bipinnatus.messaging.core.domain.QueueEngineConfig
import dev.bipinnatus.messaging.core.domain.QueueNotifier
import dev.bipinnatus.messaging.core.domain.QueueRetryCounter
import dev.bipinnatus.messaging.core.domain.QueueTrigger
import dev.bipinnatus.messaging.core.domain.SendOutcome
import dev.bipinnatus.messaging.core.domain.SmsSendRequest
import dev.bipinnatus.messaging.core.data.queue.SendQueueEngine
import dev.bipinnatus.messaging.core.domain.SubscriptionCatalog
import dev.bipinnatus.messaging.core.domain.SystemEngineClock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import java.util.ArrayDeque
import java.util.Collections
import java.util.concurrent.Callable
import java.util.concurrent.ConcurrentHashMap

/**
 * Y3 test harness: builds a [SendQueueEngine] on TOP OF the characterization rule's own Room
 * database (the very instance the legacy bridge is wired to) and installs it into
 * [QueueEngineAccess.testOverride], so the swapped legacy dispatch path
 * (ProcessPendingMessagesAction / SendMessageAction) drives the real engine against the same
 * bugle_db the tests seed and read. Robolectric tests run without Hilt
 * (CharacterizationTestApplication), hence the override seam.
 *
 * Fakes (engine side only; the gateway is the real ContentResolver implementation so the
 * "telephony-first" updates stay observable in the ShadowContentResolver statement log):
 *  - transport: records every [SmsSendRequest], pops scripted [SendOutcome]s (default SENT);
 *  - FGS window: passthrough (no Service start under Robolectric);
 *  - notifier: no-op;  trigger: records pokes (no WorkManager);
 *  - retry counter: in-memory per-subId;  clock: system.
 *
 * Every test MUST clear in finally: [clear] uninstalls the override and cancels the engine
 * scope (the rule closes the DB in tearDown).
 */
object QueueEngineTestHarness {

    /** Every transport.send request the engine dispatched, in dispatch order. */
    @JvmField
    val recordedRequests: MutableList<SmsSendRequest> =
        Collections.synchronizedList(mutableListOf<SmsSendRequest>())

    /** Immediate engine pokes (enqueue/relay path). */
    @JvmField
    val pokesNow: MutableList<Int> = Collections.synchronizedList(mutableListOf())

    /** Delayed (backoff) pokes: the delay in ms, aligned with [pokedAfterSubIds]. */
    @JvmField
    val pokesAfter: MutableList<Long> = Collections.synchronizedList(mutableListOf())

    /** The subId of each delayed poke (aligned with [pokesAfter]). */
    @JvmField
    val pokedAfterSubIds: MutableList<Int> = Collections.synchronizedList(mutableListOf())

    private val scriptedOutcomes: ArrayDeque<SendOutcome> = ArrayDeque()
    private val scopes = ConcurrentHashMap<QueueEngine, CoroutineScope>()

    /** Scripts the outcome of the next transport.send (default when the script is empty: SENT). */
    @JvmStatic
    @Synchronized
    fun pushOutcome(outcome: SendOutcome) {
        scriptedOutcomes.addLast(outcome)
    }

    /**
     * Installs the engine override. [activeSubIds] feeds the readiness check (the ADR-0002
     * black-hole fix data source); the bootstrap self participant carries sub_id = -1
     * (DEFAULT_SELF_SUB_ID), so pass it explicitly to let the engine dispatch.
     */
    @JvmStatic
    fun install(rule: CharacterizationTestRule, activeSubIds: Set<Int>) {
        reset()
        val context = rule.getApplicationContext()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val engine = SendQueueEngine(
            database = rule.getRoomDatabase(),
            gateway = TelephonySmsGatewayImpl(context),
            transport = { request ->
                recordedRequests.add(request)
                synchronized(scriptedOutcomes) {
                    if (scriptedOutcomes.isEmpty()) {
                        SendOutcome.SENT
                    } else {
                        scriptedOutcomes.removeFirst()
                    }
                }
            },
            fgsWindow = PassthroughFgsWindow,
            notifier = NoopQueueNotifier,
            clock = SystemEngineClock,
            subscriptions = SubscriptionCatalog { activeSubIds },
            retryCounter = InMemoryRetryCounter(),
            trigger = RecordingTrigger,
            config = QueueEngineConfig(),
            scope = scope,
        )
        scopes[engine] = scope
        QueueEngineAccess.testOverride = engine
    }

    /** Uninstalls the override, cancels the engine scope and resets all recordings. */
    @JvmStatic
    fun clear() {
        val engine = QueueEngineAccess.testOverride
        QueueEngineAccess.testOverride = null
        engine?.let { scopes.remove(it)?.cancel() }
        reset()
    }

    @Synchronized
    private fun reset() {
        scriptedOutcomes.clear()
        recordedRequests.clear()
        pokesNow.clear()
        pokesAfter.clear()
        pokedAfterSubIds.clear()
    }

    /**
     * Polls the bridged bugle_db on the rule worker until the message row reports [expected],
     * for at most [timeoutMillis]. The engine drains on its own scope, so states land
     * asynchronously; real wall clock is used (Robolectric SystemClock is fake, W1b §4.5).
     */
    @JvmStatic
    @JvmOverloads
    @Throws(Exception::class)
    fun awaitRowStatus(
        rule: CharacterizationTestRule,
        messageId: String,
        expected: Int,
        timeoutMillis: Long = 20_000L,
    ): Boolean {
        val deadline = System.nanoTime() + timeoutMillis * 1_000_000L
        while (System.nanoTime() < deadline) {
            if (rowStatus(rule, messageId) == expected) return true
            Thread.sleep(25)
        }
        return false
    }

    /**
     * S7b L2.3a: SendMessageAction.queueForSendInBackground 的方法体逐行收编(Action 类已删,
     * 唯一调用方是本 harness 的特征测试)。语义零漂移:readMessage + canSendMessage 前置守卫,
     * 通过则 engine.enqueue;返回值 = 是否委托成功。
     *
     * S13③:"→仓储面"落地:DatabaseHelper+BDO.readMessage(legacy wrapper)随缝消亡——
     * 读改 rule.getRoomDatabase() 的 Room 连接(旧 canSendMessage 前置守卫 = 状态 ∈
     * {YET_TO_SEND(4), AWAITING_RETRY(7)},与 MessageData.canSendMessage 的两值判定逐值
     * 对应),engine 直取(QueueEngineAccess.engine 的图/override 缝不变)。守卫与返回
     * 语义保留。repo 面无 MessageDao 单行读,raw SupportSQLiteDatabase 查询为等价读点。
     */
    @JvmStatic
    fun queueForSend(rule: CharacterizationTestRule, messageId: String): Boolean {
        val status = rowStatus(rule, messageId)
        val canSendMessage = status == 4 /* BUGLE_STATUS_OUTGOING_YET_TO_SEND */ ||
            status == 7 /* BUGLE_STATUS_OUTGOING_AWAITING_RETRY */
        if (!canSendMessage) {
            return false
        }
        QueueEngineAccess.engine(rule.getApplicationContext())
            .enqueue(messageId.toLong())
        return true
    }

    /**
     * Reads the current message_status of [messageId] off the rule's worker thread.
     * S13③:DatabaseHelper wrapper → rule.getRoomDatabase() 的 SupportSQLiteDatabase 直查
     * (messages/message_status/_id 列名 = legacy 列名,同库同列)。
     */
    @JvmStatic
    @Throws(Exception::class)
    fun rowStatus(rule: CharacterizationTestRule, messageId: String): Int =
        rule.runOffMainThread(
            Callable {
                val db = rule.getRoomDatabase().openHelper.writableDatabase
                // SupportSQLiteDatabase.query 的两参形态(sql + bindArgs;列名 = legacy 同名)。
                db.query(
                    "SELECT message_status FROM messages WHERE _id=?",
                    arrayOf<Any?>(messageId),
                ).use { cursor ->
                    if (cursor.moveToFirst()) cursor.getInt(0) else -1
                }
            },
        )

    private object PassthroughFgsWindow : FgsWindow {
        override suspend fun <T> inSendWindow(subId: Int, block: suspend () -> T): T = block()
    }

    private object NoopQueueNotifier : QueueNotifier {
        override suspend fun showQueueActive(depth: Int) = Unit
        override suspend fun clear() = Unit
    }

    private object RecordingTrigger : QueueTrigger {
        override fun pokeNow(subId: Int) {
            pokesNow.add(subId)
        }

        override fun pokeAfter(delayMillis: Long, subId: Int) {
            pokesAfter.add(delayMillis)
            pokedAfterSubIds.add(subId)
        }
    }

    private class InMemoryRetryCounter : QueueRetryCounter {
        private val counters = ConcurrentHashMap<Int, Int>()
        override suspend fun get(subId: Int): Int = counters[subId] ?: 0
        override suspend fun increment(subId: Int): Int =
            counters.merge(subId, 1) { current, _ -> current + 1 } ?: 1
        override suspend fun reset(subId: Int) {
            counters[subId] = 0
        }
    }
}
