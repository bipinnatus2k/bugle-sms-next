package dev.bipinnatus.messaging.core.mmsprotocol.selector

import dev.bipinnatus.messaging.core.domain.MmsErrorKind
import dev.bipinnatus.messaging.core.domain.MmsResult
import dev.bipinnatus.messaging.core.domain.MmsTransport
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Z1:选择器语义测试(票面"平台成功不降级/平台失败降级一次/手动模式固定")。
 * 双轨以记录型 fake 承载,计数断言"降级一次"的防风暴纪律。(Robolectric runner:
 * 降级路径经 android.util.Log 记日志,JVM 裸跑无 android 桩。)
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MmsTransportSelectorTest {

    private class CountingTransport(
        private val result: MmsResult,
    ) : MmsTransport {
        var sendCalls = 0
        var downloadCalls = 0

        override suspend fun send(subId: Int, pdu: ByteArray, locationUrl: String?): MmsResult {
            sendCalls++
            return result
        }

        override suspend fun download(subId: Int, contentLocation: String): MmsResult {
            downloadCalls++
            return result
        }
    }

    private fun ok() = MmsResult(MmsErrorKind.NONE, pduBytes = byteArrayOf(1))
    private fun fail() = MmsResult(MmsErrorKind.MANUAL_RETRY)

    @Test
    fun autoPlatformSuccessNeverTouchesHttp() = runBlocking {
        val platform = CountingTransport(ok())
        val http = CountingTransport(ok())
        val selector = MmsTransportSelector(platform, http) { MmsTransportMode.AUTO }

        val result = selector.send(subId = 1, pdu = byteArrayOf(9), locationUrl = null)

        assertTrue(result.success)
        assertEquals(1, platform.sendCalls)
        assertEquals(0, http.sendCalls) // 不降级
    }

    @Test
    fun autoPlatformFailureDegradesToHttpExactlyOnce() = runBlocking {
        val platform = CountingTransport(fail())
        val http = CountingTransport(ok())
        val selector = MmsTransportSelector(platform, http) { MmsTransportMode.AUTO }

        val result = selector.send(subId = 1, pdu = byteArrayOf(9), locationUrl = null)

        assertTrue(result.success)
        assertEquals(1, platform.sendCalls)
        assertEquals(MmsTransportSelector.FALLBACK_BUDGET, http.sendCalls) // 恰好一次
        assertEquals(0, http.downloadCalls)
    }

    @Test
    fun autoBothFailReturnsLastAttemptResult() = runBlocking {
        val platform = CountingTransport(fail())
        val http = CountingTransport(MmsResult(MmsErrorKind.NO_RETRY))
        val selector = MmsTransportSelector(platform, http) { MmsTransportMode.AUTO }

        val result = selector.download(subId = 1, contentLocation = "http://m")

        assertEquals(MmsErrorKind.NO_RETRY, result.errorKind) // 末次尝试语义(类 KDoc)
        assertEquals(1, platform.downloadCalls)
        assertEquals(1, http.downloadCalls) // 不回切、不级联
    }

    @Test
    fun manualPlatformIsFixedToPlatformOnly() = runBlocking {
        val platform = CountingTransport(fail())
        val http = CountingTransport(ok())
        val selector = MmsTransportSelector(platform, http) { MmsTransportMode.PLATFORM }

        val result = selector.send(subId = 1, pdu = byteArrayOf(9), locationUrl = null)

        assertEquals(MmsErrorKind.MANUAL_RETRY, result.errorKind) // 手动轨失败即失败
        assertEquals(1, platform.sendCalls)
        assertEquals(0, http.sendCalls)
    }

    @Test
    fun manualHttpIsFixedToHttpOnly() = runBlocking {
        val platform = CountingTransport(ok())
        val http = CountingTransport(ok())
        val selector = MmsTransportSelector(platform, http) { MmsTransportMode.HTTP }

        val result = selector.download(subId = 1, contentLocation = "http://m")

        assertTrue(result.success)
        assertEquals(0, platform.downloadCalls)
        assertEquals(1, http.downloadCalls)
    }
}
