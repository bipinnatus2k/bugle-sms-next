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
import com.android.messaging.datamodel.MessagingOpsDirect
import com.android.messaging.ui.UIIntents
import com.android.messaging.util.ConversationIdSet
import com.android.messaging.util.LogUtil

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
        // S7b L2.3c:手动重下载 MMS(下载失败通知按钮;旧 RedownloadMmsAction 的
        // ActionService PendingIntent 载体的等价分支,直连体经 MessagingOpsDirect)。
        if (BugleNotifications.ACTION_MANUAL_REDOWNLOAD_MMS == intent.action) {
            val messageId = intent.getStringExtra(BugleNotifications.EXTRA_REDOWNLOAD_MESSAGE_ID)
            if (messageId != null) {
                MessagingOpsDirect.redownloadMessageAsync(messageId)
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

    companion object {
        // Logging
        const val TAG = LogUtil.BUGLE_TAG
    }
}
