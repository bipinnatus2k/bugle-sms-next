package dev.bipinnatus.messaging.core.data.queue

import android.content.Context
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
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
}
