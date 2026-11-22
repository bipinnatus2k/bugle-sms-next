/*
 * Copyright (C) 2015 The Android Open Source Project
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

import java.util.concurrent.ConcurrentHashMap

/**
 * Thin wrapper to get/set shared prefs values.
 *
 * S7b L3.4: Java -> Kotlin 忠实搬移(常量收 companion const——Java 侧静态读取面
 * BuglePrefs.X 零差;null 传参面(getString 默认值/putString 值/getBytes)按 Java
 * 平台语义显式可空)。
 *
 * S13③:Factory 缝消亡,两个静态 accessor 的取例来路改为引导装配的
 * [BugleStaticContext](FactoryImpl.register 原时序位装配):applicationPrefs 收编
 * FactoryImpl 的单例缓存(mBugleApplicationPrefs),subscriptionPrefs 收编其
 * effectiveSubId 归一 + per-subId 缓存(FactoryImpl.kt:87-100 逐行语义)。
 * 测试沙箱跨测试存活性由 CharacterizationTestRule 每测试复位(见 resetForTest)。
 */
abstract class BuglePrefs {
    /**
     * Returns the shared preferences file name to use.
     * Subclasses should override and return the shared preferences file.
     */
    abstract fun getSharedPreferencesName(): String

    /**
     * Handles pref version upgrade.
     */
    abstract fun onUpgrade(oldVersion: Int, newVersion: Int)

    /**
     * @param key The key to look up in shared prefs
     * @param defaultValue The default value if value in shared prefs is null or if
     * NumberFormatException is caught.
     * @return The corresponding value, or the default value.
     */
    abstract fun getInt(key: String, defaultValue: Int): Int

    /**
     * @param key The key to look up in shared prefs
     * @param defaultValue The default value if value in shared prefs is null or if
     * NumberFormatException is caught.
     * @return The corresponding value, or the default value.
     */
    abstract fun getLong(key: String, defaultValue: Long): Long

    /**
     * @param key The key to look up in shared prefs
     * @param defaultValue The default value if value in shared prefs is null.
     * @return The corresponding value, or the default value.
     */
    abstract fun getBoolean(key: String, defaultValue: Boolean): Boolean

    /**
     * @param key The key to look up in shared prefs
     * @param defaultValue The default value if value in shared prefs is null.
     * @return The corresponding value, or the default value.
     */
    abstract fun getString(key: String, defaultValue: String?): String?

    /**
     * @param key The key to look up in shared prefs
     * @return The corresponding value, or null if not found.
     */
    abstract fun getBytes(key: String): ByteArray?

    /**
     * @param key The key to set in shared prefs
     * @param value The value to assign to the key
     */
    abstract fun putInt(key: String, value: Int)

    /**
     * @param key The key to set in shared prefs
     * @param value The value to assign to the key
     */
    abstract fun putLong(key: String, value: Long)

    /**
     * @param key The key to set in shared prefs
     * @param value The value to assign to the key
     */
    abstract fun putBoolean(key: String, value: Boolean)

    /**
     * @param key The key to set in shared prefs
     * @param value The value to assign to the key
     */
    abstract fun putString(key: String, value: String?)

    /**
     * @param key The key to set in shared prefs
     * @param value The value to assign to the key
     */
    abstract fun putBytes(key: String, value: ByteArray?)

    /**
     * @param key The key to remove from shared prefs
     */
    abstract fun remove(key: String)

    companion object {
        /**
         * Shared preferences name for preferences applicable to the entire app.
         */
        const val SHARED_PREFERENCES_NAME = "bugle"

        /**
         * Shared preferences name for subscription-specific preferences.
         * Note: for all subscription-specific preferences, please prefix the shared preference keys
         * with "buglesub_", so that Bugle may perform runtime validations on preferences to make sure
         * you don't accidentally write per-subscription settings into the general pref file, and vice
         * versa.
         */
        const val SHARED_PREFERENCES_PER_SUBSCRIPTION_PREFIX = "buglesub_"

        /**
         * A placeholder base version for Bugle builds where no shared pref version was defined.
         */
        const val NO_SHARED_PREFERENCES_VERSION = -1

        // S13③:FactoryImpl 的 prefs 单例/缓存收编(mSubscriptionPrefs 稀疏数组 → 并发表;
        // effectiveSubId 归一 + 双检语义逐行保留)。
        @Volatile
        private var sApplicationPrefs: BuglePrefs? = null

        private val sSubscriptionPrefsCache = ConcurrentHashMap<Int, BuglePrefs>()

        /**
         * Test-only:静态缓存跨 Robolectric 测试存活,rule 每测试清空(生产不调用)。
         * public 而非 internal:CharacterizationTestRule 为 Java 源集(internal 名修饰不可见)。
         */
        @JvmStatic
        fun resetForTest() {
            sApplicationPrefs = null
            sSubscriptionPrefsCache.clear()
        }

        /**
         * Gets the SharedPreferences accessor to the application-wide preferences.
         */
        @JvmStatic
        fun getApplicationPrefs(): BuglePrefs {
            // FactoryImpl.register 原构造的单例(BugleApplicationPrefs)语义:同实例同 store。
            sApplicationPrefs?.let { return it }
            synchronized(this) {
                sApplicationPrefs?.let { return it }
                return BugleApplicationPrefs(BugleStaticContext.get()).also {
                    sApplicationPrefs = it
                }
            }
        }

        /**
         * Gets the SharedPreferences accessor to the subscription-specific preferences.
         */
        @JvmStatic
        fun getSubscriptionPrefs(subId: Int): BuglePrefs {
            // FactoryImpl.getSubscriptionPrefs(FactoryImpl.kt:87-100)的收编体:
            // effectiveSubId 归一 + 双检缓存,逐行对应。
            val effectiveSubId = PhoneUtils.getDefault().getEffectiveSubId(subId)
            sSubscriptionPrefsCache[effectiveSubId]?.let { return it }
            synchronized(this) {
                sSubscriptionPrefsCache[effectiveSubId]?.let { return it }
                return BugleSubscriptionPrefs(BugleStaticContext.get(), effectiveSubId).also {
                    sSubscriptionPrefsCache[effectiveSubId] = it
                }
            }
        }
    }
}
