/*
 * Copyright (C) 2015 The Android Open Source Project
 * Copyright (C) 2025 The LineageOS Project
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
import android.content.pm.PackageManager.NameNotFoundException
import java.util.Locale

/**
 * S7b L3.4: Java -> Kotlin 忠实搬移(双检锁单例原样;versionCode→majorBuildNumber
 * 格式化链逐字节保留,%03d/US locale 不变)。
 */
class VersionUtil private constructor(context: Context) {
    private val mSimpleVersionName: String

    init {
        var versionCode: Int
        try {
            val pi = context.packageManager.getPackageInfo(
                context.packageName, 0
            )
            versionCode = pi.versionCode
        } catch (exception: NameNotFoundException) {
            Assert.fail("couldn't get package info $exception")
            versionCode = -1
        }
        val majorBuildNumber = versionCode / 1000
        // Use US locale to format version number so that other language characters don't
        // show up in version string.
        mSimpleVersionName = String.format(
            Locale.US, "%d.%d.%03d",
            majorBuildNumber / 10000,
            majorBuildNumber / 1000 % 10,
            majorBuildNumber % 1000
        )
    }

    fun getSimpleName(): String {
        return mSimpleVersionName
    }

    companion object {
        private val sLock = Any()
        private var sInstance: VersionUtil? = null

        @JvmStatic
        fun getInstance(context: Context): VersionUtil {
            synchronized(sLock) {
                if (sInstance == null) {
                    sInstance = VersionUtil(context)
                }
            }
            return sInstance!!
        }
    }
}
