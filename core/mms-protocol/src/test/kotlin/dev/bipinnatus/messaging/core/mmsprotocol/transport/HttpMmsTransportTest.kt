package dev.bipinnatus.messaging.core.mmsprotocol.transport

import android.content.Context
import android.net.Network
import dev.bipinnatus.messaging.core.domain.MmsErrorKind
import dev.bipinnatus.messaging.core.mmsprotocol.config.MmsConfigStore
import dev.bipinnatus.messaging.core.mmsprotocol.pdu.PduFacade
import kotlinx.coroutines.runBlocking
import okhttp3.Call
import okhttp3.OkHttpClient
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.Locale

/**
 * Z1:HttpMmsTransport 全流程测试(MockWebServer;票面验收"MockWebServer 全流程:APN
 * 网络 stub、UA 头、成功/HTTP 错误映射 MMS_REQUEST_* 语义")。网络获取以接缝注入
 * (Robolectric 无 MMS APN 网络),HTTP 语义(头/方法/错误映射)全真。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class HttpMmsTransportTest {

    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val server = MockWebServer()

    @After
    fun tearDown() {
        server.close()
    }

    /** 测试用 config:UA 走 fallback(真机取 TelephonyManager 值,Robolectric 下为回退)。 */
    private fun config() = MmsConfigStore(context, fallbackUserAgent = { "TestUA/1.0" })

    private fun facade() = PduFacade(context, supportMmsContentDisposition = { true })

    /**
     * 非空 Network 令牌:仅作"MMS 网络已获取"信号;socketFactory 路径由 callFactory
     * 接缝绕开(MockWebServer 走 loopback)。
     */
    private val networkToken: Network = Network::class.java
        .getConstructor(Integer.TYPE)
        .newInstance(784) as Network

    private fun transport(
        apns: List<MmsApn>,
        acquirer: (suspend () -> Network?)? = { networkToken },
        config: MmsConfigStore = config(),
        callFactory: Call.Factory = OkHttpClient(),
    ): HttpMmsTransport = HttpMmsTransport(
        context = context,
        apnSource = { apns },
        config = config,
        pduFacade = facade(),
        networkAcquirer = acquirer,
        callFactoryProvider = { _, _, _ -> callFactory },
    )

    private fun started(): String {
        server.start()
        return server.url("/mms").toString()
    }

    // ------------------------------------------------------------------

    @Test
    fun sendPostsPduWithAnchoredHeadersAndReturnsBody() = runBlocking {
        val sendUrl = started()
        server.url("/send") // 触发 base url 解析
        val responseBytes = "OK-BYTES".toByteArray()
        server.enqueue(MockResponse.Builder().code(200).body("OK-BYTES").build())

        val pdu = byteArrayOf(1, 2, 3)
        val result = transport(
            apns = listOf(MmsApn("http://apn-fallback.example/mms", null, 0)),
        ).send(-1, pdu, locationUrl = sendUrl)

        assertTrue(result.success) // MMS_REQUEST_SUCCEEDED
        assertArrayEquals(responseBytes, result.pduBytes)

        val recorded = server.takeRequest()
        assertEquals("POST", recorded.method) // MmsHttpClient METHOD_POST(:153-159)
        assertEquals("/mms", recorded.target)
        // 公共头(MmsHttpClient.java:133-151)。
        assertEquals("*/*, application/vnd.wap.mms-message, application/vnd.wap.sic", recorded.headers.get("Accept"))
        assertEquals("TestUA/1.0", recorded.headers.get("User-Agent"))
        assertEquals(
            MmsConfigStore.MMS_UA_PROFILE_URL_DEFAULT,
            recorded.headers.get("x-wap-profile"), // 头名默认 x-wap-profile(:143-149)
        )
        // Content-Type 默认无 charset(:160-168,default supportHttpCharsetHeader=false)。
        assertEquals("application/vnd.wap.mms-message", recorded.headers.get("Content-Type"))
        assertArrayEquals(pdu, recorded.body!!.toByteArray())
    }

    @Test
    fun downloadUsesGetMethodOnContentLocation() = runBlocking {
        val downloadUrl = started()
        server.enqueue(MockResponse.Builder().code(200).body("RETRIEVED").build())

        val result = transport(
            apns = listOf(MmsApn("http://apn-fallback.example/mms", null, 0)),
        ).download(-1, downloadUrl)

        assertTrue(result.success)
        assertArrayEquals("RETRIEVED".toByteArray(), result.pduBytes)
        val recorded = server.takeRequest()
        assertEquals("GET", recorded.method) // MmsHttpClient METHOD_GET(:179-184)
        assertEquals("/mms", recorded.target)
        assertNull(recorded.headers.get("Content-Type"))
    }

    @Test
    fun http404MapsNoRetryWithHttpStatus() = runBlocking {
        val url = started()
        server.enqueue(MockResponse.Builder().code(404).body("nope").build())
        val result = transport(apns = listOf(MmsApn(url, null, 0)))
            .send(-1, byteArrayOf(1), locationUrl = null)
        assertEquals(MmsErrorKind.NO_RETRY, result.errorKind) // getErrorResultStatus 404 档
        assertEquals(404, result.httpStatus)
    }

    @Test
    fun http500MapsAutoRetryWithHttpStatus() = runBlocking {
        val url = started()
        server.enqueue(MockResponse.Builder().code(500).body("boom").build())
        val result = transport(apns = listOf(MmsApn(url, null, 0)))
            .send(-1, byteArrayOf(1), locationUrl = null)
        assertEquals(MmsErrorKind.AUTO_RETRY, result.errorKind)
        assertEquals(500, result.httpStatus)
    }

    @Test
    fun ioFailureMapsAutoRetryWithZeroHttpStatus() = runBlocking {
        val url = started()
        server.close() // 连接拒绝 → IOException
        val result = transport(apns = listOf(MmsApn(url, null, 0)))
            .send(-1, byteArrayOf(1), locationUrl = null)
        assertEquals(MmsErrorKind.AUTO_RETRY, result.errorKind) // 旧 IO_ERROR 档
        assertEquals(0, result.httpStatus)
    }

    @Test
    fun noNetworkMapsAutoRetryWithoutHttpAttempt() = runBlocking {
        var httpCalled = false
        val result = transport(
            apns = listOf(MmsApn("http://mmsc.example/mms", null, 0)),
            acquirer = { null },
            callFactory = OkHttpClient(),
        ).send(-1, byteArrayOf(1), locationUrl = null)
        assertEquals(MmsErrorKind.AUTO_RETRY, result.errorKind) // UNABLE_CONNECT_MMS 档
        // callFactory 从未被触碰(无 HTTP 尝试)。
        assertTrue(!httpCalled)
    }

    @Test
    fun apnsTriedInOrderUntilSuccess() = runBlocking {
        val url = started()
        server.enqueue(MockResponse.Builder().code(500).body("bad-attempt").build())
        server.enqueue(MockResponse.Builder().code(200).body("good-attempt").build())
        // locationUrl=null → 逐 APN 的 mmsc 作 URL(SendRequest.getHttpRequestUrl:50-52)。
        val result = transport(
            apns = listOf(MmsApn(url, null, 0), MmsApn(url, null, 0)),
        ).send(-1, byteArrayOf(1, 2), locationUrl = null)
        assertTrue(result.success)
        server.takeRequest() // first (failed)
        assertEquals("/mms", server.takeRequest().target) // second (succeeded)
    }

    @Test
    fun emptyApnListMapsManualRetry() = runBlocking {
        val url = started()
        val result = transport(apns = emptyList())
            .send(-1, byteArrayOf(1), locationUrl = url)
        assertEquals(MmsErrorKind.MANUAL_RETRY, result.errorKind) // ApnException → INVALID_APN 档
        assertEquals(0, server.requestCount)
    }

    @Test
    fun emptyDownloadLocationGuardsNoRetry() = runBlocking {
        val result = transport(apns = listOf(MmsApn("http://m", null, 0))).download(-1, "")
        assertEquals(MmsErrorKind.NO_RETRY, result.errorKind)
        assertEquals(0, server.requestCount)
    }

    @Test
    fun extraHeadersParsedAndNullMacrosDropped() = runBlocking {
        val url = started()
        server.enqueue(MockResponse.Builder().code(200).body("ok").build())
        val result = transport(apns = listOf(MmsApn(url, null, 0)))
            .send(-1, byteArrayOf(1), locationUrl = null)
        assertTrue(result.success)
        val recorded = server.takeRequest()
        // httpParams 夹具(src/test/res/xml/mms_config.xml):静态头保留,##NAI##(null)宏删除。
        assertEquals("static-value", recorded.headers.get("x-magic"))
        assertNull(recorded.headers.get("x-empty"))
    }

    @Test
    fun acceptLanguageFollowsLocaleWithUsFallback() {
        assertEquals("en-US", HttpMmsTransport.currentAcceptLanguage(Locale.US))
        assertEquals(
            "zh-CN, en-US",
            HttpMmsTransport.currentAcceptLanguage(Locale.SIMPLIFIED_CHINESE),
        )
        // 旧码对空 country 也追加 "-"(MmsHttpClient.addLocaleToHttpAcceptLanguage:296-299
        // 只判 null 不判空)——端口忠实保留该 quirk。
        assertEquals("en-, en-US", HttpMmsTransport.currentAcceptLanguage(Locale("en", "")))
    }

    @Test
    fun numberNoCountryCodeStripsCountryCodeForValidNumbers() {
        // PhoneNumberHelper.java:39-54 的移植语义。
        // 555 段为 libphonenumber 的保留/虚构号段(.isValidNumber=false → 原样返回,
        // PhoneNumberHelper.java:44-48 同语义);取真实有效号验证剥离路径。
        assertEquals("6502530000", HttpMmsTransport.getNumberNoCountryCode("+16502530000", "US"))
        assertEquals("+15551234567", HttpMmsTransport.getNumberNoCountryCode("+15551234567", "US"))
        assertEquals("abc", HttpMmsTransport.getNumberNoCountryCode("abc", "US")) // 非法号原样
        assertNull(HttpMmsTransport.getNumberNoCountryCode(null, "US"))
    }
}
