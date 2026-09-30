package dev.bipinnatus.messaging.core.mmsprotocol.transport

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.telephony.SubscriptionManager
import android.text.TextUtils
import android.util.Base64
import android.util.Log
import com.google.i18n.phonenumbers.NumberParseException
import com.google.i18n.phonenumbers.PhoneNumberUtil
import dev.bipinnatus.messaging.core.domain.MmsErrorKind
import dev.bipinnatus.messaging.core.domain.MmsResult
import dev.bipinnatus.messaging.core.domain.MmsTransport
import dev.bipinnatus.messaging.core.mmsprotocol.config.MmsConfigStore
import dev.bipinnatus.messaging.core.mmsprotocol.config.MmsConfigKeys
import dev.bipinnatus.messaging.core.mmsprotocol.pdu.PduFacade
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Call
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.lang.reflect.Method
import java.net.InetSocketAddress
import java.net.Proxy
import java.nio.charset.StandardCharsets
import java.util.Locale
import java.util.concurrent.TimeUnit
import java.util.regex.Pattern

/**
 * HTTP 语义失败(内部控制流用,映射见 [HttpMmsTransport.toMmsResult])。
 * @param httpStatus 0 = 非 HTTP 语义(网络/无 APN 等),对齐平台 EXTRA_MMS_HTTP_STATUS 缺省。
 */
private class MmsHttpFailure(
    val httpStatus: Int = 0,
    message: String? = null,
    cause: Throwable? = null,
) : Exception(message, cause)

/**
 * [MmsTransport] 的自建 HTTP 兜底实现(Z1 票面 ②,ADR-0003 双轨的兜底轨):
 * OkHttp + ConnectivityManager.requestNetwork(MMS APN)。Kotlin 化移植
 * android.support.v7.mms 的 MmsHttpClient + MmsNetworkManager + MmsRequest/SendRequest/
 * DownloadRequest 执行序(旧类为死代码链,已随本票删除,见 z1-report 死代码清单;
 * 其行为面按下述锚点逐条收编)。
 *
 * ## 语义锚点(逐条对照旧码)
 *  - **网络获取**:`requestNetwork(TRANSPORT_CELLULAR + NET_CAPABILITY_MMS)` 挂起等
 *    onAvailable/onUnavailable —— 替代旧 MmsNetworkManager 的
 *    startUsingNetworkFeature(TYPE_MOBILE, "enableMMS") 反射 + CONNECTIVITY_ACTION
 *    等待循环(MmsNetworkManager.java:126-178, 296-309);默认获取超时沿用旧
 *    DEFAULT_NETWORK_ACQUIRE_TIMEOUT_MS = 180s(MmsNetworkManager.java:58)。获取失败
 *    → AUTO_RETRY(旧 MMS_ERROR_UNABLE_CONNECT_MMS 档,MmsRequest.java:182-184 →
 *    getErrorResultStatus MmsSender.java:287-289)。
 *  - **APN 逐个尝试**:apnSource.apns(null) 列表逐个尝试,成功即 setSuccess 并中断,
 *    全败抛最后异常(旧 MmsRequest.execute 的 for-APN 循环,MmsRequest.java:137-178);
 *    空 APN 列表 → MANUAL_RETRY(旧 ApnException → MMS_ERROR_INVALID_APN,:144-146,
 *    179-181 → getErrorResultStatus :290-294)。
 *  - **URL 选择**:locationUrl 非空用之,否则 APN mmsc(SendRequest.getHttpRequestUrl,
 *    SendRequest.java:50-52)。
 *  - **代理**:APN 带 mmsproxy 时以 HTTP 代理直连(MmsHttpClient.execute :122-125 的
 *    Proxy 构造;port 缺省 80 由 Apn 校验保证)。
 *  - **公共头**:Accept 头(常量值见 HEADER_VALUE_ACCEPT,MmsHttpClient.java:63-64)、
 *    Accept-Language(locale + 非 US 追加 en-US,MmsHttpClient.getCurrentAcceptLanguage
 *    :256-301)、User-Agent、UAProf 头(头名按 uaProfTagName 配置,:143-149)。
 *  - **额外头**:mms_config httpParams "h:v|h:v" + ##LINE1##/##LINE1NOCOUNTRYCODE##/
 *    ##NAI## 宏替换(MmsHttpClient.addExtraHeaders/resolveMacro/getHttpParamMacro,
 *    :303-387;LINE1=本机号,LINE1NOCOUNTRYCODE=libphonenumber 国家码剥离
 *    [PhoneNumberHelper.getNumberNoCountryCode,PhoneNumberHelper.java:39-54 移植],
 *    NAI=隐藏 API + naiSuffix 后 Base64,:433-482,反射失败 → 宏删除)。
 *  - **POST(发送)**:请求体 = PDU;空 PDU → 失败(:154-157);Content-Type 按
 *    supportHttpCharsetHeader 决定是否带 "; charset=utf-8"(:160-168)。
 *  - **GET(下载)**:无请求体(:179-184)。
 *  - **响应**:非 2xx → HTTP 失败带状态码(:192-194);2xx → 读全 body(:195-206);
 *    超时 = httpSocketTimeout 配置(:130-132,默认 60s)。
 *  - **错误归并**(getErrorResultStatus,MmsSender.java:284-304 的 HTTP 轨):IO 失败 →
 *    AUTO_RETRY(IO_ERROR 档);HTTP 失败 → 404 ? NO_RETRY : AUTO_RETRY
 *    (HTTP_FAILURE 档);未知 → MANUAL_RETRY。
 *  - **错误 APN 识别**(isWrongApnResponse,MmsRequest.java:212-236):仅 POST——响应若
 *    为 M-Send.conf 且 responseStatus ∈ {ERROR_SENDING_ADDRESS_UNRESOLVED,
 *    ERROR_PERMANENT_SENDING_ADDRESS_UNRESOLVED} 视为该 APN 失败,尝试下一个。
 *  - **配置取键**:沿用旧 HTTP 轨的默认订阅键(MmsRequest.java:125 的
 *    `carrierConfigValuesLoader.get(DEFAULT_SUB_ID)`;差异登记 z1-report)。
 */
class HttpMmsTransport(
    context: Context,
    private val apnSource: MmsApnSource,
    private val config: MmsConfigStore,
    private val pduFacade: PduFacade,
    /** MMS 网络获取超时(默认 180s = MmsNetworkManager.java:58;测试注入短值)。 */
    private val networkAcquireTimeoutMs: Long = DEFAULT_NETWORK_ACQUIRE_TIMEOUT_MS,
    /** 网络获取接缝(测试注入;null → 默认 requestNetwork 实现,见 acquireNetwork)。 */
    private val networkAcquirer: (suspend () -> Network?)? = null,
    /** Call 工厂接缝(测试注入;null → 默认按 network/proxy/timeout 构建 OkHttpClient)。 */
    private val callFactoryProvider: ((network: Network?, proxy: Proxy?, callTimeoutMs: Long) -> Call.Factory)? = null,
) : MmsTransport {

    private val appContext: Context = context.applicationContext

    override suspend fun send(subId: Int, pdu: ByteArray, locationUrl: String?): MmsResult {
        return execute(method = METHOD_POST, subId = subId, urlOverride = locationUrl, requestBody = pdu)
    }

    override suspend fun download(subId: Int, contentLocation: String): MmsResult {
        // 空地址与平台轨同卫兵(MmsUtils.java:1606-1610 → NO_RETRY)。
        if (contentLocation.isEmpty()) {
            Log.e(TAG, "Download from empty content location URL")
            return MmsResult(MmsErrorKind.NO_RETRY)
        }
        return execute(method = METHOD_GET, subId = subId, urlOverride = contentLocation, requestBody = null)
    }

    /** 旧 MmsRequest.execute(MmsRequest.java:117-199)+ MmsHttpClient.execute 的合并时序。 */
    private suspend fun execute(
        method: String,
        subId: Int,
        urlOverride: String?,
        requestBody: ByteArray?,
    ): MmsResult {
        if (method == METHOD_POST && (requestBody == null || requestBody.isEmpty())) {
            Log.e(TAG, "HTTP: empty pdu") // MmsHttpClient.java:154-157
            return MmsResult(MmsErrorKind.NO_RETRY)
        }
        // 配置取键:旧 HTTP 轨恒用默认订阅(MmsRequest.java:125)。
        val mmsConfig = config.values(MmsConfigStore.DEFAULT_SELF_SUB_ID)
        val userAgent = config.userAgent()
        val uaProfUrl = config.uaProfUrl()

        // 1. MMS 网络(旧 networkManager.acquireNetwork(),失败 → UNABLE_CONNECT_MMS 档)。
        val network = acquireNetworkOrDefault()
            ?: return MmsResult(MmsErrorKind.AUTO_RETRY, httpStatus = 0)

        // 2. APN 列表(旧 apnSettingsLoader.get(apnName);apnName 不可得 → null,见类 KDoc)。
        val apns = apnSource.apns(null)
        if (apns.isEmpty()) {
            Log.e(TAG, "MmsRequest: APN failure (no valid APN)") // MmsRequest.java:143-146
            return MmsResult(MmsErrorKind.MANUAL_RETRY)
        }

        // 3. 逐 APN 尝试(旧 for 循环,MmsRequest.java:151-178)。
        var lastFailure: MmsHttpFailure? = null
        for (apn in apns) {
            Log.i(TAG, "Using APN [MMSC=${apn.mmsc}, PROXY=${apn.mmsProxy}, PORT=${apn.mmsProxyPort}]")
            try {
                val url = if (!TextUtils.isEmpty(urlOverride)) urlOverride!! else apn.mmsc
                val proxy = if (!TextUtils.isEmpty(apn.mmsProxy)) {
                    Proxy(Proxy.Type.HTTP, InetSocketAddress(apn.mmsProxy, apn.mmsProxyPort))
                } else {
                    Proxy.NO_PROXY
                }
                val callFactory = callFactoryOrDefault(
                    network, proxy,
                    mmsConfig.getInt(
                        MmsConfigKeys.CONFIG_HTTP_SOCKET_TIMEOUT,
                        MmsConfigKeys.CONFIG_HTTP_SOCKET_TIMEOUT_DEFAULT,
                    ).toLong(),
                )
                val response = performHttp(
                    callFactory, url, method, requestBody, mmsConfig, userAgent, uaProfUrl,
                )
                // 错误 APN 识别(仅 POST 有 SendConf 形状的响应;旧 isWrongApnResponse 对
                // 非-send 响应恒 false,MmsRequest.java:212-236)。
                if (method == METHOD_POST && isWrongApnResponse(response, subId)) {
                    throw MmsHttpFailure(0, "Invalid sending address")
                }
                apn.setSuccess()
                return MmsResult(MmsErrorKind.NONE, pduBytes = response)
            } catch (e: MmsHttpFailure) {
                Log.w(TAG, "HTTP or network failure", e)
                lastFailure = e
            } catch (e: Exception) {
                Log.w(TAG, "HTTP or network failure", e)
                lastFailure = MmsHttpFailure(0, e.message, e)
            }
        }
        return toMmsResult(lastFailure ?: MmsHttpFailure(0, "no APN attempted"))
    }

    /** MmsHttpClient.execute(:113-223)的 OkHttp 化。 */
    private fun performHttp(
        callFactory: Call.Factory,
        urlString: String,
        method: String,
        pdu: ByteArray?,
        mmsConfig: android.os.Bundle,
        userAgent: String,
        uaProfUrl: String?,
    ): ByteArray {
        // ------- COMMON HEADERS(MmsHttpClient.java:133-151) -------
        val requestBuilder = Request.Builder().url(urlString)
            .header(HEADER_ACCEPT, HEADER_VALUE_ACCEPT)
            .header(HEADER_ACCEPT_LANGUAGE, currentAcceptLanguage(Locale.getDefault()))
            .header(HEADER_USER_AGENT, userAgent)
        val uaProfTagName = mmsConfig.getString(
            MmsConfigKeys.CONFIG_UA_PROF_TAG_NAME,
            MmsConfigKeys.CONFIG_UA_PROF_TAG_NAME_DEFAULT,
        ) ?: MmsConfigKeys.CONFIG_UA_PROF_TAG_NAME_DEFAULT
        if (uaProfUrl != null) {
            requestBuilder.header(uaProfTagName, uaProfUrl)
        }
        addExtraHeaders(requestBuilder, mmsConfig)
        when (method) {
            METHOD_POST -> {
                if (pdu == null || pdu.isEmpty()) {
                    throw MmsHttpFailure(0, "Sending empty PDU") // :154-157
                }
                val contentType =
                    if (mmsConfig.getBoolean(
                            MmsConfigKeys.CONFIG_SUPPORT_HTTP_CHARSET_HEADER,
                            MmsConfigKeys.CONFIG_SUPPORT_HTTP_CHARSET_HEADER_DEFAULT,
                        )
                    ) {
                        HEADER_VALUE_CONTENT_TYPE_WITH_CHARSET
                    } else {
                        HEADER_VALUE_CONTENT_TYPE_WITHOUT_CHARSET
                    }
                requestBuilder.post(
                    pdu.toRequestBody(contentType.toMediaType()),
                )
            }
            METHOD_GET -> requestBuilder.get()
            else -> throw MmsHttpFailure(0, "Invalid method $method") // checkMethod :241-245
        }
        val response: Response = try {
            callFactory.newCall(requestBuilder.build()).execute()
        } catch (e: IOException) {
            throw MmsHttpFailure(0, "HTTP: IO failure", e) // :215-217
        }
        val bytes: ByteArray = response.use { resp ->
            if (resp.code / 100 != 2) {
                // :192-194
                throw MmsHttpFailure(resp.code, "HTTP: ${resp.code} ${resp.message}")
            }
            val body = resp.body ?: throw MmsHttpFailure(0, "HTTP: empty body")
            val byteOut = ByteArrayOutputStream()
            try {
                body.byteStream().use { input ->
                    val buf = ByteArray(4096)
                    while (true) {
                        val count = input.read(buf)
                        if (count <= 0) break
                        byteOut.write(buf, 0, count)
                    }
                }
            } catch (e: IOException) {
                throw MmsHttpFailure(0, "HTTP: IO failure", e)
            }
            byteOut.toByteArray()
        }
        return bytes
    }

    /** MmsRequest.isWrongApnResponse(MmsRequest.java:212-236);解析异常按 false(旧 catch
     *  RuntimeException;Robolectric 的 android-all 开启 assert,畸形响应抛 AssertionError,
     *  真机语义等价于解析失败 → 同处置 false,收编差异登记 z1-report)。 */
    private fun isWrongApnResponse(response: ByteArray, subId: Int): Boolean {
        if (response.isNotEmpty()) {
            try {
                val sendConf = pduFacade.parseSendConf(response, subId)
                if (sendConf != null) {
                    val responseStatus = sendConf.responseStatus
                    return responseStatus == PduHeadersRef.RESPONSE_STATUS_ERROR_SENDING_ADDRESS_UNRESOLVED ||
                        responseStatus ==
                        PduHeadersRef.RESPONSE_STATUS_ERROR_PERMANENT_SENDING_ADDRESS_UNRESOLVED
                }
            } catch (e: RuntimeException) {
                Log.w(TAG, "Parsing response failed", e)
            } catch (e: AssertionError) {
                // Robolectric 侧 assert 开启(见方法 KDoc)。
                Log.w(TAG, "Parsing response failed", e)
            }
        }
        return false
    }

    /** 平台错误码语义归并(getErrorResultStatus 的 HTTP 轨,见类 KDoc 末条)。 */
    private fun toMmsResult(failure: MmsHttpFailure): MmsResult = MmsResult(
        when {
            failure.httpStatus == 404 -> MmsErrorKind.NO_RETRY
            failure.httpStatus != 0 -> MmsErrorKind.AUTO_RETRY
            else -> MmsErrorKind.AUTO_RETRY // IO/网络语义(旧 IO_ERROR 档)
        },
        httpStatus = failure.httpStatus,
    )

    // ------------------------------------------------------------------
    // 网络获取(requestNetwork)
    // ------------------------------------------------------------------

    /** 接缝分流:测试注入优先,否则默认 requestNetwork 实现。 */
    private suspend fun acquireNetworkOrDefault(): Network? =
        networkAcquirer?.invoke() ?: defaultAcquireNetwork()

    /** 接缝分流:测试注入优先,否则默认 OkHttpClient。 */
    private fun callFactoryOrDefault(network: Network?, proxy: Proxy?, callTimeoutMs: Long): Call.Factory =
        callFactoryProvider?.invoke(network, proxy, callTimeoutMs)
            ?: defaultCallFactory(network, proxy, callTimeoutMs)

    /**
     * ConnectivityManager.requestNetwork(TRANSPORT_CELLULAR + NET_CAPABILITY_MMS)挂起
     * 获取 MMS 网络;超时/不可用 → null。ADR-0003 的"requestNetwork 申请 MMS APN";
     * 取代旧 startUsingNetworkFeature 反射(MmsNetworkManager.java:296-309)。
     */
    private suspend fun defaultAcquireNetwork(): Network? {
        val connectivityManager =
            appContext.getSystemService(ConnectivityManager::class.java) ?: return null
        val request = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_CELLULAR)
            .addCapability(NetworkCapabilities.NET_CAPABILITY_MMS)
            .build()
        val deferred = CompletableDeferred<Network?>()
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                deferred.complete(network)
            }

            override fun onUnavailable() {
                deferred.complete(null)
            }
        }
        return try {
            try {
                connectivityManager.requestNetwork(request, callback)
            } catch (e: Exception) {
                Log.e(TAG, "requestNetwork failed", e)
                return null
            }
            withTimeoutOrNull(networkAcquireTimeoutMs) { deferred.await() }
        } finally {
            try {
                connectivityManager.unregisterNetworkCallback(callback)
            } catch (e: Exception) {
                // 未注册/已反注册 — 无害。
            }
        }
    }

    // ------------------------------------------------------------------
    // 额外头 + 宏(MmsHttpClient.java:303-387 的移植)
    // ------------------------------------------------------------------

    /** addExtraHeaders(:347-365):httpParams "h:v|h:v" 解析 + 宏替换。 */
    private fun addExtraHeaders(builder: Request.Builder, mmsConfig: android.os.Bundle) {
        val extraHttpParams = mmsConfig.getString(
            MmsConfigKeys.CONFIG_HTTP_PARAMS,
            MmsConfigKeys.CONFIG_HTTP_PARAMS_DEFAULT,
        )
        if (!TextUtils.isEmpty(extraHttpParams)) {
            for (paramPair in extraHttpParams!!.split("|")) {
                val splitPair = paramPair.split(":", limit = 2)
                if (splitPair.size == 2) {
                    val name = splitPair[0].trim()
                    val value = resolveMacro(splitPair[1].trim(), mmsConfig)
                    if (!TextUtils.isEmpty(name) && !TextUtils.isEmpty(value)) {
                        builder.header(name, value!!)
                    }
                }
            }
        }
    }

    /** resolveMacro(:311-337):##NAME## 模式;值为 null 的宏直接删除(旧码同语义)。 */
    private fun resolveMacro(value: String?, mmsConfig: android.os.Bundle): String? {
        if (TextUtils.isEmpty(value)) {
            return value
        }
        val matcher = MACRO_P.matcher(value!!)
        var nextStart = 0
        var replaced: StringBuilder? = null
        while (matcher.find()) {
            if (replaced == null) {
                replaced = StringBuilder()
            }
            val matchedStart = matcher.start()
            if (matchedStart > nextStart) {
                replaced.append(value.substring(nextStart, matchedStart))
            }
            val macroValue = getHttpParamMacro(matcher.group(1), mmsConfig)
            if (macroValue != null) {
                replaced.append(macroValue)
            }
            nextStart = matcher.end()
        }
        if (replaced != null && nextStart < value.length) {
            replaced.append(value.substring(nextStart))
        }
        return replaced?.toString() ?: value
    }

    /** getHttpParamMacro(:375-387):LINE1 / LINE1NOCOUNTRYCODE / NAI。 */
    private fun getHttpParamMacro(macro: String?, mmsConfig: android.os.Bundle): String? = when (macro) {
        MACRO_LINE1 -> selfNumber()
        MACRO_LINE1NOCOUNTRYCODE -> getNumberNoCountryCode(selfNumber(), simOrLocaleCountry())
        MACRO_NAI -> encodedNai(
            mmsConfig.getString(
                MmsConfigKeys.CONFIG_NAI_SUFFIX,
                MmsConfigKeys.CONFIG_NAI_SUFFIX_DEFAULT,
            ) ?: MmsConfigKeys.CONFIG_NAI_SUFFIX_DEFAULT,
        )
        else -> null
    }

    /** getSelfNumber(:394-403):默认短信订阅的 SubscriptionInfo.number。 */
    private fun selfNumber(): String? {
        return try {
            val info = subscriptionManager()?.getActiveSubscriptionInfo(
                SmsManagerRef.getDefaultSmsSubscriptionId(),
            )
            info?.number
        } catch (e: SecurityException) {
            null
        }
    }

    /** getSimOrLocaleCountry(:410-423)。 */
    private fun simOrLocaleCountry(): String? {
        var country: String? = null
        try {
            country = subscriptionManager()
                ?.getActiveSubscriptionInfo(SmsManagerRef.getDefaultSmsSubscriptionId())
                ?.countryIso
        } catch (e: SecurityException) {
            // 走 locale 兜底。
        }
        return if (!TextUtils.isEmpty(country)) country!!.uppercase() else Locale.getDefault().country
    }

    private fun subscriptionManager(): SubscriptionManager? =
        appContext.getSystemService(SubscriptionManager::class.java)

    /**
     * getEncodedNai(:433-482):隐藏 API getSlotIndex/getNai 经反射(失败 → null →
     * 宏删除),naiSuffix 追加后 Base64(NO_WRAP)。
     */
    private fun encodedNai(naiSuffix: String?): String? {
        var nai = naiBySystemApi(slotIndex(MmsConfigStore.DEFAULT_SELF_SUB_ID))
        if (!TextUtils.isEmpty(nai)) {
            if (!TextUtils.isEmpty(naiSuffix)) {
                nai = nai + naiSuffix
            }
            val encoded = Base64.encode(
                nai!!.toByteArray(StandardCharsets.UTF_8), Base64.NO_WRAP,
            )
            return String(encoded, StandardCharsets.UTF_8)
        }
        return null
    }

    /** getSlotId(:454-464,反射 SubscriptionManager.getSlotIndex)。 */
    private fun slotIndex(subId: Int): Int = try {
        val method: Method = SubscriptionManager::class.java
            .getMethod("getSlotIndex", Integer.TYPE)
        (method.invoke(null, subId) as Int)
    } catch (e: Exception) {
        Log.w(TAG, "SubscriptionManager.getSlotIndex failed $e")
        -1
    }

    /** getNaiBySystemApi(:472-482,反射 TelephonyManager.getNai)。 */
    private fun naiBySystemApi(slotId: Int): String? = try {
        val method: Method = appContext.getSystemService(android.telephony.TelephonyManager::class.java)
            .javaClass.getMethod("getNai", Integer.TYPE)
        method.invoke(
            appContext.getSystemService(android.telephony.TelephonyManager::class.java),
            slotId,
        ) as String?
    } catch (e: Exception) {
        Log.w(TAG, "TelephonyManager.getNai failed $e")
        null
    }

    companion object {
        private const val TAG: String = "HttpMmsTransport"

        const val METHOD_POST: String = "POST" // MmsHttpClient.java:54-55
        const val METHOD_GET: String = "GET"

        /** 旧 DEFAULT_NETWORK_ACQUIRE_TIMEOUT_MS(MmsNetworkManager.java:58)。 */
        const val DEFAULT_NETWORK_ACQUIRE_TIMEOUT_MS: Long = 180_000L

        private const val HEADER_ACCEPT: String = "Accept"
        private const val HEADER_ACCEPT_LANGUAGE: String = "Accept-Language"
        private const val HEADER_USER_AGENT: String = "User-Agent"
        private const val HEADER_VALUE_ACCEPT: String =
            "*/*, application/vnd.wap.mms-message, application/vnd.wap.sic" // :63-64
        private const val HEADER_VALUE_CONTENT_TYPE_WITH_CHARSET: String =
            "application/vnd.wap.mms-message; charset=utf-8" // :66-67
        private const val HEADER_VALUE_CONTENT_TYPE_WITHOUT_CHARSET: String =
            "application/vnd.wap.mms-message" // :68-69

        private const val MACRO_LINE1: String = "LINE1" // :74-75
        private const val MACRO_LINE1NOCOUNTRYCODE: String = "LINE1NOCOUNTRYCODE" // :76-77
        private const val MACRO_NAI: String = "NAI" // :78-79

        private val MACRO_P: Pattern = Pattern.compile("##(\\S+)##") // :303

        private const val ACCEPT_LANG_FOR_US_LOCALE: String = "en-US" // :247

        /** 默认 Call 工厂:network socketFactory(缺省内置)+ 可选代理 + callTimeout。 */
        private fun defaultCallFactory(network: Network?, proxy: Proxy?, callTimeoutMs: Long): Call.Factory {
            val builder = OkHttpClient.Builder()
                .callTimeout(callTimeoutMs, TimeUnit.MILLISECONDS)
            proxy?.let { builder.proxy(it) }
            network?.let { builder.socketFactory(it.socketFactory) }
            return builder.build()
        }

        /**
         * getCurrentAcceptLanguage(:256-268):locale 化 + 非 US 追加 en-US。
         * 可见性 internal 供单测直验。
         */
        internal fun currentAcceptLanguage(locale: Locale): String {
            val buffer = StringBuilder()
            addLocaleToHttpAcceptLanguage(buffer, locale)
            if (Locale.US != locale) {
                if (buffer.isNotEmpty()) {
                    buffer.append(", ")
                }
                buffer.append(ACCEPT_LANG_FOR_US_LOCALE)
            }
            return buffer.toString()
        }

        /** convertObsoleteLanguageCodeToNew + addLocaleToHttpAcceptLanguage(:274-301)。 */
        private fun convertObsoleteLanguageCodeToNew(langCode: String?): String? = when (langCode) {
            "iw" -> "he" // Hebrew
            "in" -> "id" // Indonesian
            "ji" -> "yi" // Yiddish
            else -> langCode
        }

        private fun addLocaleToHttpAcceptLanguage(builder: StringBuilder, locale: Locale) {
            val language = convertObsoleteLanguageCodeToNew(locale.language)
            if (language != null) {
                builder.append(language)
                val country = locale.country
                if (country != null) {
                    builder.append("-")
                    builder.append(country)
                }
            }
        }

        /**
         * PhoneNumberHelper.getNumberNoCountryCode(PhoneNumberHelper.java:39-54 的移植):
         * libphonenumber 解析 + 合法性校验,取 NATIONAL 格式的数字部分;不可解析返回原号。
         * 可见性 internal 供单测直验。
         */
        internal fun getNumberNoCountryCode(number: String?, country: String?): String? {
            if (!TextUtils.isEmpty(number)) {
                val phoneNumberUtil = PhoneNumberUtil.getInstance()
                try {
                    val phoneNumber = phoneNumberUtil.parse(number, country)
                    if (phoneNumberUtil.isValidNumber(phoneNumber)) {
                        return phoneNumberUtil
                            .format(phoneNumber, PhoneNumberUtil.PhoneNumberFormat.NATIONAL)
                            .replace("\\D".toRegex(), "")
                    }
                } catch (e: NumberParseException) {
                    Log.w(TAG, "getNumberNoCountryCode: invalid number $e")
                }
            }
            return number
        }
    }
}

/** PduHeaders 常量的门面内引用(responseStatus 判定用;常量本体在编入的 pdu 资产)。 */
private object PduHeadersRef {
    const val RESPONSE_STATUS_ERROR_SENDING_ADDRESS_UNRESOLVED: Int =
        android.support.v7.mms.pdu.PduHeaders.RESPONSE_STATUS_ERROR_SENDING_ADDRESS_UNRESOLVED
    const val RESPONSE_STATUS_ERROR_PERMANENT_SENDING_ADDRESS_UNRESOLVED: Int =
        android.support.v7.mms.pdu.PduHeaders.RESPONSE_STATUS_ERROR_PERMANENT_SENDING_ADDRESS_UNRESOLVED
}

/** SmsManager.getDefaultSmsSubscriptionId 的引用收口(测试 shadow 友好)。 */
private object SmsManagerRef {
    fun getDefaultSmsSubscriptionId(): Int = android.telephony.SmsManager.getDefaultSmsSubscriptionId()
}
