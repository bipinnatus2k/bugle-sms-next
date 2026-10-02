package dev.bipinnatus.messaging.core.data.queue

import android.app.Activity
import android.app.Application
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.telephony.SmsManager
import dev.bipinnatus.messaging.core.domain.SendOutcome
import dev.bipinnatus.messaging.core.domain.SmsSendRequest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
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
import java.util.Collections

/**
 * Y3: PlatformSmsTransport 的语义测试(旧 SmsSender.sendInternal/sendMessage + SendStatusReceiver
 * 闭环的协程化移植,锚点见 PlatformSmsTransport KDoc)。发送形态以 ShadowSmsManager 记录断言;
 * 回执以"捕获 sent PendingIntent 的 savedIntent → 直接驱动注册的运行期接收器(setResultCode +
 * onReceive)"注入——等价于平台以 `PendingIntent.send(context, resultCode, intent)` 回填的
 * resultCode(ordered broadcast 的 OS 派发层不在此复刻,与 W1b"回执不可达→替代注入"同策略)。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PlatformSmsTransportTest {

    private val context: Context get() = RuntimeEnvironment.getApplication()

    /**
     * The exact SmsManager instance the transport resolves for the test requests (subId -1, the
     * shadow's default-SMS-subscription id): SmsManager instances are cached per (context,
     * subId) in a framework static map, so send observations must target THIS instance (W1b §4.7,
     * SendChainTestSupport.productionSmsManager's same rule).
     */
    private fun shadowSms(subId: Int = -1) = Shadows.shadowOf(
        SmsManager.getSmsManagerForSubscriptionId(subId),
    )

    private fun request(
        uri: String = "content://sms/1",
        recipient: String = "5550001",
        text: String = "hello engine",
        subId: Int = -1,
        serviceCenter: String? = null,
        deliveryReportRequired: Boolean = false,
    ) = SmsSendRequest(
        messageId = 1L,
        smsMessageUri = uri,
        recipient = recipient,
        text = text,
        subId = subId,
        serviceCenter = serviceCenter,
        deliveryReportRequired = deliveryReportRequired,
    )

    private fun multipartParams(subId: Int = -1): org.robolectric.shadows.ShadowSmsManager.TextMultipartParams {
        val shadow = shadowSms(subId)
        val deadline = System.nanoTime() + 5_000_000_000L
        while (System.nanoTime() < deadline) {
            shadow.lastSentMultipartTextMessageParams?.let { return it }
            Thread.sleep(10)
        }
        throw AssertionError("no sendMultipartTextMessage recorded")
    }

    private fun textParams(subId: Int = -1): org.robolectric.shadows.ShadowSmsManager.TextSmsParams {
        val shadow = shadowSms(subId)
        val deadline = System.nanoTime() + 5_000_000_000L
        while (System.nanoTime() < deadline) {
            shadow.lastSentTextMessageParams?.let { return it }
            Thread.sleep(10)
        }
        throw AssertionError("no sendTextMessage recorded")
    }

    /**
     * The send coroutines live in their OWN scope (not runBlocking's job): if an assertion fails
     * before the receipts are fired, a suspended send would otherwise keep runBlocking's job
     * open forever.
     */
    private fun sendScope() = CoroutineScope(Dispatchers.Unconfined)

    /** Bounded await so a broken receipt wiring fails the test in seconds, not minutes. */
    private fun awaitOutcome(deferred: kotlinx.coroutines.Deferred<SendOutcome>): SendOutcome =
        runBlocking { withTimeout(10_000) { deferred.await() } }

    /**
     * Fires the captured sent intents at the runtime receiver the transport registered, one
     * resultCode per part (ordered broadcast's in-receiver view of the platform delivery).
     */
    private fun fireReceipts(intents: List<PendingIntent>, codes: List<Int>) {
        val app = context.applicationContext as Application
        val wrappers: List<ShadowApplication.Wrapper> =
            Shadows.shadowOf(app).registeredReceivers
        assertTrue("transport receiver not registered", wrappers.isNotEmpty())
        intents.forEachIndexed { index, pendingIntent ->
            val intent = Shadows.shadowOf(pendingIntent).savedIntent
            val receiver = wrappers.last { it.intentFilter.hasAction(intent.action) }
                .broadcastReceiver
            grantPendingResult(receiver, codes[index])
            receiver.onReceive(app, intent)
        }
    }

    /**
     * The framework rejects setResultCode outside a live dispatch ("Call while result is not
     * pending"); the ordered-broadcast plumbing that would normally install the PendingResult is
     * not part of what this test exercises, so install one via reflection (ordered hint on, as
     * the platform's sent-intent broadcast is ordered).
     */
    private fun grantPendingResult(receiver: android.content.BroadcastReceiver, code: Int) {
        // android-all versions differ on the PendingResult ctor arity (6/7/8 args); pick any
        // (int, String, Bundle, boolean...) one and fill positional defaults.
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
                else -> null // String resultData / Bundle extras / IBinder token
            }
        }.toTypedArray()
        val pending = ctor.newInstance(*args)
        val field = android.content.BroadcastReceiver::class.java.getDeclaredField("mPendingResult")
        field.isAccessible = true
        field.set(receiver, pending)
    }

    @Test
    fun singlePartShortTextIsOneMultipartSendAndOkReceiptMapsToSent() = runBlocking {
        val transport = PlatformSmsTransport(context)
        val deferred = sendScope().async(start = CoroutineStart.UNDISPATCHED) {
            transport.send(request(recipient = "555-0001"))
        }
        val params = multipartParams()

        // 形态锚定(SmsSender.sendInternal:247-290 + W1b §3.6):单 part 也走 multipart 调用。
        assertEquals(listOf("hello engine"), params.parts)
        assertEquals("5550001", params.destinationAddress) // stripSeparators(SmsSender.java:204)
        assertNull(params.scAddress)
        assertEquals(1, params.sentIntents.size)
        assertNull(params.deliveryIntents[0]) // 交付报告默认关
        val sent = Shadows.shadowOf(params.sentIntents[0])
        assertTrue(sent.isImmutable) // SmsSender.java:270-275
        assertEquals(Uri.parse("content://sms/1"), sent.savedIntent.data)
        assertEquals(0, sent.savedIntent.getIntExtra(PlatformSmsTransport.EXTRA_PART_ID, -1))

        fireReceipts(params.sentIntents, listOf(Activity.RESULT_OK))
        assertEquals(SendOutcome.SENT, awaitOutcome(deferred))
    }

    @Test
    fun longTextDividesIntoPartsOnOneMultipartSend() = runBlocking {
        val transport = PlatformSmsTransport(context)
        val longText = buildString { repeat(200) { append('x') } }
        val deferred = sendScope().async(start = CoroutineStart.UNDISPATCHED) {
            transport.send(request(text = longText))
        }
        val params = multipartParams()

        assertEquals(2, params.parts.size)
        // partId 约定:多 part 从 1 计(SmsSender.java:257)。
        assertEquals(1, Shadows.shadowOf(params.sentIntents[0]).savedIntent
            .getIntExtra(PlatformSmsTransport.EXTRA_PART_ID, -1))
        assertEquals(2, Shadows.shadowOf(params.sentIntents[1]).savedIntent
            .getIntExtra(PlatformSmsTransport.EXTRA_PART_ID, -1))

        fireReceipts(params.sentIntents, listOf(Activity.RESULT_OK, Activity.RESULT_OK))
        assertEquals(SendOutcome.SENT, awaitOutcome(deferred))
    }

    @Test
    fun carrierSplitConfigSendsOneTextMessagePerPart() = runBlocking {
        val transport = PlatformSmsTransport(context, separateMultipart = { true })
        val longText = buildString { repeat(200) { append('x') } }
        val deferred = sendScope().async(start = CoroutineStart.UNDISPATCHED) {
            transport.send(request(text = longText))
        }
        val params = textParams() // separate-messages 分支(SmsSender.java:280-286)
        assertEquals("5550001", params.destinationAddress)
        assertNull(shadowSms(3).lastSentMultipartTextMessageParams)

        // Shadow 只保留最后一次 sendTextMessage 的参数;partId 闸由 intent extra 驱动,
        // 构造两个 part 的回执(partId 1/2)完成两次挂起。
        val last = Shadows.shadowOf(params.sentIntent).savedIntent
        assertEquals(2, last.getIntExtra(PlatformSmsTransport.EXTRA_PART_ID, -1))
        val app = context.applicationContext as Application
        val receiver = Shadows.shadowOf(app).registeredReceivers
            .last { it.intentFilter.hasAction(PlatformSmsTransport.ACTION_SENT) }.broadcastReceiver
        for (partId in intArrayOf(1, 2)) {
            val intent = Intent(last)
                .putExtra(PlatformSmsTransport.EXTRA_PART_ID, partId)
            grantPendingResult(receiver, Activity.RESULT_OK)
            receiver.onReceive(app, intent)
        }
        assertEquals(SendOutcome.SENT, awaitOutcome(deferred))
    }

    @Test
    fun serviceCenterIsPassedThroughAndSubIdRidesTheSentIntent() = runBlocking {
        val transport = PlatformSmsTransport(context)
        val deferred = sendScope().async(start = CoroutineStart.UNDISPATCHED) {
            transport.send(request(serviceCenter = "+15550009999", subId = 3))
        }
        val params = multipartParams(subId = 3)
        assertEquals("+15550009999", params.scAddress)
        assertEquals(3, Shadows.shadowOf(params.sentIntents[0]).savedIntent
            .getIntExtra(PlatformSmsTransport.EXTRA_SUB_ID, -1))
        fireReceipts(params.sentIntents, listOf(Activity.RESULT_OK))
        assertEquals(SendOutcome.SENT, awaitOutcome(deferred))
    }

    @Test
    fun highestFailureLevelAcrossPartsWinsTheOutcome() = runBlocking {
        val transport = PlatformSmsTransport(context)
        val longText = buildString { repeat(200) { append('x') } }
        val deferred = sendScope().async(start = CoroutineStart.UNDISPATCHED) {
            transport.send(request(text = longText))
        }
        val params = multipartParams()
        // part1 OK + part2 RADIO_OFF → PERMANENT 胜出(SendResult.setHighestFailureLevel)。
        fireReceipts(
            params.sentIntents,
            listOf(Activity.RESULT_OK, SmsManager.RESULT_ERROR_RADIO_OFF),
        )
        assertEquals(SendOutcome.FAILED_PERMANENT, awaitOutcome(deferred))
    }

    @Test
    fun receiptResultCodesMapThroughTheLegacyFailureLevels() {
        // SmsSender.getFailureLevel(SmsSender.java:105-119)+ MmsUtils.java:2139-2150 三值收编。
        assertEquals(SendOutcome.SENT, PlatformSmsTransport.outcomeOf(listOf(Activity.RESULT_OK)))
        assertEquals(
            SendOutcome.FAILED_RETRY,
            PlatformSmsTransport.outcomeOf(listOf(SmsManager.RESULT_ERROR_NO_SERVICE)),
        )
        assertEquals(
            SendOutcome.FAILED_PERMANENT,
            PlatformSmsTransport.outcomeOf(listOf(SmsManager.RESULT_ERROR_RADIO_OFF)),
        )
        assertEquals(
            SendOutcome.FAILED_PERMANENT,
            PlatformSmsTransport.outcomeOf(listOf(SmsManager.RESULT_ERROR_GENERIC_FAILURE)),
        )
        assertEquals(
            SendOutcome.FAILED_PERMANENT,
            PlatformSmsTransport.outcomeOf(listOf(999)), // 未知码
        )
    }

    @Test
    fun emptyDestinationFailsPermanentWithoutTouchingThePlatform() {
        val transport = PlatformSmsTransport(context)
        assertEquals(
            SendOutcome.FAILED_PERMANENT,
            runBlocking { transport.send(request(recipient = "   ")) },
        )
        assertNull(shadowSms().lastSentMultipartTextMessageParams)
        assertNull(shadowSms().lastSentTextMessageParams)
    }

    // ------------------------------------------------------------------
    // S6/C6:DELIVERED 回执收口(sink 消费;不阻塞 sent 闸)
    // ------------------------------------------------------------------

    @Test
    fun deliveryReceiptFiresSinkWithoutBlockingTheSentGate() = runBlocking {
        // 记录型 sink(uri, resultCode, subId, format)——消费语义归 DeliveryReportProcessor
        // (其双回写在 DeliveryReportProcessorTest),此处只锁"收到即交 sink + 闸不受扰"。
        val reports =
            Collections.synchronizedList(mutableListOf<Quadruple<String, Int, Int, String?>>())
        val transport = PlatformSmsTransport(context, deliveryReportSink = { uri, code, subId, format ->
            reports.add(Quadruple(uri, code, subId, format))
        })
        val deferred = sendScope().async(start = CoroutineStart.UNDISPATCHED) {
            transport.send(request(deliveryReportRequired = true))
        }
        val params = multipartParams()

        // 开启偏好 → 最后一 part 挂 DELIVERED PendingIntent(immutable,data=subId/partId 齐)。
        assertEquals(1, params.deliveryIntents.size)
        val delivered = Shadows.shadowOf(params.deliveryIntents[0])
        assertTrue(delivered.isImmutable)
        assertEquals(Uri.parse("content://sms/1"), delivered.savedIntent.data)
        assertEquals(0, delivered.savedIntent.getIntExtra(PlatformSmsTransport.EXTRA_PART_ID, -1))
        assertEquals(-1, delivered.savedIntent.getIntExtra(PlatformSmsTransport.EXTRA_SUB_ID, -1))

        // 先派 DELIVERED 回执(resultCode = 平台回填的 TP-Status 原始字节,format 照平台
        // 在 intent 上补 "format" extra 的形态):sent 闸必须保持挂起(不阻塞)。
        val app = context.applicationContext as Application
        val deliveredIntent = Intent(delivered.savedIntent).putExtra("format", "3gpp2")
        val deliveredReceiver = Shadows.shadowOf(app).registeredReceivers
            .last { it.intentFilter.hasAction(PlatformSmsTransport.ACTION_DELIVERED) }
            .broadcastReceiver
        grantPendingResult(deliveredReceiver, 64) // 任意原始状态字节,透传即可
        deliveredReceiver.onReceive(app, deliveredIntent)

        assertEquals(
            listOf(Quadruple("content://sms/1", 64, -1, "3gpp2")),
            reports.toList(),
        )
        assertTrue("DELIVERED must not complete the sent gate", deferred.isActive)

        // sent 回执补齐 → 发送闭环照旧。
        fireReceipts(params.sentIntents, listOf(Activity.RESULT_OK))
        assertEquals(SendOutcome.SENT, awaitOutcome(deferred))
    }

    @Test
    fun deliveredReceiptWithDefaultNoopSinkIsHarmless() = runBlocking {
        // 缺省构造(默认 no-op sink):DELIVERED 回执被静默忽略、发送闭环零破坏
        // (既有引擎/传输器测试零改的保底形态)。
        val transport = PlatformSmsTransport(context)
        val deferred = sendScope().async(start = CoroutineStart.UNDISPATCHED) {
            transport.send(request(deliveryReportRequired = true))
        }
        val params = multipartParams()
        fireReceipts(listOf(params.deliveryIntents[0]!!), listOf(64))
        fireReceipts(params.sentIntents, listOf(Activity.RESULT_OK))
        assertEquals(SendOutcome.SENT, awaitOutcome(deferred))
    }

    /** 四元组(测试局部记录用;避免为单测引依赖)。 */
    private data class Quadruple<A, B, C, D>(val first: A, val second: B, val third: C, val fourth: D)
}
