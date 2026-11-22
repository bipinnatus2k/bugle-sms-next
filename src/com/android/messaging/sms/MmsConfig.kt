/*
 * Copyright (C) 2015 The Android Open Source Project
 * Copyright (C) 2024 The LineageOS Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.android.messaging.sms

import android.os.Bundle
import android.support.v7.mms.CarrierConfigValuesLoader
import android.telephony.SubscriptionInfo

import com.android.messaging.util.Assert
import com.android.messaging.util.BugleStaticContext
import com.android.messaging.util.LogUtil
import com.android.messaging.util.PhoneUtils

import java.util.HashMap
import java.util.concurrent.Executors

/**
 * MMS configuration.
 *
 * This is now a wrapper around the BugleCarrierConfigValuesLoader, which does
 * the actual loading and stores the values in a Bundle. This class provides getter
 * methods for values used in the app, which is easier to use than the raw loader
 * class.
 *
 * S7b L3.3: Java -> Kotlin 忠实搬移(键类型表/per-sub 配置缓存/fallback 语义原样;
 * MMS_REQUEST_* 等常量面与 get(subId) 失效回退逐行保留)。
 */
class MmsConfig private constructor(private val mSubId: Int, private val mValues: Bundle) {
    fun getSmsToMmsTextThreshold(): Int {
        return mValues.getInt(CarrierConfigValuesLoader.CONFIG_SMS_TO_MMS_TEXT_THRESHOLD,
            CarrierConfigValuesLoader.CONFIG_SMS_TO_MMS_TEXT_THRESHOLD_DEFAULT)
    }

    fun getSmsToMmsTextLengthThreshold(): Int {
        return mValues.getInt(CarrierConfigValuesLoader.CONFIG_SMS_TO_MMS_TEXT_LENGTH_THRESHOLD,
            CarrierConfigValuesLoader.CONFIG_SMS_TO_MMS_TEXT_LENGTH_THRESHOLD_DEFAULT)
    }

    fun getMaxMessageSize(): Int {
        return mValues.getInt(CarrierConfigValuesLoader.CONFIG_MAX_MESSAGE_SIZE,
            CarrierConfigValuesLoader.CONFIG_MAX_MESSAGE_SIZE_DEFAULT)
    }

    fun getTransIdEnabled(): Boolean {
        return mValues.getBoolean(CarrierConfigValuesLoader.CONFIG_ENABLED_TRANS_ID,
            CarrierConfigValuesLoader.CONFIG_ENABLED_TRANS_ID_DEFAULT)
    }

    fun getEmailGateway(): String? {
        return mValues.getString(CarrierConfigValuesLoader.CONFIG_EMAIL_GATEWAY_NUMBER,
            CarrierConfigValuesLoader.CONFIG_EMAIL_GATEWAY_NUMBER_DEFAULT)
    }

    fun getMaxImageHeight(): Int {
        return mValues.getInt(CarrierConfigValuesLoader.CONFIG_MAX_IMAGE_HEIGHT,
            CarrierConfigValuesLoader.CONFIG_MAX_IMAGE_HEIGHT_DEFAULT)
    }

    fun getMaxImageWidth(): Int {
        return mValues.getInt(CarrierConfigValuesLoader.CONFIG_MAX_IMAGE_WIDTH,
            CarrierConfigValuesLoader.CONFIG_MAX_IMAGE_WIDTH_DEFAULT)
    }

    fun getRecipientLimit(): Int {
        val limit = mValues.getInt(CarrierConfigValuesLoader.CONFIG_RECIPIENT_LIMIT,
            CarrierConfigValuesLoader.CONFIG_RECIPIENT_LIMIT_DEFAULT)
        return if (limit < 0) Integer.MAX_VALUE else limit
    }

    fun getMaxTextLimit(): Int {
        val max = mValues.getInt(CarrierConfigValuesLoader.CONFIG_MAX_MESSAGE_TEXT_SIZE,
            CarrierConfigValuesLoader.CONFIG_MAX_MESSAGE_TEXT_SIZE_DEFAULT)
        return if (max > -1) max else DEFAULT_MAX_TEXT_LENGTH
    }

    fun getMultipartSmsEnabled(): Boolean {
        return mValues.getBoolean(CarrierConfigValuesLoader.CONFIG_ENABLE_MULTIPART_SMS,
            CarrierConfigValuesLoader.CONFIG_ENABLE_MULTIPART_SMS_DEFAULT)
    }

    fun getSendMultipartSmsAsSeparateMessages(): Boolean {
        return mValues.getBoolean(
            CarrierConfigValuesLoader.CONFIG_SEND_MULTIPART_SMS_AS_SEPARATE_MESSAGES,
            CarrierConfigValuesLoader.CONFIG_SEND_MULTIPART_SMS_AS_SEPARATE_MESSAGES_DEFAULT)
    }

    fun getSMSDeliveryReportsEnabled(): Boolean {
        return mValues.getBoolean(CarrierConfigValuesLoader.CONFIG_ENABLE_SMS_DELIVERY_REPORTS,
            CarrierConfigValuesLoader.CONFIG_ENABLE_SMS_DELIVERY_REPORTS_DEFAULT)
    }

    fun getNotifyWapMMSC(): Boolean {
        return mValues.getBoolean(CarrierConfigValuesLoader.CONFIG_ENABLED_NOTIFY_WAP_MMSC,
            CarrierConfigValuesLoader.CONFIG_ENABLED_NOTIFY_WAP_MMSC_DEFAULT)
    }

    fun isAliasEnabled(): Boolean {
        return mValues.getBoolean(CarrierConfigValuesLoader.CONFIG_ALIAS_ENABLED,
            CarrierConfigValuesLoader.CONFIG_ALIAS_ENABLED_DEFAULT)
    }

    fun getAliasMinChars(): Int {
        return mValues.getInt(CarrierConfigValuesLoader.CONFIG_ALIAS_MIN_CHARS,
            CarrierConfigValuesLoader.CONFIG_ALIAS_MIN_CHARS_DEFAULT)
    }

    fun getAliasMaxChars(): Int {
        return mValues.getInt(CarrierConfigValuesLoader.CONFIG_ALIAS_MAX_CHARS,
            CarrierConfigValuesLoader.CONFIG_ALIAS_MAX_CHARS_DEFAULT)
    }

    fun getAllowAttachAudio(): Boolean {
        return mValues.getBoolean(CarrierConfigValuesLoader.CONFIG_ALLOW_ATTACH_AUDIO,
            CarrierConfigValuesLoader.CONFIG_ALLOW_ATTACH_AUDIO_DEFAULT)
    }

    fun getMaxSubjectLength(): Int {
        return mValues.getInt(CarrierConfigValuesLoader.CONFIG_MAX_SUBJECT_LENGTH,
            CarrierConfigValuesLoader.CONFIG_MAX_SUBJECT_LENGTH_DEFAULT)
    }

    fun getGroupMmsEnabled(): Boolean {
        return mValues.getBoolean(CarrierConfigValuesLoader.CONFIG_ENABLE_GROUP_MMS,
            CarrierConfigValuesLoader.CONFIG_ENABLE_GROUP_MMS_DEFAULT)
    }

    fun getSupportMmsContentDisposition(): Boolean {
        return mValues.getBoolean(CarrierConfigValuesLoader.CONFIG_SUPPORT_MMS_CONTENT_DISPOSITION,
            CarrierConfigValuesLoader.CONFIG_SUPPORT_MMS_CONTENT_DISPOSITION_DEFAULT)
    }

    fun getShowCellBroadcast(): Boolean {
        return mValues.getBoolean(CarrierConfigValuesLoader.CONFIG_CELL_BROADCAST_APP_LINKS,
            CarrierConfigValuesLoader.CONFIG_CELL_BROADCAST_APP_LINKS_DEFAULT)
    }

    fun getValue(key: String?): Any? {
        return mValues.get(key)
    }

    fun keySet(): MutableSet<String>? {
        return mValues.keySet()
    }

    fun update(type: String?, key: String?, value: String?) {
        BugleCarrierConfigValuesLoader.update(mValues, type, key, value)
    }

    companion object {
        private val TAG = LogUtil.BUGLE_TAG

        private const val DEFAULT_MAX_TEXT_LENGTH = 2000

        /*
         * Key types
         */
        const val KEY_TYPE_INT = "int"
        const val KEY_TYPE_BOOL = "bool"
        const val KEY_TYPE_STRING = "string"

        private val sKeyTypeMap = HashMap<String, String>()

        // A map that stores all MmsConfigs, one per active subscription. For pre-LMSim, this will
        // contain just one entry with the default self sub id; for LMSim and above, this will contain
        // all active sub ids but the default subscription id - the default subscription id will be
        // resolved to an active sub id during runtime.
        private val sSubIdToMmsConfigMap = HashMap<Int, MmsConfig>()

        // The fallback values
        private val sFallback = MmsConfig(PhoneUtils.DEFAULT_SELF_SUB_ID, Bundle())

        init {
            sKeyTypeMap[CarrierConfigValuesLoader.CONFIG_ENABLED_MMS] = KEY_TYPE_BOOL
            sKeyTypeMap[CarrierConfigValuesLoader.CONFIG_ENABLED_TRANS_ID] = KEY_TYPE_BOOL
            sKeyTypeMap[CarrierConfigValuesLoader.CONFIG_ENABLED_NOTIFY_WAP_MMSC] = KEY_TYPE_BOOL
            sKeyTypeMap[CarrierConfigValuesLoader.CONFIG_ALIAS_ENABLED] = KEY_TYPE_BOOL
            sKeyTypeMap[CarrierConfigValuesLoader.CONFIG_ALLOW_ATTACH_AUDIO] = KEY_TYPE_BOOL
            sKeyTypeMap[CarrierConfigValuesLoader.CONFIG_ENABLE_MULTIPART_SMS] = KEY_TYPE_BOOL
            sKeyTypeMap[CarrierConfigValuesLoader.CONFIG_ENABLE_SMS_DELIVERY_REPORTS] = KEY_TYPE_BOOL
            sKeyTypeMap[CarrierConfigValuesLoader.CONFIG_ENABLE_GROUP_MMS] = KEY_TYPE_BOOL
            sKeyTypeMap[CarrierConfigValuesLoader.CONFIG_SUPPORT_MMS_CONTENT_DISPOSITION] = KEY_TYPE_BOOL
            sKeyTypeMap[CarrierConfigValuesLoader.CONFIG_CELL_BROADCAST_APP_LINKS] = KEY_TYPE_BOOL
            sKeyTypeMap[CarrierConfigValuesLoader.CONFIG_SEND_MULTIPART_SMS_AS_SEPARATE_MESSAGES] = KEY_TYPE_BOOL
            sKeyTypeMap[CarrierConfigValuesLoader.CONFIG_ENABLE_MMS_READ_REPORTS] = KEY_TYPE_BOOL
            sKeyTypeMap[CarrierConfigValuesLoader.CONFIG_ENABLE_MMS_DELIVERY_REPORTS] = KEY_TYPE_BOOL
            sKeyTypeMap[CarrierConfigValuesLoader.CONFIG_SUPPORT_HTTP_CHARSET_HEADER] = KEY_TYPE_BOOL
            sKeyTypeMap[CarrierConfigValuesLoader.CONFIG_MAX_MESSAGE_SIZE] = KEY_TYPE_INT
            sKeyTypeMap[CarrierConfigValuesLoader.CONFIG_MAX_IMAGE_HEIGHT] = KEY_TYPE_INT
            sKeyTypeMap[CarrierConfigValuesLoader.CONFIG_MAX_IMAGE_WIDTH] = KEY_TYPE_INT
            sKeyTypeMap[CarrierConfigValuesLoader.CONFIG_RECIPIENT_LIMIT] = KEY_TYPE_INT
            sKeyTypeMap[CarrierConfigValuesLoader.CONFIG_HTTP_SOCKET_TIMEOUT] = KEY_TYPE_INT
            sKeyTypeMap[CarrierConfigValuesLoader.CONFIG_ALIAS_MIN_CHARS] = KEY_TYPE_INT
            sKeyTypeMap[CarrierConfigValuesLoader.CONFIG_ALIAS_MAX_CHARS] = KEY_TYPE_INT
            sKeyTypeMap[CarrierConfigValuesLoader.CONFIG_SMS_TO_MMS_TEXT_THRESHOLD] = KEY_TYPE_INT
            sKeyTypeMap[CarrierConfigValuesLoader.CONFIG_SMS_TO_MMS_TEXT_LENGTH_THRESHOLD] = KEY_TYPE_INT
            sKeyTypeMap[CarrierConfigValuesLoader.CONFIG_MAX_MESSAGE_TEXT_SIZE] = KEY_TYPE_INT
            sKeyTypeMap[CarrierConfigValuesLoader.CONFIG_MAX_SUBJECT_LENGTH] = KEY_TYPE_INT
            sKeyTypeMap[CarrierConfigValuesLoader.CONFIG_UA_PROF_TAG_NAME] = KEY_TYPE_STRING
            sKeyTypeMap[CarrierConfigValuesLoader.CONFIG_HTTP_PARAMS] = KEY_TYPE_STRING
            sKeyTypeMap[CarrierConfigValuesLoader.CONFIG_EMAIL_GATEWAY_NUMBER] = KEY_TYPE_STRING
            sKeyTypeMap[CarrierConfigValuesLoader.CONFIG_NAI_SUFFIX] = KEY_TYPE_STRING
            sKeyTypeMap[CarrierConfigValuesLoader.CONFIG_UA_PROF_URL] = KEY_TYPE_STRING
            sKeyTypeMap[CarrierConfigValuesLoader.CONFIG_USER_AGENT] = KEY_TYPE_STRING
        }

        /**
         * Retrieves the MmsConfig instance associated with the given `subId`
         */
        @JvmStatic
        fun get(subId: Int): MmsConfig {
            val realSubId = PhoneUtils.getDefault().getEffectiveSubId(subId)
            synchronized(sSubIdToMmsConfigMap) {
                val mmsConfig = sSubIdToMmsConfigMap[realSubId]
                if (mmsConfig == null) {
                    // The subId is no longer valid. Fall back to the default config.
                    LogUtil.e(LogUtil.BUGLE_TAG, "Get mms config failed: invalid subId. subId=" + subId +
                        ", real subId=" + realSubId +
                        ", map=" + sSubIdToMmsConfigMap.keys)
                    return sFallback
                }
                return mmsConfig
            }
        }

        /**
         * Same as load() but doing it using an async thread from SafeAsyncTask thread pool.
         *
         * S13③:加 context 形参——Factory 的 carrierConfigValuesLoader 缝随 Factory 四件
         * 消亡,loader 改由调用方传入的 context 在本体重建(三调用方 BugleApplication
         * 引导链/订阅变更监听/carrier receiver 均持 context;旧体取的 Factory 上下文与
         * 其同对象)。
         */
        @JvmStatic
        fun loadAsync(context: android.content.Context) {
            Executors.newSingleThreadExecutor().execute { load(context) }
        }

        /**
         * Reload the device and per-subscription settings.
         */
        @JvmStatic
        @Synchronized
        fun load(context: android.content.Context) {
            val loader = BugleCarrierConfigValuesLoader(context.applicationContext)
            // Rebuild the entire MmsConfig map.
            synchronized(sSubIdToMmsConfigMap) { sSubIdToMmsConfigMap.clear() }
            loader.reset()
            val subInfoRecords: List<SubscriptionInfo>? =
                PhoneUtils.getDefault().getActiveSubscriptionInfoList()
            if (subInfoRecords == null) {
                LogUtil.w(TAG, "Loading mms config failed: no active SIM")
                return
            }
            for (subInfoRecord in subInfoRecords) {
                val subId = subInfoRecord.subscriptionId
                val values = loader.get(subId)
                addMmsConfig(MmsConfig(subId, values))
            }
        }

        private fun addMmsConfig(mmsConfig: MmsConfig) {
            Assert.isTrue(mmsConfig.mSubId != PhoneUtils.DEFAULT_SELF_SUB_ID)
            synchronized(sSubIdToMmsConfigMap) {
                sSubIdToMmsConfigMap[mmsConfig.mSubId] = mmsConfig
            }
        }

        /**
         * Return the largest MaxMessageSize for any subid
         */
        @JvmStatic
        fun getMaxMaxMessageSize(): Int {
            var maxMax = 0
            synchronized(sSubIdToMmsConfigMap) {
                for (config in sSubIdToMmsConfigMap.values) {
                    maxMax = Math.max(maxMax, config.getMaxMessageSize())
                }
            }
            return if (maxMax > 0) maxMax else sFallback.getMaxMessageSize()
        }

        @JvmStatic
        fun getKeyType(key: String?): String? {
            return sKeyTypeMap[key]
        }
    }
}
