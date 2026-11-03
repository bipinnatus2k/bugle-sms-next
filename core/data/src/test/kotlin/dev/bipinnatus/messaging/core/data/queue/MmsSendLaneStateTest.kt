package dev.bipinnatus.messaging.core.data.queue

import android.content.Context
import dev.bipinnatus.messaging.core.data.mms.MmsSendResult
import dev.bipinnatus.messaging.core.domain.SendOutcome
import kotlinx.coroutines.test.runTest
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
 * S16 Phase 1:MMS 发送车道的终态五分支（永久失败/超窗/预算/紧急号/telephony 丢失）。
 * 状态值用 legacy 字面量；telephony box 值 2=SENT、5=FAILED。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MmsSendLaneStateTest {

    private lateinit var fixture: QueueEngineFixture
    private val failures = mutableListOf<Triple<Long, String?, Int>>()

    @Before
    fun setUp() {
        fixture = QueueEngineFixture(RuntimeEnvironment.getApplication() as Context)
    }

    @After
    fun tearDown() {
        fixture.close()
    }

    private fun notifier() = SendFailureNotifier { id, conversationId, subId ->
        failures += Triple(id, conversationId, subId)
    }

    private fun lastBox(): Int? = fixture.mms!!.sendingStatusWrites.lastOrNull()?.second

    @Test
    fun permanentFailure_terminalsWithBoxFailed_andNotifies() = runTest {
        val seeded = fixture.seedMmsSend(status = 4)
        fixture.mms!!.nextSendOutcome = {
            MmsSendResult(SendOutcome.FAILED_PERMANENT, "content://mms/sent-fake", 0)
        }
        val engine = fixture.newEngine(this, sendFailureNotifier = notifier())

        engine.enqueue(seeded.messageId)

        fixture.awaitStatus(seeded.messageId, 8)
        assertEquals("失败终态 clearSeen", 8 to 0, fixture.statusAndSeen(seeded.messageId))
        assertEquals("telephony box = FAILED(5)", 5, lastBox())
        assertEquals("失败通知一次", 1, failures.size)
        assertTrue("终态不排退避", fixture.trigger.delayedPokes.isEmpty())
        assertTrue(fixture.trigger.mmsDelayedPokes.isEmpty())
    }

    @Test
    fun retryableFailureOutsideWindow_terminalsInsteadOfRetrying() = runTest {
        fixture.clock.now = 2_000_000L
        val seeded = fixture.seedMmsSend(
            status = 7,
            received = 1_000L,
            retryStart = 2_000_000L - 1_200_000L, // 20 分钟窗口，恰在界
        )
        fixture.mms!!.nextSendOutcome = {
            MmsSendResult(SendOutcome.FAILED_RETRY, "content://mms/sent-fake", 503)
        }
        val engine = fixture.newEngine(this)

        engine.poke(1)

        fixture.awaitStatus(seeded.messageId, 8)
        assertTrue("超窗不排退避", fixture.trigger.delayedPokes.isEmpty())
        assertTrue(fixture.trigger.mmsDelayedPokes.isEmpty())
        assertEquals(5, lastBox())
    }

    @Test
    fun retryBudgetExhausted_terminals() = runTest {
        val seeded = fixture.seedMmsSend(status = 4)
        fixture.mmsLedger.preload(1, 3) // 默认 maxSendRetries = 3；dispatch 再 +1
        fixture.mms!!.nextSendOutcome = {
            MmsSendResult(SendOutcome.FAILED_RETRY, "content://mms/sent-fake", 503)
        }
        val engine = fixture.newEngine(this)

        engine.enqueue(seeded.messageId)

        fixture.awaitStatus(seeded.messageId, 8)
        assertTrue(fixture.trigger.delayedPokes.isEmpty())
        assertTrue(fixture.trigger.mmsDelayedPokes.isEmpty())
    }

    @Test
    fun emergencyRecipient_terminalsAs9() = runTest {
        val seeded = fixture.seedMmsSend(status = 4, recipient = "911")
        fixture.mms!!.nextSendOutcome = {
            MmsSendResult(SendOutcome.FAILED_RETRY, "content://mms/sent-fake", 503)
        }
        val engine = fixture.newEngine(this, emergency = { it == "911" })

        engine.enqueue(seeded.messageId)

        fixture.awaitStatus(seeded.messageId, 9)
        assertEquals(9 to 0, fixture.statusAndSeen(seeded.messageId))
        assertTrue("连可重试结局也不排退避", fixture.trigger.delayedPokes.isEmpty())
        assertTrue(fixture.trigger.mmsDelayedPokes.isEmpty())
    }

    @Test
    fun telephonyLost_skipsMmsSend() = runTest {
        val seeded = fixture.seedMmsSend(status = 4)
        fixture.mms!!.updateSendingStatusResult = false
        val engine = fixture.newEngine(this)

        engine.enqueue(seeded.messageId)

        fixture.awaitStatus(seeded.messageId, 8)
        assertTrue("telephony 行已丢，不调协议段", fixture.mms!!.sentRows.isEmpty())
        assertEquals("只有先行回写一次", 1, fixture.mms!!.sendingStatusWrites.size)
    }

    @Test
    fun retryAttempt_entersResending_preservesRetryStart_thenCompletes() = runTest {
        val seeded = fixture.seedMmsSend(status = 7, received = 1_000L, retryStart = 1_000L)
        fixture.clock.now = 2_000L
        var statusAtSend: Int? = null
        fixture.mms!!.beforeSend = {
            statusAtSend = fixture.statusOf(seeded.messageId)
        }
        fixture.mms!!.nextSendOutcome = {
            MmsSendResult(SendOutcome.SENT, "content://mms/sent-fake", 0x80)
        }
        val engine = fixture.newEngine(this)

        engine.poke(1)

        fixture.awaitStatus(seeded.messageId, 1)
        assertEquals("协议段入口看到 RESENDING(6)", 6, statusAtSend)
        assertEquals("重发窗口基准不动", 1_000L, fixture.retryStartOf(seeded.messageId))
        assertEquals("telephony 两次 box=SENT(2)", listOf(2, 2), fixture.mms!!.sendingStatusWrites.map { it.second })
    }
}
