/*
 * Copyright (C) 2015 The Android Open Source Project
 * Copyright (C) 2025 The LineageOS Project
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
import com.android.messaging.util.LogUtil
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import dev.bipinnatus.messaging.core.domain.MessageRepository
import kotlinx.coroutines.runBlocking

/**
 * Receiver for the manual-redownload MMS notification button(S9/T3.4:经 MessageRepository
 * 核心直写,通知刷新在仓储内无条件)。
 *
 * S13②:旧 delete-intent 分支(ACTION_RESET_NOTIFICATIONS → markAllMessagesAsSeen /
 * markMessagesAsSeen,原 NotificationReceiver.kt:58-74)删除——其唯一生产者 = legacy
 * 通知构建链的 deleteIntent(MessageNotificationState getClearIntent :153 / checkFailedMessages
 * :1170,经 UIIntents.getPendingIntentForClearingNotifications),随 ② 内删消亡;现代通知器
 * 不设 deleteIntent(MessagingNotifierImpl 仅 setAutoCancel,S11 通知存活锚 = read,swipe
 * dismiss 无回写面),分支为产内零可达死路。
 *
 * ACTION_MANUAL_REDOWNLOAD_MMS 分支按票据在岗例外存留(映射裁定:receiver 的 intent 契约
 * 保留;其通知按钮生产者 = legacy 链 addDownloadMmsAction,随 ② 消亡,现代按钮回归另票)。
 */
class NotificationReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        LogUtil.v(TAG, "NotificationReceiver.onReceive: intent $intent")
        // S9/T3.4:手动重下载 MMS(下载失败通知按钮)经 MessageRepository 核心直写
        // (T3.2;通知刷新在仓储内无条件)。BroadcastReceiver 主线程:旧
        // redownloadMessageAsync 的单发执行器形态保留,suspend 经 runBlocking 承载。
        if (ACTION_MANUAL_REDOWNLOAD_MMS == intent.action) {
            val messageId = intent.getStringExtra(EXTRA_REDOWNLOAD_MESSAGE_ID)
            if (messageId != null) {
                redownloadExecutor.execute {
                    runBlocking {
                        messageRepository(context).redownloadMms(messageId)
                    }
                }
            }
            return
        }
    }

    /** S9/T3.4:domain 仓库缝(LaunchConversationData 同款 EntryPoint 纪律)。 */
    @EntryPoint
    @InstallIn(SingletonComponent::class)
    interface RedownloadEntryPoint {
        fun messageRepository(): MessageRepository
    }

    private fun messageRepository(context: Context): MessageRepository =
        EntryPointAccessors.fromApplication(
            context.applicationContext, RedownloadEntryPoint::class.java,
        ).messageRepository()

    companion object {
        // Logging
        const val TAG = LogUtil.BUGLE_TAG

        // S13③:重下载 intent 契约常量自 BugleNotifications 迁址(S7b L2.3c:手动重下载
        // MMS 通知按钮的 intent 契约,旧 RedownloadMmsAction 载体的等价物;消费方 = 本
        // receiver 的重下载分支,键值逐字保留——NotificationReceiver 自身的通知按钮
        // 点击 intents 必须继续命中)。
        const val ACTION_MANUAL_REDOWNLOAD_MMS =
            "com.android.messaging.BugleNotifications.ACTION_MANUAL_REDOWNLOAD_MMS"
        const val EXTRA_REDOWNLOAD_MESSAGE_ID = "message_id"

        /** 旧 redownloadMessageAsync 的单发执行器形态(旧 ActionService 线程同纪律)。 */
        private val redownloadExecutor = java.util.concurrent.Executors.newSingleThreadExecutor {
            Thread(it, "notification-redownload")
        }
    }
}
