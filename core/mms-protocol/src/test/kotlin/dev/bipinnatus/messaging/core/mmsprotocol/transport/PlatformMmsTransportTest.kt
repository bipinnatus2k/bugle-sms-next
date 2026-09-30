package dev.bipinnatus.messaging.core.mmsprotocol.transport

import android.app.Activity
import android.app.Application
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.telephony.SmsManager
import dev.bipinnatus.messaging.core.domain.MmsErrorKind
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowApplication
import org.robolectric.shadows.ShadowSmsManager

/**
 * Z1:PlatformMmsTransport 的语义测试(旧 MmsSender.sendMms/downloadMms + MmsManager
 * 平台 API 的协程化移植,锚点见类 KDoc)。发送形态以 ShadowSmsManager 的
 * MultimediaMessageParams 记录断言;回执以"捕获 PendingIntent 的 savedIntent → 直接
 * 驱动注册的运行期接收器(grantPendingResult 注入 resultCode)"注入 —— 与 Y3
 * PlatformSmsTransportTest 的回执注入策略一致(OS 派发层不复刻)。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PlatformMmsTransportTest {

    private val context: Context get() = RuntimeEnvironment.getApplication()

    private fun shadowSms(subId: Int = -1) = Shadows.shadowOf(
        SmsManager.getSmsManagerForSubscriptionId(subId),
    )

    private fun transport(
        maxMessageSize: (Int) -> Int = { Int.MAX_VALUE },
        overrides: (Int) -> android.os.Bundle = { android.os.Bundle.EMPTY },
    ): PlatformMmsTransport = PlatformMmsTransport(
        context = context,
        pduStore = RawMmsPduStore(context),
        configOverrides = overrides,
        maxMessageSize = maxMessageSize,
    )

    private fun sendScope() = CoroutineScope(Dispatchers.Unconfined)

    private fun awaitOutcome(deferred: Deferred<dev.bipinnatus.messaging.core.domain.MmsResult>) =
        runBlocking { withTimeout(10_000) { deferred.await() } }

    private fun awaitSentParams(subId: Int = -1): ShadowSmsManager.SendMultimediaMessageParams {
        val shadow = shadowSms(subId)
        val deadline = System.nanoTime() + 5_000_000_000L
        while (System.nanoTime() < deadline) {
            shadow.lastSentMultimediaMessageParams?.let { return it }
            Thread.sleep(10)
        }
        throw AssertionError("no sendMultimediaMessage recorded")
    }

    private fun awaitDownloadedParams(subId: Int = -1): ShadowSmsManager.DownloadMultimediaMessageParams {
        val shadow = shadowSms(subId)
        val deadline = System.nanoTime() + 5_000_000_000L
        while (System.nanoTime() < deadline) {
            shadow.lastDownloadedMultimediaMessageParams?.let { return it }
            Thread.sleep(10)
        }
        throw AssertionError("no downloadMultimediaMessage recorded")
    }

    /**
     * 驱动回执:按 action 找到 transport 注册的接收器,grantPendingResult 注入
     * resultCode, extras 以 fillIn 形态并入 savedIntent(平台
     * `PendingIntent.send(context, code, fillIn)` 的等价注入)。
     */
    private fun fireReceipt(action: String, pendingIntent: PendingIntent, code: Int, fillIn: Intent? = null) {
        val app = context.applicationContext as Application
        val wrappers: List<ShadowApplication.Wrapper> = Shadows.shadowOf(app).registeredReceivers
        assertTrue("transport receiver not registered", wrappers.isNotEmpty())
        val intent = Intent(Shadows.shadowOf(pendingIntent).savedIntent)
        fillIn?.let { intent.putExtras(it) }
        val receiver = wrappers.last { it.intentFilter.hasAction(action) }.broadcastReceiver
        grantPendingResult(receiver, code)
        receiver.onReceive(app, intent)
    }

    /** Y3 grantPendingResult 的同款:反射装 PendingResult,使 setResultCode 合法。 */
    private fun grantPendingResult(receiver: BroadcastReceiver, code: Int) {
        val ctor = android.content.BroadcastReceiver.PendingResult::class.java.declaredConstructors
            .first {
                val ps = it.parameterTypes
                ps.isNotEmpty() && ps[0] == Int::class.javaPrimitiveType &&
                    ps[1] == String::class.java && ps[2] == android.os.Bundle::class.java
            }
            .also { it.isAccessible = true }
        var resultCodeUsed = false
        val args: Array<Any?> = ctor.parameterTypes.mapIndexed { index, type ->
            when (type) {
                Int::class.javaPrimitiveType ->
                    if (!resultCodeUsed && index == 0) { resultCodeUsed = true; code } else 0
                Boolean::class.javaPrimitiveType -> index == 3 // ordered hint on
                else -> null
            }
        }.toTypedArray()
        val pending = ctor.newInstance(*args)
        val field = BroadcastReceiver::class.java.getDeclaredField("mPendingResult")
        field.isAccessible = true
        field.set(receiver, pending)
    }

    // ------------------------------------------------------------------

    @Test
    fun sendRecordsPlatformSendAndCompletesOnOkReceipt() = runBlocking {
        val t = transport()
        val pdu = byteArrayOf(1, 2, 3, 4, 5)
        val deferred = sendScope().async(start = CoroutineStart.UNDISPATCHED) {
            t.send(-1, pdu, locationUrl = null)
        }
        val params = awaitSentParams()
        // 形态锚定(MmsManager.sendMultimediaMessage:99-105 + writePduToTempFile:168-213)。
        assertEquals("content", params.contentUri.scheme)
        assertEquals(
            context.packageName + ".core.mmsprotocol.rawmms",
            params.contentUri.authority,
        )
        assertNull(params.locationUrl)
        assertTrue(params.configOverrides!!.isEmpty) // 默认覆盖为空(Z2 接线点)
        assertFalse(Shadows.shadowOf(params.sentIntent!!).isImmutable) // FLAG_MUTABLE(MmsSender.java:157-161)
        assertEquals(
            PlatformMmsTransport.ACTION_MMS_SENT,
            Shadows.shadowOf(params.sentIntent!!).savedIntent.action,
        )
        // 请求 PDU 已写入临时 uri。
        context.contentResolver.openInputStream(params.contentUri)!!.use { stream ->
            assertTrue(stream.readBytes().contentEquals(pdu))
        }
        // 平台把响应写回同一 uri(M-Send.conf),随后回执 OK。
        context.contentResolver.openOutputStream(params.contentUri)!!.use {
            it.write(byteArrayOf(9, 8, 7))
        }
        fireReceipt(
            PlatformMmsTransport.ACTION_MMS_SENT, params.sentIntent!!, Activity.RESULT_OK,
        )
        val result = awaitOutcome(deferred)
        assertTrue(result.success)
        assertTrue(result.pduBytes!!.contentEquals(byteArrayOf(9, 8, 7)))
        // 临时文件已清理(finishReceipt finally):uri 已不可读。
        assertNull(runCatching { context.contentResolver.openInputStream(params.contentUri) }.getOrNull())
    }

    @Test
    fun sendHttpFailure404MapsNoRetryWithHttpStatus() = runBlocking {
        val t = transport()
        val deferred = sendScope().async(start = CoroutineStart.UNDISPATCHED) {
            t.send(-1, byteArrayOf(1), null)
        }
        val params = awaitSentParams()
        fireReceipt(
            PlatformMmsTransport.ACTION_MMS_SENT,
            params.sentIntent!!,
            SmsManager.MMS_ERROR_HTTP_FAILURE,
            Intent().putExtra(SmsManager.EXTRA_MMS_HTTP_STATUS, 404),
        )
        val result = awaitOutcome(deferred)
        assertEquals(MmsErrorKind.NO_RETRY, result.errorKind) // getErrorResultStatus :295-300
        assertEquals(404, result.httpStatus)
    }

    @Test
    fun sendHttpFailureNon404MapsAutoRetry() = runBlocking {
        val t = transport()
        val deferred = sendScope().async(start = CoroutineStart.UNDISPATCHED) {
            t.send(-1, byteArrayOf(1), null)
        }
        val params = awaitSentParams()
        fireReceipt(
            PlatformMmsTransport.ACTION_MMS_SENT,
            params.sentIntent!!,
            SmsManager.MMS_ERROR_HTTP_FAILURE,
            Intent().putExtra(SmsManager.EXTRA_MMS_HTTP_STATUS, 503),
        )
        assertEquals(MmsErrorKind.AUTO_RETRY, awaitOutcome(deferred).errorKind)
    }

    @Test
    fun downloadRecordsPlatformDownloadAndReturnsConfBytes() = runBlocking {
        val t = transport()
        val deferred = sendScope().async(start = CoroutineStart.UNDISPATCHED) {
            t.download(-1, "http://mmsc.example/msg1")
        }
        val params = awaitDownloadedParams()
        assertEquals("http://mmsc.example/msg1", params.locationUrl) // MmsSender.java:260-261
        // 形态锚定:download 的 PendingIntent 为 IMMUTABLE(MmsSender.java:254-258)。
        assertTrue(Shadows.shadowOf(params.downloadedIntent!!).isImmutable)
        context.contentResolver.openOutputStream(params.contentUri)!!.use {
            it.write(byteArrayOf(0x0b, 0x0e))
        }
        fireReceipt(
            PlatformMmsTransport.ACTION_MMS_DOWNLOADED, params.downloadedIntent!!, Activity.RESULT_OK,
        )
        val result = awaitOutcome(deferred)
        assertTrue(result.success)
        assertTrue(result.pduBytes!!.contentEquals(byteArrayOf(0x0b, 0x0e)))
    }

    @Test
    fun downloadEmptyLocationGuardsNoRetryWithoutPlatformCall() = runBlocking {
        val t = transport()
        val result = t.download(-1, "")
        assertEquals(MmsErrorKind.NO_RETRY, result.errorKind) // MmsUtils.java:1606-1610
        assertNull(shadowSms().lastDownloadedMultimediaMessageParams)
    }

    @Test
    fun oversizePduGuardsNoRetryBeforePlatformCall() = runBlocking {
        val t = transport(maxMessageSize = { 4 })
        val result = t.send(-1, byteArrayOf(1, 2, 3, 4, 5), null)
        assertEquals(MmsErrorKind.NO_RETRY, result.errorKind) // MmsSender.java:182-186
        assertNull(shadowSms().lastSentMultimediaMessageParams)
    }

    @Test
    fun emptyPduGuardsNoRetry() = runBlocking {
        val result = transport().send(-1, ByteArray(0), null)
        assertEquals(MmsErrorKind.NO_RETRY, result.errorKind) // MmsSender.java:177-181
        assertNull(shadowSms().lastSentMultimediaMessageParams)
    }

    @Test
    fun errorKindTableMirrorsGetErrorResultStatus() {
        val t = transport()
        // MmsSender.getErrorResultStatus(MmsSender.java:284-304)逐档:
        assertEquals(
            MmsErrorKind.AUTO_RETRY, t.errorKindOf(SmsManager.MMS_ERROR_UNABLE_CONNECT_MMS, 0),
        )
        assertEquals(MmsErrorKind.AUTO_RETRY, t.errorKindOf(SmsManager.MMS_ERROR_IO_ERROR, 0))
        assertEquals(MmsErrorKind.MANUAL_RETRY, t.errorKindOf(SmsManager.MMS_ERROR_INVALID_APN, 0))
        assertEquals(
            MmsErrorKind.MANUAL_RETRY, t.errorKindOf(SmsManager.MMS_ERROR_CONFIGURATION_ERROR, 0),
        )
        assertEquals(
            MmsErrorKind.MANUAL_RETRY, t.errorKindOf(SmsManager.MMS_ERROR_NO_DATA_NETWORK, 0),
        )
        assertEquals(MmsErrorKind.MANUAL_RETRY, t.errorKindOf(SmsManager.MMS_ERROR_UNSPECIFIED, 0))
        assertEquals(MmsErrorKind.NO_RETRY, t.errorKindOf(SmsManager.MMS_ERROR_HTTP_FAILURE, 404))
        assertEquals(MmsErrorKind.AUTO_RETRY, t.errorKindOf(SmsManager.MMS_ERROR_HTTP_FAILURE, 500))
        assertEquals(MmsErrorKind.MANUAL_RETRY, t.errorKindOf(9999, 0))
    }

    @Test
    fun dispatchExceptionMapsManualRetry() = runBlocking {
        // 平台调用抛异常(RuntimeException 等)→ 旧 catch-all 的 MANUAL_RETRY 档。
        val t = transport(overrides = { throw IllegalStateException("bad override") })
        val result = t.send(-1, byteArrayOf(1), null)
        assertEquals(MmsErrorKind.MANUAL_RETRY, result.errorKind)
    }
}
