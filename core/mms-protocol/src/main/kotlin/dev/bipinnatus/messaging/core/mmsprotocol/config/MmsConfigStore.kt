package dev.bipinnatus.messaging.core.mmsprotocol.config

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.content.res.XmlResourceParser
import android.os.Bundle
import android.telephony.CarrierConfigManager
import android.telephony.SmsManager
import android.telephony.SubscriptionManager
import android.telephony.TelephonyManager
import android.util.Log
import androidx.core.content.ContextCompat
import dev.bipinnatus.messaging.core.mmsprotocol.config.ApnsXmlProcessor.Companion.canonicalizeMccMnc

/**
 * 按订阅的 MMS carrier 配置库(phase-4 Z1 票面 ④)。收编两条旧链:
 *  - **装载时序/叠加顺序** = BugleCarrierConfigValuesLoader.loadLocked(BugleCarrierConfigValuesLoader.java:92-98):
 *    先 res/xml/mms_config.xml(按订阅 mcc/mnc 的 createConfigurationContext,
 *    :122-134 loadFromResources),再系统 SmsManager.getCarrierConfigValues 整包覆盖
 *    (:106-114 loadFromSystem);按订阅缓存 + 失效重载(MmsConfig.load 的
 *    "clear + loader.reset + 逐订阅 loader.get",MmsConfig.java:143-159)。
 *  - **缓存失效** = CarrierConfigManager.ACTION_CARRIER_CONFIG_CHANGED 广播触发重载
 *    (BugleApplication.registerCarrierConfigChangeReceiver,BugleApplication.java:152-161)。
 *
 * 与旧面差异(登记):旧 MmsConfig.get 对失效订阅回退 sFallback(MmsConfig.java:113-126),
 * 本库对未装载订阅走惰性装载(同 BugleCarrierConfigValuesLoader.get 的缓存语义,
 * BugleCarrierConfigValuesLoader.java:57-74)——装载失败时返回空 Bundle,各 getter 取
 * 与旧一致的默认值,外部可观察行为相同。
 *
 * UA/UAProf 收编自 BugleUserAgentInfoLoader.loadLocked(BugleUserAgentInfoLoader.java:75-90):
 * TelephonyManager.getMmsUserAgent/getMmsUAProfUrl,UA 空时回退注入的 fallbackUa
 * (旧为 "Bugle/<version>",版本号取 VersionUtil 属 :app 面 → Z2 装配注入,见报告集成清单),
 * UAProfUrl 空时回退旧 Gservices 默认值(BugleGservicesKeys.MMS_UA_PROFILE_URL_DEFAULT,
 * BugleGservicesKeys.java:97-98)。
 */
class MmsConfigStore(
    context: Context,
    /** UA 空值回退(见类 KDoc;生产装配注入 "Bugle/<simpleVersionName>" 对齐旧码)。 */
    private val fallbackUserAgent: () -> String = { DEFAULT_USER_AGENT_PREFIX },
) {
    private val appContext: Context = context.applicationContext

    /** 按订阅缓存(BugleCarrierConfigValuesLoader.mValuesCache 的同型,SparseArray)。 */
    private val valuesCache = android.util.SparseArray<Bundle>()

    private val carrierConfigReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            Log.i(TAG, "Carrier config changed. Reloading MMS config.") // BugleApplication.java:156
            invalidate()
        }
    }

    init {
        // BugleApplication.java:152-160 的同型注册(RECEIVER_EXPORTED 对齐旧
        // Context.RECEIVER_EXPORTED/*UNAUDITED*/ 注记)。
        ContextCompat.registerReceiver(
            appContext,
            carrierConfigReceiver,
            IntentFilter(CarrierConfigManager.ACTION_CARRIER_CONFIG_CHANGED),
            ContextCompat.RECEIVER_EXPORTED,
        )
    }

    /** 清缓存重载(MmsConfig.load 的 loader.reset() + map clear,MmsConfig.java:144-147)。 */
    @Synchronized
    fun invalidate() {
        valuesCache.clear()
    }

    /**
     * 取订阅的有效配置(res+xml 底 + 系统覆盖;加载顺序见类 KDoc)。subId 经
     * [effectiveSubId] 归一化(PhoneUtils.getEffectiveSubId 同源)。
     */
    fun values(subId: Int): Bundle {
        val realSubId = effectiveSubId(subId)
        synchronized(this) {
            valuesCache.get(realSubId)?.let { return it }
            val values = Bundle()
            valuesCache.put(realSubId, values)
            loadLocked(realSubId, values)
            return values
        }
    }

    /** BugleCarrierConfigValuesLoader.loadLocked(:92-98):资源底 + 系统覆盖。 */
    private fun loadLocked(realSubId: Int, values: Bundle) {
        loadFromResources(realSubId, values)
        loadFromSystem(realSubId, values)
    }

    /** BugleCarrierConfigValuesLoader.loadFromSystem(:106-114):系统值整包覆盖。 */
    private fun loadFromSystem(realSubId: Int, values: Bundle) {
        try {
            val systemValues = SmsManager.getSmsManagerForSubscriptionId(realSubId)
                .carrierConfigValues
            if (systemValues != null) {
                values.putAll(systemValues)
            }
        } catch (e: Exception) {
            Log.w(TAG, "Calling system getCarrierConfigValues exception", e)
        }
    }

    /** BugleCarrierConfigValuesLoader.loadFromResources(:122-134)。 */
    private fun loadFromResources(realSubId: Int, values: Bundle) {
        val subContext = subDepContext(realSubId)
        val resId = subContext.resources.getIdentifier(
            MMS_CONFIG_RESOURCE_NAME, "xml", appContext.packageName,
        )
        if (resId == 0) {
            Log.w(TAG, "Can not find mms_config.xml") // 旧 NotFoundException 分支,:131-133
            return
        }
        try {
            subContext.resources.getXml(resId).use { parser ->
                ApnsXmlProcessor.get(parser)
                    .setMmsConfigHandler { _, key, value, type ->
                        update(values, type, key, value)
                    }
                    .process()
            }
        } catch (e: android.content.res.Resources.NotFoundException) {
            Log.w(TAG, "Can not find mms_config.xml")
        }
    }

    /**
     * 订阅相关 Context(BugleCarrierConfigValuesLoader.getSubDepContext :143-157;mcc/mnc
     * 取自 SubscriptionManager.getActiveSubscriptionInfo,PhoneUtils.getMccMnc 同源
     * PhoneUtils.java:142-152)。订阅缺失 → 双 0 → 回退应用默认配置的 mcc/mnc。
     */
    private fun subDepContext(realSubId: Int): Context {
        val mccMnc = mccMncOf(realSubId)
        val mcc = mccMnc[0]
        val mnc = mccMnc[1]
        val subConfig = Configuration()
        if (mcc == 0 && mnc == 0) {
            val config = appContext.resources.configuration
            subConfig.mcc = config.mcc
            subConfig.mnc = config.mnc
        } else {
            subConfig.mcc = mcc
            subConfig.mnc = mnc
        }
        return appContext.createConfigurationContext(subConfig)
    }

    private fun mccMncOf(realSubId: Int): IntArray {
        val result = intArrayOf(0, 0)
        try {
            val info = appContext.getSystemService(SubscriptionManager::class.java)
                ?.getActiveSubscriptionInfo(realSubId)
            if (info != null) {
                result[0] = info.mcc
                result[1] = info.mnc
            }
        } catch (e: SecurityException) {
            Log.w(TAG, "getActiveSubscriptionInfo denied; using default mcc/mnc", e)
        }
        return result
    }

    /**
     * 载入订阅的有效 subId:DEFAULT(-1)→ 平台默认短信订阅;仍为负 → -1。
     * (PhoneUtils.getEffectiveSubId,PhoneUtils.java:193-197;MmsConfig.get 的调用序
     * MmsConfig.java:114 同源。)
     */
    fun effectiveSubId(subId: Int): Int {
        var effective = subId
        if (effective == DEFAULT_SELF_SUB_ID) {
            effective = SmsManager.getDefaultSmsSubscriptionId()
        }
        if (effective < 0) {
            effective = DEFAULT_SELF_SUB_ID
        }
        return effective
    }

    // ---- 类型化 getter(值语义与旧 MmsConfig 逐条同源,行号见各条) ----

    /** 旧 MmsConfig.getSupportMmsContentDisposition(MmsConfig.java:275-278)。 */
    fun supportMmsContentDisposition(subId: Int): Boolean =
        values(subId).getBoolean(
            MmsConfigKeys.CONFIG_SUPPORT_MMS_CONTENT_DISPOSITION,
            MmsConfigKeys.CONFIG_SUPPORT_MMS_CONTENT_DISPOSITION_DEFAULT,
        )

    /** 旧 MmsConfig.getMaxMessageSize(MmsConfig.java:176-179)。 */
    fun maxMessageSize(subId: Int): Int =
        values(subId).getInt(
            MmsConfigKeys.CONFIG_MAX_MESSAGE_SIZE,
            MmsConfigKeys.CONFIG_MAX_MESSAGE_SIZE_DEFAULT,
        )

    /** 旧 MmsConfig.getMaxImageWidth(MmsConfig.java:207-210)。 */
    fun maxImageWidth(subId: Int): Int =
        values(subId).getInt(
            MmsConfigKeys.CONFIG_MAX_IMAGE_WIDTH,
            MmsConfigKeys.CONFIG_MAX_IMAGE_WIDTH_DEFAULT,
        )

    /** 旧 MmsConfig.getMaxImageHeight(MmsConfig.java:202-205)。 */
    fun maxImageHeight(subId: Int): Int =
        values(subId).getInt(
            MmsConfigKeys.CONFIG_MAX_IMAGE_HEIGHT,
            MmsConfigKeys.CONFIG_MAX_IMAGE_HEIGHT_DEFAULT,
        )

    /** 旧 MmsConfig.getRecipientLimit(MmsConfig.java:212-215;S2 选人人数上限数据源)。 */
    fun recipientLimit(subId: Int): Int =
        values(subId).getInt(
            MmsConfigKeys.CONFIG_RECIPIENT_LIMIT,
            MmsConfigKeys.CONFIG_RECIPIENT_LIMIT_DEFAULT,
        )

    /** 旧 MmsConfig.getTransIdEnabled(MmsConfig.java:192-195)。 */
    fun transIdEnabled(subId: Int): Boolean =
        values(subId).getBoolean(
            MmsConfigKeys.CONFIG_ENABLED_TRANS_ID,
            MmsConfigKeys.CONFIG_ENABLED_TRANS_ID_DEFAULT,
        )

    /** 旧 MmsConfig.getNotifyWapMMSC(MmsConfig.java:240-243)。 */
    fun notifyWapMmsc(subId: Int): Boolean =
        values(subId).getBoolean(
            MmsConfigKeys.CONFIG_ENABLED_NOTIFY_WAP_MMSC,
            MmsConfigKeys.CONFIG_ENABLED_NOTIFY_WAP_MMSC_DEFAULT,
        )

    /** httpSocketTimeout(HttpMmsHttpClient 的 callTimeout;CarrierConfigValuesLoader.java:135-139 默认)。 */
    fun httpSocketTimeout(subId: Int): Int =
        values(subId).getInt(
            MmsConfigKeys.CONFIG_HTTP_SOCKET_TIMEOUT,
            MmsConfigKeys.CONFIG_HTTP_SOCKET_TIMEOUT_DEFAULT,
        )

    /** httpParams(HttpMmsHttpClient 额外头;CarrierConfigValuesLoader.java:180-187 默认)。 */
    fun httpParams(subId: Int): String? =
        values(subId).getString(MmsConfigKeys.CONFIG_HTTP_PARAMS, MmsConfigKeys.CONFIG_HTTP_PARAMS_DEFAULT)

    /** uaProfTagName(HttpMmsHttpClient 的 UAProf 头名;:175-179 默认)。 */
    fun uaProfTagName(subId: Int): String =
        values(subId).getString(
            MmsConfigKeys.CONFIG_UA_PROF_TAG_NAME,
            MmsConfigKeys.CONFIG_UA_PROF_TAG_NAME_DEFAULT,
        ) ?: MmsConfigKeys.CONFIG_UA_PROF_TAG_NAME_DEFAULT

    /** supportHttpCharsetHeader(:110-114 默认)。 */
    fun supportHttpCharsetHeader(subId: Int): Boolean =
        values(subId).getBoolean(
            MmsConfigKeys.CONFIG_SUPPORT_HTTP_CHARSET_HEADER,
            MmsConfigKeys.CONFIG_SUPPORT_HTTP_CHARSET_HEADER_DEFAULT,
        )

    /** naiSuffix(:193-198 默认)。 */
    fun naiSuffix(subId: Int): String? =
        values(subId).getString(MmsConfigKeys.CONFIG_NAI_SUFFIX, MmsConfigKeys.CONFIG_NAI_SUFFIX_DEFAULT)

    /**
     * 用户代理(BugleUserAgentInfoLoader.loadLocked :75-85):TelephonyManager 值优先,
     * 空回退注入的 fallback(生产装配对齐旧 "Bugle/<simpleVersionName>")。TelephonyManager
     * 异常(Robolectric/JVM 无 telephony 服务)同样回退 —— 旧码 loadLocked 无防御但只在
     * 真机运行,此处按等价失败语义收编。
     */
    fun userAgent(): String {
        return try {
            val ua = telephonyManager().mmsUserAgent
            if (!ua.isNullOrEmpty()) ua else fallbackUserAgent()
        } catch (e: Exception) {
            fallbackUserAgent()
        }
    }

    /** UAProf URL(:75-89):TelephonyManager 值优先,空回退旧 Gservices 默认。 */
    fun uaProfUrl(): String? {
        return try {
            val url = telephonyManager().mmsUAProfUrl
            if (!url.isNullOrEmpty()) url else MMS_UA_PROFILE_URL_DEFAULT
        } catch (e: Exception) {
            MMS_UA_PROFILE_URL_DEFAULT
        }
    }

    private fun telephonyManager(): TelephonyManager =
        appContext.getSystemService(TelephonyManager::class.java)

    companion object {
        private const val TAG: String = "MmsConfigStore"

        /** 旧 ParticipantData.DEFAULT_SELF_SUB_ID = MmsManager.DEFAULT_SUB_ID = -1。 */
        const val DEFAULT_SELF_SUB_ID: Int = -1

        /** 旧 R.xml.mms_config 的资源名(BugleCarrierConfigValuesLoader.java:126)。 */
        const val MMS_CONFIG_RESOURCE_NAME: String = "mms_config"

        /** 旧 UA 回退前缀(BugleUserAgentInfoLoader.java:33)。 */
        const val DEFAULT_USER_AGENT_PREFIX: String = "Bugle/"

        /** 旧 BugleGservicesKeys.MMS_UA_PROFILE_URL_DEFAULT(BugleGservicesKeys.java:97-98)。 */
        const val MMS_UA_PROFILE_URL_DEFAULT: String =
            "http://www.gstatic.com/android/sms/mms_ua_profile.xml"

        /**
         * Bundle 写入器:移植 BugleCarrierConfigValuesLoader.update(:167-181)——
         * 按 type(int/bool/string)落键,数字解析失败记日志丢弃(旧码同语义)。
         */
        fun update(values: Bundle, type: String?, key: String?, value: String?) {
            if (key == null) return
            try {
                when (type) {
                    MmsConfigKeys.KEY_TYPE_INT -> values.putInt(key, value!!.toInt())
                    MmsConfigKeys.KEY_TYPE_BOOL -> values.putBoolean(key, value!!.toBoolean())
                    MmsConfigKeys.KEY_TYPE_STRING -> values.putString(key, value)
                }
            } catch (e: NumberFormatException) {
                Log.w(TAG, "Add carrier values: invalid $key,$value,$type")
            }
        }
    }
}
