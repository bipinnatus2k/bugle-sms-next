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
import com.android.messaging.util.BuglePrefs
import com.android.messaging.util.BuglePrefsKeys
import com.android.messaging.util.LogUtil
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import dev.bipinnatus.messaging.core.domain.MessagingNotifier
import java.util.concurrent.Executors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.GlobalScope
import kotlinx.coroutines.launch

/**
 * Receives notification of boot completion and package replacement
 *
 * S7b L3a:Java -> Kotlin 逐行搬移。
 *
 * S13③:applicationPrefs 写走改缝后的 BuglePrefs accessor(同 store 同键零漂移);
 * 通知腿(旧 BugleNotifications.update(true, UPDATE_MESSAGES))改 EntryPoint 直取
 * MessagingNotifier 单腿直呼。
 */
class BootAndPackageReplacedReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (Intent.ACTION_BOOT_COMPLETED == intent.action ||
            Intent.ACTION_MY_PACKAGE_REPLACED == intent.action
        ) {
            // Repost unseen notifications
            BuglePrefs.getApplicationPrefs().putLong(
                BuglePrefsKeys.LATEST_NOTIFICATION_MESSAGE_TIMESTAMP, Long.MIN_VALUE
            )
            // S7b L2.3c:UpdateMessageNotificationAction 删除(体=一行通知刷新)。后台单发
            // 执行器承载(旧 action 体运行于 ActionService 线程;旧 BugleNotifications.update
            // 断言非主线程)。S13③:UPDATE_MESSAGES 单腿直呼(silent=true)。
            Executors.newSingleThreadExecutor().execute {
                GlobalScope.launch(Dispatchers.IO) {
                    notifier(context).updateMessages(silent = true, conversationId = null)
                }
            }

            BugleApplication.updateAppConfig(context)
        } else {
            LogUtil.i(LogUtil.BUGLE_TAG, "BootAndPackageReplacedReceiver got unexpected action: "
                + intent.action)
        }
    }

    /** S13③:通知器 EntryPoint 供给(NotifierAccess/MessagingCoreEntryPoint 同型纪律)。 */
    @EntryPoint
    @InstallIn(SingletonComponent::class)
    interface BootNotifierEntryPoint {
        fun messagingNotifier(): MessagingNotifier
    }

    private fun notifier(context: Context): MessagingNotifier =
        EntryPointAccessors.fromApplication(
            context.applicationContext, BootNotifierEntryPoint::class.java,
        ).messagingNotifier()
}
