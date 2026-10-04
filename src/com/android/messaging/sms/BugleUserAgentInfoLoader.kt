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
import android.support.v7.mms.UserAgentInfoLoader
import android.telephony.TelephonyManager
import android.text.TextUtils

import com.android.messaging.util.BugleGservicesKeys
import com.android.messaging.util.LogUtil
import com.android.messaging.util.VersionUtil

/**
 * User agent and UA profile URL loader
 *
 * S7b L3.3: Java -> Kotlin 忠实搬移(双检锁加载与 UA 兜底链原样)。
 */
class BugleUserAgentInfoLoader(private val mContext: Context) : UserAgentInfoLoader {
    private var mLoaded = false

    private var mUserAgent: String? = null
    private var mUAProfUrl: String? = null

    override fun getUserAgent(): String? {
        load()
        return mUserAgent
    }

    override fun getUAProfUrl(): String? {
        load()
        return mUAProfUrl
    }

    private fun load() {
        if (mLoaded) {
            return
        }
        var didLoad = false
        synchronized(this) {
            if (!mLoaded) {
                loadLocked()
                mLoaded = true
                didLoad = true
            }
        }
        if (didLoad) {
            LogUtil.i(LogUtil.BUGLE_TAG, "Loaded user agent info: " +
                "UA=" + mUserAgent + ", UAProfUrl=" + mUAProfUrl)
        }
    }

    private fun loadLocked() {
        // load the MMS User agent and UaProfUrl from TelephonyManager APIs
        val telephonyManager = mContext.getSystemService(
            Context.TELEPHONY_SERVICE) as TelephonyManager
        mUserAgent = telephonyManager.getMmsUserAgent()
        mUAProfUrl = telephonyManager.getMmsUAProfUrl()
        // if user agent string isn't set, use the format "Bugle/<app_version>".
        if (TextUtils.isEmpty(mUserAgent)) {
            val simpleVersionName = VersionUtil.getInstance(mContext).getSimpleName()
            mUserAgent = DEFAULT_USER_AGENT_PREFIX + simpleVersionName
        }
        // if the UAProfUrl isn't set, get it from Gservices
        if (TextUtils.isEmpty(mUAProfUrl)) {
            mUAProfUrl = BugleGservicesKeys.MMS_UA_PROFILE_URL_DEFAULT
        }
    }

    companion object {
        private const val DEFAULT_USER_AGENT_PREFIX = "Bugle/"
    }
}
