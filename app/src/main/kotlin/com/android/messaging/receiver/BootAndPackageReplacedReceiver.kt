/*
 * Copyright (C) 2015 The Android Open Source Project
 * Copyright (C) 2026 The Android Open Source Project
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
package com.android.messaging.receiver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.android.messaging.BugleApplication
import com.android.messaging.Factory
import com.android.messaging.datamodel.BugleNotifications
import com.android.messaging.util.BuglePrefsKeys
import com.android.messaging.util.LogUtil
import java.util.concurrent.Executors

/**
 * Receives notification of boot completion and package replacement
 *
 * S7b L3a:Java -> Kotlin 逐行搬移。
 */
class BootAndPackageReplacedReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (Intent.ACTION_BOOT_COMPLETED == intent.action ||
            Intent.ACTION_MY_PACKAGE_REPLACED == intent.action
        ) {
            // Repost unseen notifications
            Factory.get().applicationPrefs.putLong(
                BuglePrefsKeys.LATEST_NOTIFICATION_MESSAGE_TIMESTAMP, Long.MIN_VALUE
            )
            // S7b L2.3c:UpdateMessageNotificationAction 删除(体=一行通知刷新)。后台单发
            // 执行器承载(旧 action 体运行于 ActionService 线程;BugleNotifications.update
            // 断言非主线程)。
            Executors.newSingleThreadExecutor().execute {
                BugleNotifications.update(true /* silent */, BugleNotifications.UPDATE_MESSAGES)
            }

            BugleApplication.updateAppConfig(context)
        } else {
            LogUtil.i(LogUtil.BUGLE_TAG, "BootAndPackageReplacedReceiver got unexpected action: "
                + intent.action)
        }
    }
}
