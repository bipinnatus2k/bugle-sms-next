package dev.bipinnatus.messaging.core.data.queue

import android.content.Context
import dev.bipinnatus.messaging.core.data.mms.MmsDownloadResult
import dev.bipinnatus.messaging.core.domain.MmsErrorKind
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
 * S16/D1:缺省构造(mms == null)下的下载车道契约。
 *
 * KDoc 承诺“通道缺位 → 不裁决，行留队”，但 `dispatchDownload` 曾返回 true，导致
 * `drainDownloads` 对同一条 102/104 行无限自旋。可观测差异:
 *  - 修复后:一次 peek 后 break → `refreshNotification()`，通知收到 show:1；
 *  - 未修复:循环永远到不了收尾，通知事件为空（测试超时红）。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MmsDownloadLaneStateTest {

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
    fun missingChannels_leavesDownloadRowQueued_withoutSpinning() = runTest(timeout = 10.seconds) {
        val seeded = fixture.seedDownload(status = 104)
        val engine = fixture.newEngine(this, mms = null)

        engine.enqueueDownload(seeded.messageId)

        // 修复后 drain 会在第一次 peek 后退出并刷新通知；未修复时永远在循环里。
        fixture.awaitUntil("download drain returns to notification refresh", 2_000L) {
            fixture.notifier.events.isNotEmpty()
        }
        assertEquals("行必须保持待下载态", 104, fixture.statusOf(seeded.messageId))
        assertEquals("队列深度 1 → 常驻通知显示", listOf("show:1"), fixture.notifier.events.toList())
    }

    /**
     * QD-10:启动扫描面含下载在途两态(103/105),但 peek 只取 102/104——通道被拉起、
     * 立即收尾、不派发，行原样留给 heal。
     */
    @Test
    fun pendingDownloadSubIdsIncludes103And105_butPeekSkipsThem() = runTest(timeout = 10.seconds) {
        val manual = fixture.seedDownload(status = 103)
        val auto = fixture.seedDownload(status = 105)
        val engine = fixture.newEngine(this)

        engine.pokePending()

        // 通知刷新是"下载通道确实跑过"的可观察信号(扫描面命中该 subId)。
        fixture.awaitUntil("download lane drained", 2_000L) {
            fixture.notifier.events.isNotEmpty()
        }
        assertEquals("在途手动下载不裁决", 103, fixture.statusOf(manual.messageId))
        assertEquals("在途自动下载不裁决", 105, fixture.statusOf(auto.messageId))
        assertEquals("peek 不命中 103/105", emptyList<Long>(), fixture.mms!!.downloadedRows.toList())
        // 发送/下载两车道各刷新一次（扫描面均命中该 subId）——每次深度都含在途两态。
        assertTrue(
            "深度含下载在途两态: ${fixture.notifier.events}",
            fixture.notifier.events.toList().all { it == "show:2" },
        )
    }

    /**
     * QD-09:无 self 行的下载残骸（行 `self_id = NULL`）不派发。
     *
     * 可观察性：`drainDownloads` 在订阅无 self 参与者时会直接 return（不到
     * refreshNotification，便没有可等待信号）；本用例保留 [QueueEngineFixture.seedDownload]
     * 建出的 SUB_ID self 参与者，只把残骸行自身 `self_id` 置空——车道因此跑到收尾，
     * 以通知刷新为屏障；`peekOldestPendingDownload` 的 `m.self_id = :selfId` 过滤保证
     * 该行不被选中，行保持 104、下载通道零派发。
     */
    @Test
    fun missingSelf_noDispatch() = runTest(timeout = 10.seconds) {
        val orphan = fixture.seedDownloadWithoutSelf(status = 104)
        val engine = fixture.newEngine(this)

        engine.pokeDownload(QueueEngineFixture.SUB_ID)

        fixture.awaitUntil("download lane finished without dispatch", 2_000L) {
            fixture.notifier.events.isNotEmpty()
        }
        assertEquals("无 self 残骸计入队列深度", listOf("show:1"), fixture.notifier.events.toList())
        assertTrue("下载通道未派发任何行", fixture.mms!!.downloadedRows.isEmpty())
        assertEquals("残骸行保持 104", 104, fixture.statusOf(orphan.messageId))
    }

    /**
     * QD-12:下载结局的 raw_status 同时落在回退态(104)与终态(106)上
     * （markDownloadRetryAwaiting / markDownloadTerminal 的 rawStatus 参数；
     * 旧 ProcessDownloadedMmsAction 的 RAW_TELEPHONY_STATUS 回写）。
     *
     * 同订阅两行：终态行（received 更早）先派发并接力，回退行随后派发；
     * AUTO_RETRY 返回 false → 本轮排水终止，行回到 104 等待退避扳机。
     */
    @Test
    fun rawStatus_landsOnRetryAndTerminal() = runTest(timeout = 10.seconds) {
        val terminal = fixture.seedDownload(status = 104, received = 1_000L, transactionId = "T-terminal")
        val retry = fixture.seedDownload(status = 104, received = 2_000L, transactionId = "T-retry")
        fixture.mms!!.nextDownloadOutcome = { row ->
            if (row.id == terminal.messageId) {
                MmsDownloadResult(MmsErrorKind.MANUAL_RETRY, 502)
            } else {
                MmsDownloadResult(MmsErrorKind.AUTO_RETRY, 502)
            }
        }
        val engine = fixture.newEngine(this)

        engine.enqueueDownload(terminal.messageId)

        fixture.awaitStatus(terminal.messageId, 106) // DOWNLOAD_FAILED
        // 回退行从 104 出发又回到 104——以 raw_status 落列确认它确实被派发并结算过。
        fixture.awaitUntil("retry row settles with raw status", 2_000L) {
            fixture.rawStatusOf(retry.messageId) == 502
        }
        assertEquals("回退态仍 104", 104, fixture.statusOf(retry.messageId))
        assertEquals("终态 raw=502", 502, fixture.rawStatusOf(terminal.messageId))
        assertEquals("回退态 raw=502", 502, fixture.rawStatusOf(retry.messageId))
    }

    /**
     * QD-13:同是 MANUAL_RETRY 终态(106),自动下载(104)补 DEFERRED NotifyResp、
     * 手动下载(102)不补（旧 processBackgroundResponse :344-352 的 autoDownload 门）。
     * 两段用两个 engine 顺序执行，各起一个订阅隔离：
     * 手动段先跑（记录保持为空），自动段后跑（记录恰一条）。
     */
    @Test
    fun autoTerminal106_sendsDeferred_manualDoesNot() = runTest(timeout = 10.seconds) {
        fixture.mms!!.nextDownloadOutcome = { MmsDownloadResult(MmsErrorKind.MANUAL_RETRY, 0) }

        // 手动行(102):MANUAL_RETRY → 106,但无 DEFERRED。
        val manual = fixture.seedDownload(status = 102, transactionId = "T-manual")
        val manualEngine = fixture.newEngine(this)

        manualEngine.enqueueDownload(manual.messageId)

        fixture.awaitStatus(manual.messageId, 106)
        assertTrue("手动下载不补 DEFERRED", fixture.mms!!.deferredCalls.isEmpty())

        // 自动行(104):MANUAL_RETRY → 106 + DEFERRED。
        val auto = fixture.seedDownload(
            subId = 2,
            received = 2_000L,
            status = 104,
            transactionId = "T-auto",
        )
        val autoEngine = fixture.newEngine(this)

        autoEngine.enqueueDownload(auto.messageId)

        fixture.awaitStatus(auto.messageId, 106)
        fixture.awaitUntil("auto terminal deferred resp", 2_000L) {
            fixture.mms!!.deferredCalls.isNotEmpty()
        }
        assertEquals(listOf(2 to "T-auto"), fixture.mms!!.deferredCalls.toList())
    }
}
