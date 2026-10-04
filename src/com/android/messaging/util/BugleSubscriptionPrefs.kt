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
package com.android.messaging.util

import android.content.Context
import android.text.TextUtils
import com.android.messaging.Factory
import com.android.messaging.R

/**
 * Provides interface to access per-subscription shared preferences. We have one instance of
 * this per active subscription.
 *
 * S7b L3.4: Java -> Kotlin 忠实搬移(prefs 版本升级 v0→1 的四 boolean 迁移链与
 * 单 SIM 条件的 mms_phone_number 迁移逐行保留;键名字符串逐字节保留)。
 */
class BugleSubscriptionPrefs(context: Context, private val mSubId: Int) :
    BuglePrefsImpl(context) {
    override fun getSharedPreferencesName(): String {
        return SHARED_PREFERENCES_PER_SUBSCRIPTION_PREFIX + mSubId
    }

    override fun validateKey(key: String) {
        super.validateKey(key)
        // Callers should only access per-subscription preferences from this class
        Assert.isTrue(key.startsWith(SHARED_PREFERENCES_PER_SUBSCRIPTION_PREFIX))
    }

    override fun onUpgrade(oldVersion: Int, newVersion: Int) {
        when (oldVersion) {
            BuglePrefs.NO_SHARED_PREFERENCES_VERSION -> {
                // Upgrade to version 1. Adding per-subscription shared prefs.
                // Migrate values from the application-wide settings.
                migratePrefBooleanInternal(
                    BuglePrefs.getApplicationPrefs(), "delivery_reports",
                    R.string.delivery_reports_pref_key, R.bool.delivery_reports_pref_default
                )
                migratePrefBooleanInternal(
                    BuglePrefs.getApplicationPrefs(), "auto_retrieve_mms",
                    R.string.auto_retrieve_mms_pref_key, R.bool.auto_retrieve_mms_pref_default
                )
                migratePrefBooleanInternal(
                    BuglePrefs.getApplicationPrefs(),
                    "auto_retrieve_mms_when_roaming",
                    R.string.auto_retrieve_mms_when_roaming_pref_key,
                    R.bool.auto_retrieve_mms_when_roaming_pref_default
                )
                migratePrefBooleanInternal(
                    BuglePrefs.getApplicationPrefs(), "group_messaging",
                    R.string.group_mms_pref_key, R.bool.group_mms_pref_default
                )

                if (PhoneUtils.getDefault().getActiveSubscriptionCount() == 1) {
                    migratePrefStringInternal(
                        BuglePrefs.getApplicationPrefs(), "mms_phone_number",
                        R.string.mms_phone_number_pref_key, null
                    )
                }
            }
        }
    }

    private fun migratePrefBooleanInternal(
        oldPrefs: BuglePrefs, oldKey: String,
        newKeyResId: Int, defaultValueResId: Int
    ) {
        val resources = Factory.get().applicationContext.resources
        val defaultValue = resources.getBoolean(defaultValueResId)
        val oldValue = oldPrefs.getBoolean(oldKey, defaultValue)

        // Only migrate pref value if it's different than the default.
        if (oldValue != defaultValue) {
            putBoolean(resources.getString(newKeyResId), oldValue)
        }
    }

    private fun migratePrefStringInternal(
        oldPrefs: BuglePrefs, oldKey: String,
        newKeyResId: Int, defaultValue: String?
    ) {
        val resources = Factory.get().applicationContext.resources
        val oldValue = oldPrefs.getString(oldKey, defaultValue)

        // Only migrate pref value if it's different than the default.
        if (!TextUtils.equals(oldValue, defaultValue)) {
            putString(resources.getString(newKeyResId), oldValue)
        }
    }
}
