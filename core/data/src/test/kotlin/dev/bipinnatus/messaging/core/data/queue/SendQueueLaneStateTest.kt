package dev.bipinnatus.messaging.core.data.queue

import android.content.Context
import dev.bipinnatus.messaging.core.domain.SendOutcome
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * S16 Phase 1:SMS 发送车道的重发态、窗口基准与排水接力。
 * 所有状态值用 legacy 字面量（4/5/6/7/1/8/9），不拿生产枚举反算期望值。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SendQueueLaneStateTest {

    private lateinit var fixture: QueueEngineFixture

    @Before
    fun setUp() {
        fixture = QueueEngineFixture(RuntimeEnvironment.getApplication() as Context)
    }

    @After
    fun tearDown() {
        fixture.close()
    }

    @Test
    fun retryAttempt_entersResending_preservesRetryStart_thenCompletes() = runTest {
        val seeded = fixture.seedSms(status = 7, received = 1_000L, retryStart = 1_000L)
        fixture.clock.now = 2_000L
        var statusAtSend: Int? = null
        // 在传输器入口抓 bugle 行状态：RESENDING(6) 已落库，且不靠阻塞闸门
        // （闸门会让 runTest 的虚拟时钟推进 withTimeout，误触硬超时）。
        fixture.smsTransport.beforeSend = {
            statusAtSend = fixture.statusOf(seeded.messageId)
        }
        val engine = fixture.newEngine(this)

        engine.poke(1)

        fixture.awaitStatus(seeded.messageId, 1)
        assertEquals("传输器入口看到 RESENDING(6)", 6, statusAtSend)
        assertEquals("重发窗口基准不动", 1_000L, fixture.retryStartOf(seeded.messageId))
        assertEquals(
            "telephony 序列 = RESENDING(6) → COMPLETE(1)",
            listOf(6, 1),
            fixture.gateway.updateCalls.map { it.second.legacyValue },
        )
    }

    @Test
    fun retryableFailureBeyondWindow_failsTerminal_withoutTransport() = runTest {
        fixture.clock.now = 2_000_000L
        val seeded = fixture.seedSms(
            status = 4,
            received = 1_000L,
            retryStart = 2_000_000L - 1_200_000L, // 20 分钟窗口，恰在界
        )
        val engine = fixture.newEngine(this)

        engine.enqueue(seeded.messageId)

        fixture.awaitStatus(seeded.messageId, 8)
        assertTrue("超窗在派发前裁决，不触传输器", fixture.smsTransport.requests.isEmpty())
        assertTrue("终态不排退避", fixture.trigger.delayedPokes.isEmpty())
    }

    @Test
    fun retryableFailureJustInsideWindow_retriesWithBackoff() = runTest {
        fixture.clock.now = 2_000_000L
        val retryStart = 2_000_000L - 1_200_000L + 1 // 20 分钟窗口内侧 1ms
        val seeded = fixture.seedSms(
            status = 7,
            received = 1_000L,
            retryStart = retryStart,
        )
        fixture.smsTransport.outcomeFor = { SendOutcome.FAILED_RETRY }
        val engine = fixture.newEngine(this)

        engine.poke(1)

        fixture.awaitUntil("retry settles", 5_000L) {
            fixture.smsTransport.requests.size == 1 && fixture.trigger.delayedPokes.size == 1
        }
        assertEquals(7, fixture.statusOf(seeded.messageId))
        assertEquals("窗口基准原样", retryStart, fixture.retryStartOf(seeded.messageId))
        assertEquals(listOf(5_000L to 1), fixture.trigger.delayedPokes.toList())
    }

    @Test
    fun zeroRetryStartSentinel_failsImmediately_withoutTransport() = runTest {
        fixture.clock.now = 2_000_000L
        val seeded = fixture.seedSms(status = 4, received = 1_000L, retryStart = 0L)
        val engine = fixture.newEngine(this)

        engine.enqueue(seeded.messageId)

        fixture.awaitStatus(seeded.messageId, 8)
        assertTrue(fixture.smsTransport.requests.isEmpty())
    }

    @Test
    fun windowBoundary_usesRetryStart_notReceived() = runTest {
        fixture.clock.now = 2_000_000L
        val freshRetry = fixture.seedSms(
            status = 4,
            received = 1_000L,
            retryStart = 1_900_000L,
            recipient = "555-0001",
        )
        val staleRetry = fixture.seedSms(
            status = 4,
            received = 1_999_000L,
            retryStart = 700_000L,
            recipient = "555-0002",
        )
        val engine = fixture.newEngine(this)

        engine.enqueue(freshRetry.messageId)

        fixture.awaitUntil("old-retry row expires after fresh-retry row sends", 5_000L) {
            fixture.statusOf(staleRetry.messageId) == 8
        }
        assertEquals(1, fixture.statusOf(freshRetry.messageId))
        assertEquals(listOf(freshRetry.messageId), fixture.smsTransport.sendOrder.toList())
    }

    @Test
    fun retryableFailure_stopsDrain_andLeavesNextRowQueued() = runTest {
        val first = fixture.seedSms(status = 4, received = 1_000L, recipient = "555-0001")
        val second = fixture.seedSms(status = 4, received = 2_000L, recipient = "555-0002")
        fixture.smsTransport.outcomeFor = { request ->
            if (request.messageId == first.messageId) SendOutcome.FAILED_RETRY else SendOutcome.SENT
        }
        val engine = fixture.newEngine(this)

        engine.enqueue(first.messageId) // 只扳第一行；第二行已在库内，靠排水的头部阻塞验证

        fixture.awaitUntil("first retries", 5_000L) {
            fixture.statusOf(first.messageId) == 7 && fixture.trigger.delayedPokes.size == 1
        }
        assertEquals("可重试失败截断本轮排水", 4, fixture.statusOf(second.messageId))
        assertEquals(listOf(first.messageId), fixture.smsTransport.sendOrder.toList())

        fixture.smsTransport.outcomeFor = { SendOutcome.SENT }
        engine.poke(1)
        fixture.awaitStatus(first.messageId, 1)
        fixture.awaitStatus(second.messageId, 1)
        assertEquals(
            listOf(first.messageId, first.messageId, second.messageId),
            fixture.smsTransport.sendOrder.toList(),
        )
    }

    @Test
    fun terminalFailure_continuesToNextRowImmediately() = runTest {
        val first = fixture.seedSms(status = 4, received = 1_000L, recipient = "555-0001")
        val second = fixture.seedSms(status = 4, received = 2_000L, recipient = "555-0002")
        fixture.smsTransport.outcomeFor = { request ->
            if (request.messageId == first.messageId) {
                SendOutcome.FAILED_PERMANENT
            } else {
                SendOutcome.SENT
            }
        }
        val engine = fixture.newEngine(this)

        engine.enqueue(first.messageId)

        fixture.awaitUntil("terminal continues to next", 5_000L) {
            fixture.statusOf(first.messageId) == 8 && fixture.statusOf(second.messageId) == 1
        }
        assertEquals(
            listOf(first.messageId, second.messageId),
            fixture.smsTransport.sendOrder.toList(),
        )
    }

    @Test
    fun externalInFlightRow_blocksDrain() = runTest {
        fixture.seedSms(status = 5, received = 1_000L, recipient = "555-0001") // 外部在途
        val queued = fixture.seedSms(status = 4, received = 2_000L, recipient = "555-0002")
        val engine = fixture.newEngine(this)

        engine.poke(1)

        withContext(Dispatchers.Default) { delay(300) } // 真实时间，避免虚拟时钟空转
        assertEquals("sendingCnt>0 的串行防御", 4, fixture.statusOf(queued.messageId))
        assertTrue(fixture.smsTransport.requests.isEmpty())
    }

    @Test
    fun missingSelfParticipant_isNoOp() = runTest {
        // 无 self 参与者的行（self_id NULL）：poke 的 sub 在库内找不到 self 行。
        val seeded = fixture.seedOrphanSending(status = 4, received = 1_000L)
        val engine = fixture.newEngine(this)

        engine.poke(1)

        withContext(Dispatchers.Default) { delay(300) }
        assertEquals(4, fixture.statusOf(seeded))
        assertTrue(fixture.smsTransport.requests.isEmpty())
    }

    @Test
    fun telephonyLostOnRetry_failsWithoutTransport() = runTest {
        val seeded = fixture.seedSms(status = 7, received = 1_000L, retryStart = 1_000L)
        fixture.clock.now = 2_000L
        fixture.gateway.failUpdates = true
        val engine = fixture.newEngine(this)

        engine.poke(1)

        fixture.awaitStatus(seeded.messageId, 8)
        assertTrue("行已丢，不发送", fixture.smsTransport.requests.isEmpty())
        assertEquals(1, fixture.gateway.updateCalls.size)
        assertEquals("RESENDING(6)", 6, fixture.gateway.updateCalls[0].second.legacyValue)
    }

    @Test
    fun successAfterRetry_resetsCounter() = runTest {
        val seeded = fixture.seedSms(status = 4, received = 1_000L)
        fixture.smsTransport.outcomeFor = { SendOutcome.FAILED_RETRY }
        val engine = fixture.newEngine(this)

        engine.enqueue(seeded.messageId)
        fixture.awaitStatus(seeded.messageId, 7)
        assertEquals(1, fixture.smsLedger.get(1))

        fixture.smsTransport.outcomeFor = { SendOutcome.SENT }
        engine.poke(1)
        fixture.awaitStatus(seeded.messageId, 1)
        fixture.awaitUntil("success resets the per-sub ledger", 5_000L) {
            fixture.smsLedger.get(1) == 0
        }
        assertEquals(0, fixture.smsLedger.get(1))
    }
}
