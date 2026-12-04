package dev.bipinnatus.messaging.core.data.queue

import android.content.Context
import dev.bipinnatus.messaging.core.domain.DefaultSmsAppGate
import dev.bipinnatus.messaging.core.domain.QueueEngineConfig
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
 * S16 Phase 1/2:启动自愈的完整裁决面（残骸 5/6、无 self、预算边界、非默认短信应用、
 * 下载残骸 gate）与启动组合（heal + pokePending 双车道收敛）。状态值用 legacy 字面量。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class QueueStartupHealTest {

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
    fun healStaleResending_toAwaitingRetry_andPokes() = runTest {
        val stale = fixture.seedSms(status = 6, received = 1_000L)
        val engine = fixture.newEngine(this)

        engine.healOnStartup()

        assertEquals(7, fixture.statusOf(stale.messageId))
        assertEquals("每修复一次计一次", 1, fixture.smsLedger.get(1))
        assertEquals(listOf(1), fixture.trigger.nowPokes.toList())
    }

    @Test
    fun healStaleWithoutSelf_failsTerminal_withoutPoke() = runTest {
        val orphan = fixture.seedOrphanSending(status = 5)
        val engine = fixture.newEngine(this)

        engine.healOnStartup()

        assertEquals("无 self 行 → 保守终态", 8 to 0, fixture.statusAndSeen(orphan))
        assertTrue("无预算可查，不 poke", fixture.trigger.nowPokes.isEmpty())
    }

    @Test
    fun healBudgetBoundary_consumedPerRepairedRow() = runTest {
        val first = fixture.seedSms(status = 5, received = 1_000L, retryStart = 1L)
        val second = fixture.seedSms(status = 5, received = 2_000L, retryStart = 1L)
        fixture.smsLedger.preload(1, 1) // maxSendRetries = 2；再修一条即耗尽
        val engine = fixture.newEngine(
            this,
            config = QueueEngineConfig(maxSendRetries = 2),
        )

        engine.healOnStartup()

        val statuses = listOf(first, second).map { fixture.statusOf(it.messageId) }
        assertEquals("一条转 AWAITING_RETRY、一条转 FAILED", setOf(7, 8), statuses.toSet())
        val failedRow = listOf(first, second).first { fixture.statusOf(it.messageId) == 8 }
        assertEquals("预算耗尽的那条必须 clearSeen", 8 to 0, fixture.statusAndSeen(failedRow.messageId))
        assertEquals(2, fixture.smsLedger.get(1))
        assertEquals("同一 sub 只 poke 一次", listOf(1), fixture.trigger.nowPokes.toList())
    }

    @Test
    fun nonDefaultSmsApp_failsAllInFlight_andSkipsHeal() = runTest {
        val y4 = fixture.seedSms(status = 4, received = 1_000L)
        val s5 = fixture.seedSms(status = 5, received = 2_000L)
        val s6 = fixture.seedSms(status = 6, received = 3_000L)
        val a7 = fixture.seedSms(status = 7, received = 4_000L)
        val d102 = fixture.seedDownload(status = 102)
        val d104 = fixture.seedDownload(status = 104)
        var sweeps = 0
        val engine = fixture.newEngine(
            this,
            defaultSmsAppGate = DefaultSmsAppGate { false },
            sweepDeadReceipts = { sweeps++ },
        )

        engine.healOnStartup()

        for (id in listOf(y4.messageId, s5.messageId, s6.messageId, a7.messageId)) {
            assertEquals("在途发送行一次性 FAILED", 8 to 0, fixture.statusAndSeen(id))
        }
        assertEquals("下载待重试不属发送清算面", 102, fixture.statusOf(d102.messageId))
        assertEquals(104, fixture.statusOf(d104.messageId))
        assertEquals("死台账清扫一次", 1, sweeps)
        assertTrue("非默认态不拉队列", fixture.trigger.nowPokes.isEmpty())
    }

    @Test
    fun healDownloadingGate_falseLeaves_trueTerminals() = runTest {
        val manual = fixture.seedDownload(status = 103)
        val auto = fixture.seedDownload(status = 105)

        val disabled = fixture.newEngine(
            this,
            config = QueueEngineConfig(healDownloading = false),
        )
        disabled.healOnStartup()

        assertEquals("gate=false 不动下载残骸", 103, fixture.statusOf(manual.messageId))
        assertEquals(105, fixture.statusOf(auto.messageId))

        val enabled = fixture.newEngine(
            this,
            config = QueueEngineConfig(healDownloading = true),
        )
        enabled.healOnStartup()

        assertEquals(106, fixture.statusOf(manual.messageId))
        assertEquals(106, fixture.statusOf(auto.messageId))
    }

    /** QT-06:无残骸时 heal 是 no-op，但死台账清扫仍必须执行。 */
    @Test
    fun healNoStaleRows_isNoOp_butSweeps() = runTest {
        val queued = fixture.seedSms(status = 4)
        var sweeps = 0
        val engine = fixture.newEngine(this, sweepDeadReceipts = { sweeps++ })

        engine.healOnStartup()

        assertEquals("无残骸不改行", 4, fixture.statusOf(queued.messageId))
        assertEquals("死台账清扫仍执行", 1, sweeps)
        assertTrue("无修复不拉队列", fixture.trigger.nowPokes.isEmpty())
        assertTrue("无退避扳机", fixture.trigger.delayedPokes.isEmpty())
    }

    /**
     * QT-07/08(D4 契约):recoverableSubIds 只含发送可续发集(4/7)——FAILED(8) 与下载态
     * (102-105)不在扫描面；多行同 sub DISTINCT 一次。引擎级差异不可观察（poke 一个无
     * 候选行的 sub 是 no-op），故直接锁 DAO 投影。
     */
    @Test
    fun recoverableSubIds_onlySendRetrySet_distinctPerSub() = runTest {
        fixture.seedSms(subId = 1, status = 4, received = 1_000L)
        fixture.seedSms(subId = 1, status = 7, received = 2_000L)
        fixture.seedSms(subId = 2, status = 8)
        fixture.seedDownload(subId = 3, status = 104)

        assertEquals(listOf(1), fixture.db.queueDao().recoverableSubIds())
    }

    /**
     * QT-09:pokePending 的启动统一 drain 覆盖两条车道——同订阅的待发 SMS(4)与待重试
     * 下载(102)各被拉起一次：SMS 发送完成(1)、下载成功经 legacy finalize 落 100。
     */
    @Test
    fun pokePending_drainsBothLanes() = runTest(timeout = 10.seconds) {
        val sms = fixture.seedSms(status = 4, received = 1_000L)
        val download = fixture.seedDownload(status = 102, received = 2_000L)
        val engine = fixture.newEngine(this)

        engine.pokePending()

        fixture.awaitStatus(sms.messageId, 1) // OUTGOING_COMPLETE
        fixture.awaitStatus(download.messageId, 100) // INCOMING_COMPLETE（legacy finalize）
        assertEquals("SMS 车道派发一次", 1, fixture.smsTransport.requests.size)
        assertEquals(
            "下载车道派发一次",
            listOf(download.messageId),
            fixture.mms!!.downloadedRows.toList(),
        )
    }

    /**
     * QT-10:启动组合——heal 先裁决发送残骸(5→7)与下载残骸(103→106)，pokePending 再
     * 拉起两车道；队列最终全收敛（5/7→1、4→1、104→100），常驻通知最终清空。
     */
    @Test
    fun startupComposite_healsAndDrainsAllResidue() = runTest(timeout = 10.seconds) {
        val staleSending = fixture.seedSms(status = 5, received = 1_000L) // SENDING 残骸
        val queued = fixture.seedSms(status = 4, received = 2_000L) // YET_TO_SEND
        val staleDownload = fixture.seedDownload(status = 103, received = 3_000L) // 下载在途残骸
        val pendingDownload = fixture.seedDownload(status = 104, received = 4_000L) // 待重试下载
        val engine = fixture.newEngine(this)

        engine.healOnStartup() // 5 → 7（预算内）；103 → 106
        engine.pokePending() // 发送/下载两车道各补一发进程内扳机

        fixture.awaitStatus(staleSending.messageId, 1) // 7 → 6(RESENDING) → 1
        fixture.awaitStatus(queued.messageId, 1) // 4 → 5 → 1
        fixture.awaitStatus(staleDownload.messageId, 106) // heal → DOWNLOAD_FAILED
        fixture.awaitStatus(pendingDownload.messageId, 100) // 104 → 100
        fixture.awaitUntil("queue notification cleared after both lanes drain", 2_000L) {
            fixture.notifier.events.lastOrNull() == "clear"
        }
        assertTrue("两车道都产生过队列活跃信号", fixture.notifier.events.any { it.startsWith("show:") })
    }

    /**
     * QT-11:非默认短信应用 + 空库——heal 只做死台账清扫，无行可清算、无扳机、无异常。
     */
    @Test
    fun nonDefaultSmsApp_noRows_noOp() = runTest {
        var sweeps = 0
        val engine = fixture.newEngine(
            this,
            defaultSmsAppGate = DefaultSmsAppGate { false },
            sweepDeadReceipts = { sweeps++ },
        )

        engine.healOnStartup()

        assertEquals("空库无行可清算", 0, fixture.rowCount())
        assertEquals("死台账清扫仍执行", 1, sweeps)
        assertTrue("无残骸不 poke", fixture.trigger.nowPokes.isEmpty())
        assertTrue("无退避扳机", fixture.trigger.delayedPokes.isEmpty())
        assertTrue("不拉下载车道", fixture.trigger.mmsNowPokes.isEmpty())
    }

    /**
     * QT-12:MMS 发送残骸(5)也走 heal 的 SMS 账本预算（staleSendingRows 扫描面不分协议，
     * 票面登记的保守预算语义）——预置 1 后修复一条：行 7、账本 +1、poke 一次。
     */
    @Test
    fun healMmsStaleRows_usesSmsLedgerBudget() = runTest {
        val stale = fixture.seedMmsSend(status = 5)
        fixture.smsLedger.preload(1, 1)
        val engine = fixture.newEngine(this)

        engine.healOnStartup()

        assertEquals("MMS 残骸按修复预算转 AWAITING_RETRY", 7, fixture.statusOf(stale.messageId))
        assertEquals("计次落在 SMS 账本", 2, fixture.smsLedger.get(1))
        assertEquals("不计入 MMS 车道账本", 0, fixture.mmsLedger.get(1))
        assertEquals("修复后立即拉起订阅", listOf(1), fixture.trigger.nowPokes.toList())
    }
}
