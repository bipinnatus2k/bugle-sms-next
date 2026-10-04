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

import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import android.content.res.XmlResourceParser
import android.os.Bundle
import android.support.v7.mms.CarrierConfigValuesLoader
import android.util.SparseArray

import com.android.messaging.R
import com.android.messaging.util.LogUtil
import com.android.messaging.util.PhoneUtils

/*
 * Carrier configuration loader
 *
 * Loader tries to load from resources. If there is MMS API available, also
 * load from system.
 *
 * S7b L3.3: Java -> Kotlin 忠实搬移(mms_config.xml 解析链/系统覆盖链/缓存双检原样;
 * 经 Factory 装配为 CarrierConfigValuesLoader 实现)。
 */
class BugleCarrierConfigValuesLoader(private val mContext: Context) : CarrierConfigValuesLoader {
    // Cached values for subIds
    private val mValuesCache: SparseArray<Bundle> = SparseArray()

    override fun get(subId: Int): Bundle {
        val subIdEffective = PhoneUtils.getDefault().getEffectiveSubId(subId)
        var values: Bundle
        var loadSource: String? = null
        synchronized(this) {
            val cached = mValuesCache.get(subIdEffective)
            if (cached == null) {
                val newValues = Bundle()
                mValuesCache.put(subIdEffective, newValues)
                loadSource = loadLocked(subIdEffective, newValues)
                values = newValues
            } else {
                values = cached
            }
        }
        if (loadSource != null) {
            LogUtil.i(LogUtil.BUGLE_TAG, "Carrier configs loaded: " + values +
                " from " + loadSource + " for subId=" + subIdEffective)
        }
        return values
    }

    /**
     * Clear the cache for reloading
     */
    fun reset() {
        synchronized(this) { mValuesCache.clear() }
    }

    /**
     * Loading carrier config values
     *
     * @param subId which SIM to load for
     * @param values the result to add to
     * @return the source of the config, could be "resources" or "resources+system"
     */
    private fun loadLocked(subId: Int, values: Bundle): String {
        // Load from resources in earlier platform
        loadFromResources(subId, values)
        // Load from system to override if system API exists
        loadFromSystem(subId, values)
        return "resources+system"
    }

    /**
     * Load from system, using MMS API
     *
     * @param subId which SIM to load for
     * @param values the result to add to
     */
    private fun loadFromSystem(subId: Int, values: Bundle) {
        try {
            val systemValues =
                PhoneUtils.get(subId).getSmsManager().getCarrierConfigValues()
            values.putAll(systemValues)
        } catch (e: Exception) {
            LogUtil.w(LogUtil.BUGLE_TAG, "Calling system getCarrierConfigValues exception", e)
        }
    }

    /**
     * Load from SIM-dependent resources
     *
     * @param subId which SIM to load for
     * @param values the result to add to
     */
    private fun loadFromResources(subId: Int, values: Bundle) {
        // Get a subscription-dependent context for loading the mms_config.xml
        val subContext = getSubDepContext(mContext, subId)
        // Load and parse the XML
        try {
            subContext.resources.getXml(R.xml.mms_config).use { parser ->
                val processor = ApnsXmlProcessor.get(parser)
                processor.setMmsConfigHandler(object : ApnsXmlProcessor.MmsConfigHandler {
                    override fun process(mccMnc: String?, key: String?, value: String?, type: String?) {
                        update(values, type, key, value)
                    }
                })
                processor.process()
            }
        } catch (e: Resources.NotFoundException) {
            LogUtil.w(LogUtil.BUGLE_TAG, "Can not find mms_config.xml")
        }
    }

    /**
     * Get a subscription's Context so we can load resources from it
     *
     * @param context the sub-independent Context
     * @param subId the SIM's subId
     * @return the sub-dependent Context
     */
    private fun getSubDepContext(context: Context, subId: Int): Context {
        val mccMnc = PhoneUtils.get(subId).getMccMnc()
        val mcc = mccMnc[0]
        val mnc = mccMnc[1]
        val subConfig = Configuration()
        if (mcc == 0 && mnc == 0) {
            val config = context.resources.configuration
            subConfig.mcc = config.mcc
            subConfig.mnc = config.mnc
        } else {
            subConfig.mcc = mcc
            subConfig.mnc = mnc
        }
        return context.createConfigurationContext(subConfig)
    }

    companion object {
        /*
         * Key types
         */
        const val KEY_TYPE_INT = "int"
        const val KEY_TYPE_BOOL = "bool"
        const val KEY_TYPE_STRING = "string"

        /**
         * Add or update a carrier config key/value pair to the Bundle
         *
         * @param values the result Bundle to add to
         * @param type the value type
         * @param key the key
         * @param value the value
         */
        @JvmStatic
        fun update(values: Bundle, type: String?, key: String?,
            value: String?) {
            try {
                if (KEY_TYPE_INT == type) {
                    values.putInt(key, Integer.parseInt(value))
                } else if (KEY_TYPE_BOOL == type) {
                    values.putBoolean(key, java.lang.Boolean.parseBoolean(value))
                } else if (KEY_TYPE_STRING == type) {
                    values.putString(key, value)
                }
            } catch (e: NumberFormatException) {
                LogUtil.w(LogUtil.BUGLE_TAG, "Add carrier values: " +
                    "invalid " + key + "," + value + "," + type)
            }
        }
    }
}
