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

import android.content.Context
import android.content.SharedPreferences
import android.util.Base64

/**
 * Thin wrapper to get/set shared prefs values.
 *
 * S7b L3.4: Java -> Kotlin 忠实搬移(validateKey 早退校验/editor.apply() 时序逐行保留;
 * Base64 DEFAULT 编解码不变)。
 */
abstract class BuglePrefsImpl(protected val mContext: Context) : BuglePrefs() {
    /**
     * Validate the prefs key passed in. Subclasses should override this as needed to perform
     * runtime checks (such as making sure per-subscription settings don't sneak into application-
     * wide settings).
     */
    protected open fun validateKey(key: String) {
    }

    override fun getInt(key: String, defaultValue: Int): Int {
        validateKey(key)
        val prefs = mContext.getSharedPreferences(
            getSharedPreferencesName(), Context.MODE_PRIVATE
        )
        return prefs.getInt(key, defaultValue)
    }

    override fun getLong(key: String, defaultValue: Long): Long {
        validateKey(key)
        val prefs = mContext.getSharedPreferences(
            getSharedPreferencesName(), Context.MODE_PRIVATE
        )
        return prefs.getLong(key, defaultValue)
    }

    override fun getBoolean(key: String, defaultValue: Boolean): Boolean {
        validateKey(key)
        val prefs = mContext.getSharedPreferences(
            getSharedPreferencesName(), Context.MODE_PRIVATE
        )
        return prefs.getBoolean(key, defaultValue)
    }

    override fun getString(key: String, defaultValue: String?): String? {
        validateKey(key)
        val prefs = mContext.getSharedPreferences(
            getSharedPreferencesName(), Context.MODE_PRIVATE
        )
        return prefs.getString(key, defaultValue)
    }

    override fun getBytes(key: String): ByteArray? {
        val byteValue = getString(key, null)
        return if (byteValue == null) null else Base64.decode(byteValue, Base64.DEFAULT)
    }

    override fun putInt(key: String, value: Int) {
        validateKey(key)
        val prefs = mContext.getSharedPreferences(
            getSharedPreferencesName(), Context.MODE_PRIVATE
        )
        val editor = prefs.edit()
        editor.putInt(key, value)
        editor.apply()
    }

    override fun putLong(key: String, value: Long) {
        validateKey(key)
        val prefs = mContext.getSharedPreferences(
            getSharedPreferencesName(), Context.MODE_PRIVATE
        )
        val editor = prefs.edit()
        editor.putLong(key, value)
        editor.apply()
    }

    override fun putBoolean(key: String, value: Boolean) {
        validateKey(key)
        val prefs = mContext.getSharedPreferences(
            getSharedPreferencesName(), Context.MODE_PRIVATE
        )
        val editor = prefs.edit()
        editor.putBoolean(key, value)
        editor.apply()
    }

    override fun putString(key: String, value: String?) {
        validateKey(key)
        val prefs = mContext.getSharedPreferences(
            getSharedPreferencesName(), Context.MODE_PRIVATE
        )
        val editor = prefs.edit()
        editor.putString(key, value)
        editor.apply()
    }

    override fun putBytes(key: String, value: ByteArray?) {
        val encodedBytes = Base64.encodeToString(value, Base64.DEFAULT)
        putString(key, encodedBytes)
    }

    override fun remove(key: String) {
        validateKey(key)
        val prefs = mContext.getSharedPreferences(
            getSharedPreferencesName(), Context.MODE_PRIVATE
        )
        val editor = prefs.edit()
        editor.remove(key)
        editor.apply()
    }
}
