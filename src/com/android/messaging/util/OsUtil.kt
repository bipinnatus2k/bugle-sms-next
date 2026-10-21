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

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.UserManager
import com.android.messaging.Factory
import java.util.Hashtable

/**
 * Android OS version utilities
 *
 * S7b L3.4: Java -> Kotlin 忠实搬移(权限缓存 Hashtable/PERMISSION_DENIED 不缓存语义/
 * sRequiredPermissions 三项清单逐行保留)。
 */
object OsUtil {
    private var sIsSecondaryUser: Boolean? = null

    @JvmStatic
    fun isSecondaryUser(): Boolean {
        if (sIsSecondaryUser == null) {
            val context = Factory.get().applicationContext
            var isSecondaryUser = false

            val uh = android.os.Process.myUserHandle()
            val userManager =
                context.getSystemService(Context.USER_SERVICE) as UserManager?
            if (userManager != null) {
                val userSerialNumber = userManager.getSerialNumberForUser(uh)
                isSecondaryUser = 0L != userSerialNumber
            }
            sIsSecondaryUser = isSecondaryUser
        }
        return sIsSecondaryUser!!
    }

    /**
     * Creates a joined string from a Set<String> using the given delimiter.
     */
    @JvmStatic
    fun joinFromSetWithDelimiter(
        values: Set<String>?, delimiter: String
    ): String? {
        if (values != null) {
            val joinedStringBuilder = StringBuilder()
            var firstValue = true
            for (value in values) {
                if (firstValue) {
                    firstValue = false
                } else {
                    joinedStringBuilder.append(delimiter)
                }
                joinedStringBuilder.append(value)
            }
            return joinedStringBuilder.toString()
        }
        return null
    }

    private val sPermissions = Hashtable<String, Int>()

    /**
     * Check if the app has the specified permission. If it does not, the app needs to use
     * activity requestPermissions. Note that if it
     * returns true, it cannot return false in the same process as the OS kills the process when
     * any permission is revoked.
     * @param permission A permission from [android.Manifest.permission]
     */
    @JvmStatic
    fun hasPermission(permission: String): Boolean {
        // It is safe to cache the PERMISSION_GRANTED result as the process gets killed if the
        // user revokes the permission setting. However, PERMISSION_DENIED should not be
        // cached as the process does not get killed if the user enables the permission setting.
        if (!sPermissions.containsKey(permission) ||
            sPermissions[permission] == PackageManager.PERMISSION_DENIED
        ) {
            val context = Factory.get().applicationContext
            val permissionState = context.checkSelfPermission(permission)
            sPermissions[permission] = permissionState
        }
        return sPermissions[permission] == PackageManager.PERMISSION_GRANTED
    }

    /** Does the app have all the specified permissions */
    @JvmStatic
    fun hasPermissions(permissions: Array<String>): Boolean {
        for (permission in permissions) {
            if (!hasPermission(permission)) {
                return false
            }
        }
        return true
    }

    @JvmStatic
    fun hasPhonePermission(): Boolean {
        return hasPermission(Manifest.permission.READ_PHONE_STATE)
    }

    @JvmStatic
    fun hasSmsPermission(): Boolean {
        return hasPermission(Manifest.permission.READ_SMS)
    }

    @JvmStatic
    fun hasLocationPermission(): Boolean {
        return hasPermission(Manifest.permission.ACCESS_FINE_LOCATION)
    }

    @JvmStatic
    fun hasRecordAudioPermission(): Boolean {
        return hasPermission(Manifest.permission.RECORD_AUDIO)
    }

    /**
     * Returns array with the set of permissions that have not been granted from the given set.
     * The array will be empty if the app has all of the specified permissions. Note that calling
     * [Activity.requestPermissions] for an already granted permission can prompt the user
     * again, and its up to the app to only request permissions that are missing.
     */
    @JvmStatic
    fun getMissingPermissions(permissions: Array<String>): Array<String> {
        val missingList = ArrayList<String>()
        for (permission in permissions) {
            if (!hasPermission(permission)) {
                missingList.add(permission)
            }
        }
        return missingList.toTypedArray()
    }

    private val sRequiredPermissions = arrayOf(
        // Required to read existing SMS threads
        Manifest.permission.READ_SMS,
        // Required for knowing the phone number, number of SIMs, etc.
        Manifest.permission.READ_PHONE_STATE,
        // This is not strictly required, but simplifies the contact picker scenarios
        Manifest.permission.READ_CONTACTS
    )

    /** Does the app have the minimum set of permissions required to operate. */
    @JvmStatic
    fun hasRequiredPermissions(): Boolean {
        return hasPermissions(sRequiredPermissions)
    }

    @JvmStatic
    fun getMissingRequiredPermissions(): Array<String> {
        return getMissingPermissions(sRequiredPermissions)
    }
}
