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
import com.android.messaging.datamodel.BugleNotifications
import com.android.messaging.ui.UIIntents
import com.android.messaging.util.ConversationIdSet
import com.android.messaging.util.LogUtil
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import dev.bipinnatus.messaging.core.domain.MessageRepository
import kotlinx.coroutines.runBlocking

/**
 * NotificationReceiver is used to handle delete intents from notifications. When a user
 * clears all notifications or swipes a bugle notification away, the intent we pass in as
 * the delete intent will get handled here.
 *
 * S7b L3a:Java -> Kotlin 逐行搬移(L2.3c 新增的 ACTION_MANUAL_REDOWNLOAD_MMS 分支原样)。
 */
class NotificationReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        LogUtil.v(TAG, "NotificationReceiver.onReceive: intent $intent")
        // S9/T3.4:手动重下载 MMS(下载失败通知按钮)经 MessageRepository 核心直写
        // (T3.2;通知刷新在仓储内无条件)。BroadcastReceiver 主线程:旧
        // redownloadMessageAsync 的单发执行器形态保留,suspend 经 runBlocking 承载。
        if (BugleNotifications.ACTION_MANUAL_REDOWNLOAD_MMS == intent.action) {
            val messageId = intent.getStringExtra(BugleNotifications.EXTRA_REDOWNLOAD_MESSAGE_ID)
            if (messageId != null) {
                redownloadExecutor.execute {
                    runBlocking {
                        messageRepository(context).redownloadMms(messageId)
                    }
                }
            }
            return
        }
        if (intent.action == UIIntents.ACTION_RESET_NOTIFICATIONS) {
            val conversationIdSetString =
                intent.getStringExtra(UIIntents.UI_INTENT_EXTRA_CONVERSATION_ID_SET)
            val notificationTargets = intent.getIntExtra(
                UIIntents.UI_INTENT_EXTRA_NOTIFICATIONS_UPDATE, BugleNotifications.UPDATE_ALL
            )
            if (conversationIdSetString == null) {
                BugleNotifications.markAllMessagesAsSeen()
            } else {
                // Java 期对 null 集合 for 循环即 NPE,!! 同位。
                for (conversationId in ConversationIdSet.createSet(conversationIdSetString)!!) {
                    // S7b L2.3b: 原经 MarkAsSeenAction.markAsSeen,action 删除后改
                    // BugleNotifications.markMessagesAsSeen(直连体 + ding 重置一体)。
                    BugleNotifications.markMessagesAsSeen(conversationId)
                }
            }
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

        /** 旧 redownloadMessageAsync 的单发执行器形态(旧 ActionService 线程同纪律)。 */
        private val redownloadExecutor = java.util.concurrent.Executors.newSingleThreadExecutor {
            Thread(it, "notification-redownload")
        }
    }
}
