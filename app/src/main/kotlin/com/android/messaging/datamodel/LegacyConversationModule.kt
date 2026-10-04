/*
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
package com.android.messaging.datamodel

import android.content.ContentValues
import android.widget.Toast
import com.android.messaging.datamodel.DatabaseHelper.MessageColumns
import com.android.messaging.util.NotificationsUtil
import com.android.messaging.datamodel.BugleDatabaseOperations
import com.android.messaging.datamodel.BugleNotifications
import com.android.messaging.datamodel.DataModel
import com.android.messaging.sms.MmsUtils
import com.android.messaging.util.LogUtil
import com.android.messaging.util.ThreadUtil
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import dev.bipinnatus.messaging.core.domain.LegacyConversationOperations
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * U1(phase-5 列表翻转)的 [LegacyConversationOperations] 实现侧。
 *
 * **S7b L2.3b 直连翻转**:本类最初逐行委托旧 `datamodel/action` 的公开静态入口;旧 Action
 * 类删除后,每个方法体 = 原 Action 体(事务/telephony 副作用/通知状态机)的逐行收编,
 * 语义零漂移(锚 = SmokeCharacterizationTest 与对应特征测试;线程纪律 = withContext(IO),
 * 旧 Action 体本就运行在 ActionService 工作线程)。
 */
@Singleton
class LegacyConversationOperationsImpl @Inject constructor(
    // S7a P3/P4:setDestinationBlocked 的 toast 反馈要 Context(旧 UI 直接传 Activity;
    // 本类在单例图内,统一用 applicationContext——Toast 用应用上下文等价)。
    @dagger.hilt.android.qualifiers.ApplicationContext
    private val appContext: android.content.Context,
) : LegacyConversationOperations {

    override suspend fun archiveConversation(conversationId: String) =
        updateArchiveStatus(conversationId, /* isArchive = */ true)

    override suspend fun unarchiveConversation(conversationId: String) =
        updateArchiveStatus(conversationId, /* isArchive = */ false)

    /**
     * 直连体(旧 UpdateConversationArchiveStatusAction.executeAction :52-66):事务体内
     * `updateConversationArchiveStatusInTransaction`。旧 action 尾部的 provider 列表/元数据
     * 播发腿已随 S7b L2.2 删除——现代读者走 Room 失效桥
     * (DatabaseWrapper.setWriteListener → refreshInvalidations,BugleApplication 挂钩)。
     */
    private suspend fun updateArchiveStatus(conversationId: String, isArchive: Boolean) =
        withContext(Dispatchers.IO) {
            val db = DataModel.get().getDatabase()
            db.beginTransaction()
            try {
                BugleDatabaseOperations.updateConversationArchiveStatusInTransaction(
                    db, conversationId, isArchive)
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
        }

    override suspend fun deleteConversation(conversationId: String, cutoffTimestampMillis: Long) =
        withContext(Dispatchers.IO) {
            // 直连体(旧 DeleteConversationAction.doBackgroundWork :58-123):本地删 →
            // 静默通知刷新 → telephony 删线程(thread id 无效走逐消息删兜底)→ 删会话通知
            // 渠道;顺序零漂移。小部件播发腿已随 L2.2 widget 四件套删除。
            if (conversationId.isEmpty()) {
                LogUtil.e(LogUtil.BUGLE_DATAMODEL_TAG,
                    "DeleteConversationAction: conversationId is empty")
                return@withContext
            }
            val db = DataModel.get().getDatabase()

            // First find the thread id for this conversation.
            val threadId = BugleDatabaseOperations.getThreadId(db, conversationId)

            if (BugleDatabaseOperations.deleteConversation(db, conversationId, cutoffTimestampMillis)) {
                LogUtil.i(LogUtil.BUGLE_DATAMODEL_TAG,
                    "DeleteConversationAction: Deleted local conversation $conversationId")
                // Remove notifications if necessary
                BugleNotifications.update(
                    true /* silent */, null /* conversationId */, BugleNotifications.UPDATE_MESSAGES)
            } else {
                LogUtil.w(LogUtil.BUGLE_DATAMODEL_TAG,
                    "DeleteConversationAction: Could not delete local conversation $conversationId")
                return@withContext
            }

            if (threadId >= 0) {
                val count = MmsUtils.deleteThread(threadId, cutoffTimestampMillis)
                if (count > 0) {
                    LogUtil.i(LogUtil.BUGLE_DATAMODEL_TAG,
                        "DeleteConversationAction: Deleted telephony thread $threadId " +
                            "(cutoffTimestamp = $cutoffTimestampMillis)")
                } else {
                    LogUtil.w(LogUtil.BUGLE_DATAMODEL_TAG,
                        "DeleteConversationAction: Could not delete thread from telephony: " +
                            "conversationId = $conversationId, thread id = $threadId")
                }
            } else {
                LogUtil.w(LogUtil.BUGLE_DATAMODEL_TAG,
                    "DeleteConversationAction: Local conversation $conversationId has an " +
                        "invalid telephony thread id; will delete messages individually")
                deleteConversationMessagesFromTelephony(db, conversationId)
            }

            // Finally, remove the conversation specific notification channel
            NotificationsUtil.deleteNotificationChannel(appContext, conversationId)
        }

    /**
     * telephony 逐消息删兜底(旧 DeleteConversationAction.deleteConversationMessagesFromTelephony
     * :130-160,1:1):会话未关联有效 telephony thread 时(Uncommon,如 Unknown Sender 会话)。
     */
    private fun deleteConversationMessagesFromTelephony(
        db: com.android.messaging.datamodel.DatabaseWrapper,
        conversationId: String,
    ) {
        val messageUris = ArrayList<android.net.Uri>()
        db.query(
            DatabaseHelper.MESSAGES_TABLE,
            arrayOf(MessageColumns.SMS_MESSAGE_URI),
            MessageColumns.CONVERSATION_ID + "=?",
            arrayOf(conversationId),
            null, null, null,
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val messageUri = cursor.getString(0)
                try {
                    messageUris.add(android.net.Uri.parse(messageUri))
                } catch (e: Exception) {
                    LogUtil.e(LogUtil.BUGLE_DATAMODEL_TAG,
                        "DeleteConversationAction: Could not parse message uri $messageUri")
                }
            }
        }
        for (messageUri in messageUris) {
            val count = MmsUtils.deleteMessage(messageUri)
            if (count > 0) {
                LogUtil.d(LogUtil.BUGLE_DATAMODEL_TAG,
                    "DeleteConversationAction: Deleted telephony message $messageUri")
            } else {
                LogUtil.w(LogUtil.BUGLE_DATAMODEL_TAG,
                    "DeleteConversationAction: Could not delete telephony message $messageUri")
            }
        }
    }

    override suspend fun markConversationRead(conversationId: String) =
        withContext(Dispatchers.IO) {
            // 直连体(旧 MarkAsReadAction.executeAction :52-91):telephony 已读回写 →
            // 本地 READ/SEEN 置 1 → BugleNotifications.update 刷通知(清已失效通知)。
            val db = DataModel.get().getDatabase()

            // Mark all messages in thread as read in telephony
            val threadId = BugleDatabaseOperations.getThreadId(db, conversationId)
            if (threadId != -1L) {
                MmsUtils.updateSmsReadStatus(threadId, Long.MAX_VALUE)
            }

            db.beginTransaction()
            try {
                val values = ContentValues()
                values.put(MessageColumns.CONVERSATION_ID, conversationId)
                values.put(MessageColumns.READ, 1)
                values.put(MessageColumns.SEEN, 1)     // if they read it, they saw it

                db.update(
                    DatabaseHelper.MESSAGES_TABLE, values,
                    "(" + MessageColumns.READ + " !=1 OR " +
                        MessageColumns.SEEN + " !=1 ) AND " +
                        MessageColumns.CONVERSATION_ID + "=?",
                    arrayOf(conversationId))
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
            // After marking messages as read, update the notifications. This will
            // clear the now stale notifications.
            BugleNotifications.update(false /*silent*/, BugleNotifications.UPDATE_ALL)
        }

    override suspend fun setConversationFocus(conversationId: String) {
        DataModel.get().setFocusedConversation(conversationId)
    }

    override suspend fun unsetConversationFocus() {
        DataModel.get().setFocusedConversation(null)
    }

    override suspend fun getOrCreateConversation(recipients: List<String>): String =
        withContext(Dispatchers.IO) {
            // 直连体(旧 GetOrCreateConversationAction.executeAction;共享核心在
            // ConversationOpsDirect,LaunchConversationData 的绑定回调流同源)。
            ConversationOpsDirect.getOrCreateConversationByRecipients(recipients)
                ?: throw IllegalStateException("getOrCreateConversation failed")
        }

    override suspend fun setDestinationBlocked(
        destination: String,
        blocked: Boolean,
        conversationId: String?,
    ) = withContext(Dispatchers.IO) {
        // 直连体(旧 UpdateDestinationBlockedAction.executeAction :107-125):
        // updateDestination 全行置位 → 会话联动归档/取消归档(archive 直连体同事务形状)。
        // toast 反馈主线程 post(旧 ActionMonitor 主线程回调同形,BugleActionToasts 同文案)。
        val db = DataModel.get().getDatabase()
        BugleDatabaseOperations.updateDestination(db, destination, blocked)
        var convId = conversationId
        if (convId == null) {
            convId = BugleDatabaseOperations
                .getConversationFromOtherParticipantDestination(db, destination)
        }
        if (convId != null) {
            db.beginTransaction()
            try {
                BugleDatabaseOperations.updateConversationArchiveStatusInTransaction(
                    db, convId, blocked)
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
        }
        ThreadUtil.getMainThreadHandler().post {
            Toast.makeText(
                appContext,
                if (blocked) {
                    com.android.messaging.R.string.update_destination_blocked
                } else {
                    com.android.messaging.R.string.update_destination_unblocked
                },
                Toast.LENGTH_LONG,
            ).show()
        }
        Unit
    }
}

/**
 * Hilt 绑定:把 :app 的 legacy 适配器装进单例图(`:core:data` DataModule.conversationRepository
 * 经此取得实现)。模块仅此一个绑定。
 */
@Module
@InstallIn(SingletonComponent::class)
abstract class LegacyConversationModule {
    @Binds
    @Singleton
    abstract fun bindLegacyConversationOperations(
        impl: LegacyConversationOperationsImpl,
    ): LegacyConversationOperations
}
