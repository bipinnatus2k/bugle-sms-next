package dev.bipinnatus.messaging.core.data.queue

import android.app.Application
import android.content.Context
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowApplication
import java.util.concurrent.CopyOnWriteArrayList

/**
 * P2(phase-5)FGS 窗口会话真实现测试([SendWindowSession];此前引擎面只有
 * RecordingWindowSession fake,真实现的降级腿零覆盖):
 *  - open 确认(等价 SendWindowService.onStartCommand 的 WindowRegistry 握手)后 block
 *    执行、结果透传,收窗必 stopService;
 *  - awaitOpened 超时(启动限制/服务未确认)→ block 照跑、不抛(ADR-0002"尽力窗口"
 *    语义:窗口缺失不是发送失败);
 *  - block 抛异常 → stopService 仍执行(finally 配对),异常原样上抛;
 *  - tryStartForeground 正常路径:服务意图入影子队列(EXTRA_SUB_ID 随行)。
 *
 * 启动被拒(IllegalStateException)与 awaitOpened 超时在 [SendWindowSession.withWindow]
 * 里同义处置(tryStartForeground 吞异常 → awaitOpened 挂满超时 → block 照跑),Robolectric
 * 的 ShadowApplication 不复现系统级 FGS 启动限制,故被拒腿经超时腿锁定共同语义。
 *
 * WindowRegistry 是进程级 object——@After 清残态防测试间污染。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SendWindowSessionTest {

    private val context: Context = RuntimeEnvironment.getApplication()
    private val shadowApp: ShadowApplication =
        Shadows.shadowOf(context.applicationContext as Application)
    private val session = SendWindowSession(context, openConfirmTimeoutMillis = 200L)

    @After
    fun tearDown() {
        WindowRegistry.close(SUB_ID)
    }

    /** open 确认后 block 才执行并透传结果;收窗必 stopService。 */
    @Test
    fun withWindow_confirmedOpen_runsBlockTransfersResult_stopsService() = runTest {
        var ran = false
        val job = launch {
            val result = session.withWindow(SUB_ID) {
                ran = true
                "ran"
            }
            assertEquals("ran", result)
        }
        // launch 跑到 awaitOpened 挂起后(单线程 testScheduler 的 yield 交接),由
        // 本协程补发 open(生产 = SendWindowService.onStartCommand 的确认点)。
        yield()
        WindowRegistry.open(SUB_ID)
        job.join()

        assertTrue("block 在窗口内执行", ran)
        assertNotNull("startForegroundService 已发出", shadowApp.nextStartedService)
        assertTrue("收窗必 stopService", shadowApp.getNextStoppedService() != null)
    }

    /** awaitOpened 超时(200ms 无确认)→ block 照跑、结果照常透传,不抛。 */
    @Test
    fun withWindow_openTimeout_blockStillRuns() = runTest {
        val result = session.withWindow(SUB_ID) { "window-less" }

        assertEquals("window-less", result)
        assertTrue("收窗仍执行", shadowApp.getNextStoppedService() != null)
    }

    /** block 抛异常 → stopService 仍执行(finally),异常原样上抛。 */
    @Test
    fun withWindow_blockThrows_stillStopsService() = runTest {
        val thrown = runCatching {
            session.withWindow(SUB_ID) { error("inside window") }
        }

        assertTrue(thrown.isFailure)
        assertEquals("inside window", thrown.exceptionOrNull()?.message)
        assertTrue("异常路径收窗仍执行", shadowApp.getNextStoppedService() != null)
    }

    /** tryStartForeground 正常路径:服务意图已入影子队列(EXTRA_SUB_ID 随行)。 */
    @Test
    fun tryStartForeground_dispatchesServiceIntent() {
        tryStartForeground(context, SUB_ID)

        val started = shadowApp.nextStartedService
        assertNotNull("service intent dispatched", started)
        assertEquals(SendWindowService::class.java.name, started.component?.className)
        assertEquals(SUB_ID, started.getIntExtra(SendWindowService.EXTRA_SUB_ID, -2))
    }

    /** 异 subId 窗口互不阻塞(Registry 键控面):别的订阅 open 不放行本会话。 */
    @Test
    fun withWindow_otherSubOpen_doesNotConfirmThisWindow() = runTest {
        val observed = CopyOnWriteArrayList<String>()
        val job = launch {
            observed.add(session.withWindow(SUB_ID) { "a" })
        }
        yield()
        WindowRegistry.open(SUB_ID + 1) // 异订阅确认:A 仍等
        // A 的 200ms 超时(runTest 虚拟时钟瞬间烧满)→ block 照跑;B 的 open 不放行 A。
        job.join()

        assertEquals(listOf("a"), observed)
        WindowRegistry.close(SUB_ID + 1)
    }

    private companion object {
        const val SUB_ID = 1
    }
}
