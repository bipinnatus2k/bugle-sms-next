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
import kotlin.time.Duration.Companion.seconds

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

    /** QM-07:MMS 通道缺位 → 队头 MMS 留队不裁决,本轮排水截断,后方 SMS 不动。 */
    @Test
    fun missingChannels_leavesMmsRowQueued_andBlocksSmsBehind() = runTest(timeout = 10.seconds) {
        val mmsRow = fixture.seedMmsSend(status = 4, received = 1_000L)
        val smsRow = fixture.seedSms(status = 4, received = 2_000L)
        val engine = fixture.newEngine(this, mms = null)

        engine.enqueue(mmsRow.messageId)

        fixture.awaitUntil("send drain hit the protocol guard", 2_000L) {
            fixture.notifier.events.isNotEmpty()
        }
        assertEquals("MMS 队头留队", 4, fixture.statusOf(mmsRow.messageId))
        assertEquals("后方 SMS 未被越过队头派发", 4, fixture.statusOf(smsRow.messageId))
        assertTrue("SMS 传输未调用", fixture.smsTransport.requests.isEmpty())
    }

    /** QM-08:协议 2(M-Notification.ind 派生)同样路由到 MMS 发送车道。 */
    @Test
    fun notificationProtocol_routesToMmsLane() = runTest(timeout = 10.seconds) {
        val seeded = fixture.seedMmsSend(status = 4, protocol = 2)
        val engine = fixture.newEngine(this)

        engine.enqueue(seeded.messageId)

        fixture.awaitStatus(seeded.messageId, 1)
        assertEquals("走 MMS 车道", listOf(seeded.messageId), fixture.mms!!.sentRows.toList())
        assertTrue("SMS 传输未调用", fixture.smsTransport.requests.isEmpty())
    }

    /** QM-09:结算回写使用协议段返回的有效 telephony uri（不是入队时的旧 uri）。 */
    @Test
    fun effectiveTelephonyUri_usedForSettle() = runTest(timeout = 10.seconds) {
        val seeded = fixture.seedMmsSend(status = 4)
        fixture.mms!!.nextSendOutcome = {
            MmsSendResult(SendOutcome.SENT, "content://mms/effective", 0x80)
        }
        val engine = fixture.newEngine(this)

        engine.enqueue(seeded.messageId)

        fixture.awaitStatus(seeded.messageId, 1)
        assertEquals(
            "结算写回有效 uri",
            "content://mms/effective",
            fixture.mms!!.sendingStatusWrites.last().first,
        )
    }

    /** QM-10:MMS 成功只清 MMS 账本，SMS 账本不受影响（V 评审分账）。 */
    @Test
    fun success_resetsOnlyMmsLedger() = runTest(timeout = 10.seconds) {
        val seeded = fixture.seedMmsSend(status = 4)
        fixture.mmsLedger.preload(QueueEngineFixture.SUB_ID, 2)
        fixture.smsLedger.preload(QueueEngineFixture.SUB_ID, 2)
        val engine = fixture.newEngine(this)

        engine.enqueue(seeded.messageId)

        fixture.awaitStatus(seeded.messageId, 1)
        assertEquals(0, fixture.mmsLedger.get(QueueEngineFixture.SUB_ID))
        assertEquals("SMS 账本不动", 2, fixture.smsLedger.get(QueueEngineFixture.SUB_ID))
    }

    /** QM-11:同订阅 SMS/MMS 混排按 received 顺序派发（MMS 在前，串行接力）。 */
    @Test
    fun smsAndMmsInterleaved_dispatchInReceivedOrder() = runTest(timeout = 10.seconds) {
        val mmsRow = fixture.seedMmsSend(status = 4, received = 1_000L)
        val smsRow = fixture.seedSms(status = 4, received = 2_000L)
        val order = java.util.Collections.synchronizedList(mutableListOf<String>())
        fixture.mms!!.beforeSend = { order.add("mms") }
        fixture.smsTransport.beforeSend = { order.add("sms") }
        val engine = fixture.newEngine(this)

        engine.enqueue(mmsRow.messageId)

        fixture.awaitStatus(mmsRow.messageId, 1)
        fixture.awaitStatus(smsRow.messageId, 1)
        assertEquals(listOf("mms", "sms"), order.toList())
    }

    /** QM-12:raw_status 在重试态与终态都落到行上（旧 :244-246 / :375-378）。 */
    @Test
    fun rawStatus_landsOnRetryAndTerminal() = runTest(timeout = 10.seconds) {
        val terminal = fixture.seedMmsSend(status = 4, received = 1_000L)
        val retry = fixture.seedMmsSend(status = 4, received = 2_000L)
        fixture.mms!!.nextSendOutcome = { row ->
            if (row.id == terminal.messageId) {
                MmsSendResult(SendOutcome.FAILED_PERMANENT, "content://mms/sent-fake", 0)
            } else {
                MmsSendResult(SendOutcome.FAILED_RETRY, "content://mms/sent-fake", 503)
            }
        }
        val engine = fixture.newEngine(this)

        engine.enqueue(terminal.messageId)

        fixture.awaitStatus(terminal.messageId, 8)
        fixture.awaitStatus(retry.messageId, 7)
        assertEquals("终态 raw=0", 0, fixture.rawStatusOf(terminal.messageId))
        assertEquals("重试态 raw=503", 503, fixture.rawStatusOf(retry.messageId))
    }

    /**
     * QM-13:`mmsRetryCounter = null`（生产兼容缺省构造）时 MMS 发送车道回退共享账本
     * （`SendQueueEngine.mmsLedger = mmsRetryCounter ?: retryCounter`）——退避档位按
     * SMS 账本的计数取，扳机走发送车道的 `pokeAfter`（非下载车道的 `pokeMmsAfter`）。
     */
    @Test
    fun mmsRetryCounterNull_fallsBackToSharedLedger() = runTest(timeout = 10.seconds) {
        val seeded = fixture.seedMmsSend(status = 4)
        fixture.smsLedger.preload(QueueEngineFixture.SUB_ID, 2)
        fixture.mms!!.nextSendOutcome = {
            MmsSendResult(SendOutcome.FAILED_RETRY, "content://mms/sent-fake", 503)
        }
        val engine = fixture.newEngine(this, mmsLedger = null)

        engine.enqueue(seeded.messageId)

        fixture.awaitStatus(seeded.messageId, 7) // OUTGOING_AWAITING_RETRY
        fixture.awaitUntil("send-lane backoff poke", 2_000L) {
            fixture.trigger.delayedPokes.isNotEmpty()
        }
        // 分派先自增共享账本 2→3，结算读 3 → backoff(3) = 5s→10s→20s。
        assertEquals(
            "退避档位取自共享账本",
            listOf(20_000L to QueueEngineFixture.SUB_ID),
            fixture.trigger.delayedPokes.toList(),
        )
        assertTrue("发送车道不走下载扳机", fixture.trigger.mmsDelayedPokes.isEmpty())
        assertEquals(
            "共享账本被 MMS 车道自增",
            3,
            fixture.smsLedger.get(QueueEngineFixture.SUB_ID),
        )
    }
}
