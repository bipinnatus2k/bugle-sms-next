package com.android.messaging.datamodel

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Bundle
import android.telephony.SmsManager
import android.util.Log
import com.android.messaging.util.LogUtil
import com.android.messaging.util.MediaMetadataRetrieverWrapper
import com.android.messaging.Factory
import com.android.messaging.datamodel.BugleDatabaseOperations
import com.android.messaging.datamodel.DataModel
import com.android.messaging.datamodel.data.MessageData
import com.android.messaging.datamodel.data.ParticipantData
import com.android.messaging.mmslib.pdu.PduPersister
import com.android.messaging.datamodel.action.LegacyMmsOperationsImpl
import com.android.messaging.sms.BugleUserAgentInfoLoader
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import dev.bipinnatus.messaging.core.mmsprotocol.config.MmsConfigStore
import dev.bipinnatus.messaging.core.mmsprotocol.di.MmsConfigOverridesSource
import dev.bipinnatus.messaging.core.mmsprotocol.di.MmsMediaDurationSource
import dev.bipinnatus.messaging.core.mmsprotocol.di.MmsUserAgentSource
import dev.bipinnatus.messaging.core.data.mms.LegacyMmsOperations
import dev.bipinnatus.messaging.core.mmsprotocol.pdu.PduPersisterBridge
import android.support.v7.mms.pdu.GenericPdu
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Z2(phase-4 MMS 引擎翻转)的 :app 侧装配:legacy 操作缝的真绑定。结构与 Y4 的
 * `LegacySmsReceiveModule.kt` 同型——本文件是**新翻转面的组成部分(加法)**,不是被
 * 绞杀的旧代码;非 AOSP `src/` 树,已在本报告申报。
 *
 * 绑定面(z1-report §6 集成清单的落地):
 *  - [PduPersisterBridgeImpl] → `PduPersisterBridge`:mmslib PduPersister.persist 的接缝
 *    真实现(Z1 默认空绑定null 的替换,@BindsOptionalOf 机制见 MmsProtocolModule KDoc);
 *  - [MmsConfigOverridesSourceImpl] → `MmsConfigOverridesSource`:平台轨 configOverrides
 *    (MmsManager.computeOverridesLocked 的移植:caller-vs-system delta + UA/UAProf);
 *  - [MmsUserAgentSourceImpl] → `MmsUserAgentSource`:版本化 UA 回退
 *    (BugleUserAgentInfoLoader = TelephonyManager 值优先 + "Bugle/<simpleVersionName>");
 *  - [MmsMediaDurationSourceImpl] → `MmsMediaDurationSource`:SMIL dur 的媒体时长
 *    (MediaMetadataRetriever,旧 getMediaDurationMs);
 *  - [LegacyMmsOperationsImpl] → `LegacyMmsOperations`:S12 收窄后的残余面(telephony
 *    读取/媒体预处理/偏好读/UI 收尾;bugle_db 半边已下沉 :core:data MmsPlaceholderWriter)。
 */
@Module
@InstallIn(SingletonComponent::class)
abstract class LegacyMmsModule {

    @Binds
    abstract fun pduPersisterBridge(impl: PduPersisterBridgeImpl): PduPersisterBridge

    @Binds
    abstract fun mmsConfigOverridesSource(impl: MmsConfigOverridesSourceImpl): MmsConfigOverridesSource

    @Binds
    abstract fun mmsUserAgentSource(impl: MmsUserAgentSourceImpl): MmsUserAgentSource

    @Binds
    abstract fun mmsMediaDurationSource(impl: MmsMediaDurationSourceImpl): MmsMediaDurationSource

    @Binds
    abstract fun legacyMmsOperations(impl: LegacyMmsOperationsImpl): LegacyMmsOperations
}

/** mmslib PduPersister.persist 的接缝真实现(z1-report §6.1;preOpenedFiles 恒 null)。 */
@Singleton
class PduPersisterBridgeImpl @Inject constructor(
    @ApplicationContext private val context: Context,
) : PduPersisterBridge {
    override fun persist(pdu: GenericPdu, uri: Uri, subId: Int, subPhoneNumber: String?): Uri? =
        PduPersister.getPduPersister(context).persist(pdu, uri, subId, subPhoneNumber, null)
}

/**
 * 平台轨 configOverrides 源(MmsManager.computeOverridesLocked,MmsManager.java:152-179
 * 的移植;Z1 期间缺省空 Bundle 的接线补齐)。caller 值取 [MmsConfigStore](Z1 对
 * BugleCarrierConfigValuesLoader 的等价收编:res+xml 底 + 系统叠加),UA/UAProf 取
 * [BugleUserAgentInfoLoader](活代码,与 initMmsLib 注入 MmsManager 的同一实现)。
 */
@Singleton
class MmsConfigOverridesSourceImpl @Inject constructor(
    @ApplicationContext private val context: Context,
    private val configStore: MmsConfigStore,
) : MmsConfigOverridesSource {

    private val userAgentLoader by lazy { BugleUserAgentInfoLoader(context) }

    override fun overrides(subId: Int): Bundle {
        val overrides = Bundle()
        // system 裸值(computeOverridesLocked :160)
        val systemValues: Bundle? = try {
            SmsManager.getSmsManagerForSubscriptionId(configStore.effectiveSubId(subId))
                .getCarrierConfigValues()
        } catch (e: Exception) {
            null
        }
        // caller 值(Bugle res+xml+系统叠加;MmsConfigStore = BugleCarrierConfigValuesLoader
        // 的等价库,见 z1-report §1)
        val callerValues = configStore.values(subId)
        if (systemValues != null && callerValues != null) {
            computeConfigDelta(systemValues, callerValues, overrides)
        } else if (systemValues == null && callerValues != null) {
            overrides.putAll(callerValues) // :164-167
        }
        // UA/UAProf overrides(:174-179)
        overrides.putString(android.support.v7.mms.UserAgentInfoLoader.CONFIG_USER_AGENT, userAgentLoader.getUserAgent())
        overrides.putString(android.support.v7.mms.UserAgentInfoLoader.CONFIG_UA_PROF_URL, userAgentLoader.getUAProfUrl())
        return overrides
    }

    /** MmsManager.computeConfigDelta(MmsManager.java:209-226)的逐语句移植。 */
    private fun computeConfigDelta(
        systemValues: Bundle,
        callerValues: Bundle,
        delta: Bundle,
    ) {
        for (key in callerValues.keySet()) {
            val callerValue = callerValues.get(key)
            val systemValue = systemValues.get(key)
            if ((callerValue != null && systemValue != null && callerValue != systemValue) ||
                (callerValue != null && systemValue == null) ||
                (callerValue == null && systemValue != null)
            ) {
                when {
                    callerValue == null || callerValue is String ->
                        delta.putString(key, callerValue as String?)
                    callerValue is Int -> delta.putInt(key, callerValue)
                    callerValue is Boolean -> delta.putBoolean(key, callerValue)
                }
            }
        }
    }
}

/** 版本化 UA 源(z1-report §6.3):BugleUserAgentInfoLoader = "Bugle/<simpleVersionName>" 回退。 */
@Singleton
class MmsUserAgentSourceImpl @Inject constructor(
    @ApplicationContext private val context: Context,
) : MmsUserAgentSource {

    private val loader by lazy { BugleUserAgentInfoLoader(context) }

    override fun userAgent(subId: Int): String? = loader.getUserAgent()

    override fun uaProfUrl(subId: Int): String? = loader.getUAProfUrl()
}

/** SMIL dur 的媒体时长源(旧 MmsUtils.getMediaDurationMs,MmsUtils.java:389-407 的搬移)。 */
@Singleton
class MmsMediaDurationSourceImpl @Inject constructor() : MmsMediaDurationSource {

    override fun durationMs(
        subId: Int,
        dataUri: Uri,
        contentType: String,
        defaultDurationMs: Int,
    ): Int {
        val retriever = MediaMetadataRetrieverWrapper()
        return try {
            retriever.setDataSource(dataUri)
            retriever.extractInteger(MediaMetadataRetriever.METADATA_KEY_DURATION, defaultDurationMs)
        } catch (e: IOException) {
            LogUtil.i(LogUtil.BUGLE_TAG, "Error extracting duration from $dataUri", e)
            defaultDurationMs
        } finally {
            retriever.release()
        }
    }
}
