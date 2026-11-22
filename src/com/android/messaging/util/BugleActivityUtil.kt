/*
 * Copyright (C) 2015 The Android Open Source Project
 * Copyright (C) 2024-2025 The LineageOS Project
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

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.os.UserManager
import com.android.messaging.R
import dev.bipinnatus.messaging.core.data.di.ParticipantRefreshAccess
import dev.bipinnatus.messaging.core.data.di.SyncAccess
import kotlin.system.exitProcess

/**
 * Utility class including logic to verify requirements to run Bugle and other activity startup
 * logic. Called from base Bugle activity classes.
 *
 * S7b L3.4: Java -> Kotlin 忠实搬移(DISALLOW_SMS 拦截对话框 + System.exit(0) 原样)。
 */
object BugleActivityUtil {
    /**
     * Determine if the requirements for the app to run are met. Log any Activity startup
     * analytics.
     * @param activity is used to launch an error Dialog if necessary
     * @return true if resume should continue normally. Returns false if some requirements to run
     * are not met.
     */
    @JvmStatic
    fun onActivityResume(context: Context, activity: Activity): Boolean {
        // S13③:DataModel 的 onActivityResume(DataModelImpl.kt:67-77 两腿)直呼
        // 展开,顺序保持:updateSyncObserver(同步观察注册,TelephonySyncObserver.register
        // 已锁幂等)先、refreshParticipantsIfNeeded(参与者刷新)后;src/ 侧 import
        // dev.bipinnatus 的先例 = DatabaseHelper → LegacyDatabaseBridge。
        SyncAccess.updateSyncObserver(context)
        ParticipantRefreshAccess.refreshParticipantsIfNeeded(context)

        // Validate all requirements to run are met
        return checkHasSmsPermissionsForUser(context, activity)
    }

    /**
     * Determine if the user doesn't have SMS permissions. This can happen if you are not the phone
     * owner and the owner has disabled your SMS permissions.
     * @param context is the Context used to resolve the user permissions
     * @param activity is the Activity used to launch an error Dialog if necessary
     * @return true if the user has SMS permissions, otherwise false.
     */
    private fun checkHasSmsPermissionsForUser(context: Context, activity: Activity): Boolean {
        val userManager = context.getSystemService(Context.USER_SERVICE) as UserManager
        if (userManager.hasUserRestriction(UserManager.DISALLOW_SMS)) {
            AlertDialog.Builder(activity, R.style.AlertDialogTheme)
                .setMessage(R.string.requires_sms_permissions_message)
                .setCancelable(false)
                .setNegativeButton(
                    R.string.requires_sms_permissions_close_button
                ) { dialog, button -> System.exit(0) }
                .show()
            return false
        }
        return true
    }
}
