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

import android.content.Context
import android.net.Uri
import android.provider.Telephony
import android.text.TextUtils
import com.android.messaging.Factory
import com.android.messaging.datamodel.BugleDatabaseOperations.UPDATE_MODE_CLEAR_DRAFT
import com.android.messaging.datamodel.BugleDatabaseOperations.UPDATE_MODE_ADD_DRAFT
import com.android.messaging.datamodel.data.ConversationListItemData
import com.android.messaging.datamodel.data.MessageData
import com.android.messaging.datamodel.data.MessagePartData
import com.android.messaging.datamodel.data.ParticipantData
import com.android.messaging.sms.MmsUtils
import com.android.messaging.util.Assert
import com.android.messaging.util.LogUtil
import com.android.messaging.util.PhoneUtils
import dev.bipinnatus.messaging.core.data.di.QueueEngineAccess
import dev.bipinnatus.messaging.core.data.di.SyncAccess
import java.util.ArrayList

/**
 * S7b L2.3c:`datamodel/action` 五个消息写路径 Action 的直连收编(类已删,体逐行搬移):
 *  - [insertNewMessage](旧 InsertNewMessageAction.executeAction :122-194 + getSelf/createMessage/
 *    insertBroadcastSmsMessage/insertSendingSmsMessage/insertSendingMmsMessage 私有体);
 *  - [writeDraftMessage](旧 WriteDraftMessageAction.executeAction :37-65);
 *  - [deleteMessage](旧 DeleteMessageAction.doBackgroundWork :47-90);
 *  - [resendMessage](旧 ResendMessageAction.executeAction :54-90);
 *  - [redownloadMessage](旧 RedownloadMmsAction.executeAction :66-109)。
 *
 * 各体尾部的队列扳机已翻转为引擎等价(默认短信应用门下 pokeSendAndDownload——旧
 * schedule→queueActions→engine.enqueue 的同位直连)。消费方:LegacyMessagingOperationsImpl(U2 发送/草稿缝)、
 * NoConfirmationSmsSendService(直复 Service)、NotificationReceiver(通知重下载按钮)、
 * SendChainTestSupport/InsertNewMessageActionCharacterizationTest(裁判 harness)。
 *
 * 线程纪律与旧 Action 相同:**不得在主线程调用**(调用方负责后台线程,LegacyConversationOperations
 * 同款 withContext(IO) 由缝实现承载)。
 */
object MessagingOpsDirect {

    private val TAG = LogUtil.BUGLE_DATAMODEL_TAG

    // 旧 InsertNewMessageAction.sLastSentMessageTimestamp(-55)与孤儿 getter
    // getLastSentMessageTimestamp() 随类删除(引用扫描零调用方)。

    @JvmStatic
    fun insertNewMessage(draft: MessageData, requestedSubId: Int): MessageData? {
        var message: MessageData? = draft
        val db = DataModel.get().getDatabase()
        val conversationId = draft.getConversationId()

        val self = getSelf(db, conversationId, draft, requestedSubId)
            ?: return null
        draft.bindSelfId(self.getId())
        // If the user taps the Send button before the conversation draft is created/loaded by
        // ReadDraftDataAction (maybe the action service thread was busy), the MessageData may not
        // have the participant id set. It should be equal to the self id, so we'll use that.
        if (draft.getParticipantId() == null) {
            draft.bindParticipantId(self.getId())
        }

        val timestamp = System.currentTimeMillis()
        val recipients = BugleDatabaseOperations.getRecipientsForConversation(db, conversationId)
        if (recipients.size < 1) {
            LogUtil.w(TAG, "InsertNewMessageAction: message recipients is empty")
            return null
        }
        val subId = self.getSubId()
        LogUtil.i(TAG, "InsertNewMessageAction: inserting new message for subId $subId")

        // TODO: Work out whether to send with SMS or MMS (taking into account recipients)?
        val isSms = draft.getProtocol() == MessageData.PROTOCOL_SMS
        if (isSms) {
            var sendingConversationId: String? = conversationId
            if (recipients.size > 1) {
                // Broadcast SMS - put message in "fake conversation" before farming out to real 1:1
                val laterTimestamp = timestamp + 1
                // Send a single message
                insertBroadcastSmsMessage(conversationId, draft, subId, laterTimestamp, recipients)
                sendingConversationId = null
            }

            for (recipient in recipients) {
                // Start actual sending
                insertSendingSmsMessage(draft, subId, recipient, timestamp, sendingConversationId)
            }

            // Can now clear draft from conversation (deleting attachments if necessary)
            BugleDatabaseOperations.updateDraftMessageData(
                db, conversationId, null /* message */, UPDATE_MODE_CLEAR_DRAFT)
        } else {
            val timestampRoundedToSecond = 1000 * ((timestamp + 500) / 1000)
            // Write place holder message directly referencing parts from the draft
            val messageToSend = insertSendingMmsMessage(conversationId, draft, timestampRoundedToSecond)

            // Can now clear draft from conversation (preserving attachments which are now
            // referenced by messageToSend)
            BugleDatabaseOperations.updateDraftMessageData(
                db, conversationId, messageToSend, UPDATE_MODE_CLEAR_DRAFT)
        }
        // S7b L2.3d:ProcessPendingMessagesAction 删除——队列扳机翻转为引擎等价
        // (默认短信应用门与旧 queueActions 同位;非默认时旧行为=挂退避闹钟的死基建,
        // 由启动排水兜底)。
        if (PhoneUtils.getDefault().isDefaultSmsApp()) {
            QueueEngineAccess.pokeSendAndDownload(Factory.get().applicationContext, subId)
        }

        return message
    }

    /** 旧 InsertNewMessageAction.executeAction 的 null-self 早退分支(:134-137)。 */
    private fun getSelf(
        db: com.android.messaging.datamodel.DatabaseWrapper,
        conversationId: String?,
        message: MessageData,
        requestedSubId: Int,
    ): ParticipantData? {
        val self: ParticipantData?
        // Check if we are asked to bind to a non-default subId. This is directly passed in from
        // the UI thread so that the sub id may be locked as soon as the user clicks on the Send
        // button.
        if (requestedSubId != ParticipantData.DEFAULT_SELF_SUB_ID) {
            self = BugleDatabaseOperations.getOrCreateSelf(db, requestedSubId)
        } else {
            var selfId = message.getSelfId()
            if (selfId == null) {
                // The conversation draft provides no self id hint, meaning that 1) conversation
                // self id was not loaded AND 2) the user didn't pick a SIM from the SIM selector.
                // In this case, use the conversation's self id.
                val conversation = ConversationListItemData.getExistingConversation(db, conversationId)
                if (conversation != null) {
                    selfId = conversation.getSelfId()
                } else {
                    LogUtil.w(LogUtil.BUGLE_DATAMODEL_TAG, "Conversation " + conversationId +
                        "already deleted before sending draft message " +
                        message.getMessageId() + ". Aborting InsertNewMessageAction.")
                    return null
                }
            }

            // We do not use SubscriptionManager.DEFAULT_SUB_ID for sending a message, so we need
            // to bind the message to the system default subscription if it's unbound.
            val unboundSelf = BugleDatabaseOperations.getExistingParticipant(db, selfId)
            self = if (unboundSelf!!.getSubId() == ParticipantData.DEFAULT_SELF_SUB_ID) {
                val defaultSubId = PhoneUtils.getDefault().getDefaultSmsSubscriptionId()
                BugleDatabaseOperations.getOrCreateSelf(db, defaultSubId)
            } else {
                unboundSelf
            }
        }
        return self
    }

    /** 旧 createMessage(:239-286)。 */
    private fun createMessage(
        recipientsList: String,
        messageText: String,
        subjectText: String?,
        subId: Int,
    ): MessageData? {
        // First find the thread id for this list of participants.
        val participants = ArrayList<ParticipantData>()
        for (recipient in recipientsList.split(",").dropLastWhile { it.isEmpty() }.toTypedArray()) {
            participants.add(ParticipantData.getFromRawPhoneBySimLocale(recipient, subId))
        }
        if (participants.size == 0) {
            Assert.fail("InsertNewMessage: Empty participants")
            return null
        }

        val db = DataModel.get().getDatabase()
        BugleDatabaseOperations.sanitizeConversationParticipants(participants)
        val recipients = BugleDatabaseOperations.getRecipientsFromConversationParticipants(participants)
        if (recipients.size == 0) {
            Assert.fail("InsertNewMessage: Empty recipients")
            return null
        }

        val threadId = MmsUtils.getOrCreateThreadId(Factory.get().applicationContext, recipients)

        if (threadId < 0) {
            Assert.fail("InsertNewMessage: Couldn't get threadId in SMS db for these recipients: "
                + recipients)
            return null
        }

        val conversationId = BugleDatabaseOperations.getOrCreateConversation(
            db, threadId, false, participants)

        val self = BugleDatabaseOperations.getOrCreateSelf(db, subId)

        return if (TextUtils.isEmpty(subjectText)) {
            MessageData.createDraftSmsMessage(conversationId, self!!.getId(), messageText)
        } else {
            MessageData.createDraftMmsMessage(conversationId, self!!.getId(), messageText, subjectText)
        }
    }

    /** 旧 insertBroadcastSmsMessage(:288-339)。 */
    private fun insertBroadcastSmsMessage(
        conversationId: String?,
        message: MessageData,
        subId: Int,
        laterTimestamp: Long,
        recipients: ArrayList<String>,
    ) {
        LogUtil.v(TAG, "InsertNewMessageAction: Inserting broadcast SMS message " + message.getMessageId())
        val context = Factory.get().applicationContext
        val db = DataModel.get().getDatabase()

        // Inform sync that message is being added at timestamp
        // S6/C3: dirty-marker moved to the Room sync service (was SyncManager).
        SyncAccess.onNewMessageInserted(context, laterTimestamp)

        val threadId = BugleDatabaseOperations.getThreadId(db, conversationId)
        val address = TextUtils.join(" ", recipients)

        val messageText = message.getMessageText()
        // Insert message into telephony database sms message table
        val messageUri = MmsUtils.insertSmsMessage(
            context,
            Telephony.Sms.CONTENT_URI,
            subId,
            address,
            messageText,
            laterTimestamp,
            Telephony.Sms.STATUS_COMPLETE,
            Telephony.Sms.MESSAGE_TYPE_SENT, threadId)
        if (messageUri != null && !TextUtils.isEmpty(messageUri.toString())) {
            db.beginTransaction()
            try {
                message.updateSendingMessage(conversationId, messageUri, laterTimestamp)
                message.markMessageSent(laterTimestamp)

                BugleDatabaseOperations.insertNewMessageInTransaction(db, message)

                BugleDatabaseOperations.updateConversationMetadataInTransaction(
                    db, conversationId, message.getMessageId(), laterTimestamp,
                    false /* senderBlocked */, false /* shouldAutoSwitchSelfId */)
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }

            LogUtil.d(TAG, "InsertNewMessageAction: Inserted broadcast SMS message "
                + message.getMessageId() + ", uri = " + message.getSmsMessageUri())
        } else {
            // Ignore error as we only really care about the individual messages?
            LogUtil.e(TAG,
                "InsertNewMessageAction: No uri for broadcast SMS " + message.getMessageId()
                    + " inserted into telephony DB")
        }
    }

    /** 旧 insertSendingSmsMessage(:344-414)。 */
    private fun insertSendingSmsMessage(
        content: MessageData,
        subId: Int,
        recipient: String,
        timestamp: Long,
        sendingConversationId: String?,
    ): MessageData? {
        val context = Factory.get().applicationContext

        // Inform sync that message is being added at timestamp
        // S6/C3: dirty-marker moved to the Room sync service (was SyncManager).
        SyncAccess.onNewMessageInserted(context, timestamp)

        val db = DataModel.get().getDatabase()

        // Send a single message
        val threadId: Long
        val conversationId: String?
        if (sendingConversationId == null) {
            // For 1:1 message generated sending broadcast need to look up threadId+conversationId
            threadId = MmsUtils.getOrCreateSmsThreadId(context, recipient)
            conversationId = BugleDatabaseOperations.getOrCreateConversationFromRecipient(
                db, threadId, false /* sender blocked */,
                ParticipantData.getFromRawPhoneBySimLocale(recipient, subId))
        } else {
            // Otherwise just look up threadId
            threadId = BugleDatabaseOperations.getThreadId(db, sendingConversationId)
            conversationId = sendingConversationId
        }

        val messageText = content.getMessageText()

        // Insert message into telephony database sms message table
        val messageUri = MmsUtils.insertSmsMessage(
            context,
            Telephony.Sms.CONTENT_URI,
            subId,
            recipient,
            messageText,
            timestamp,
            Telephony.Sms.STATUS_NONE,
            Telephony.Sms.MESSAGE_TYPE_SENT, threadId)

        var message: MessageData? = null
        if (messageUri != null && !TextUtils.isEmpty(messageUri.toString())) {
            db.beginTransaction()
            try {
                message = MessageData.createDraftSmsMessage(
                    conversationId, content.getSelfId(), messageText)
                message.updateSendingMessage(conversationId, messageUri, timestamp)

                BugleDatabaseOperations.insertNewMessageInTransaction(db, message)

                // Do not update the conversation summary to reflect autogenerated 1:1 messages
                if (sendingConversationId != null) {
                    BugleDatabaseOperations.updateConversationMetadataInTransaction(
                        db, conversationId, message.getMessageId(), timestamp,
                        false /* senderBlocked */, false /* shouldAutoSwitchSelfId */)
                }
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }

            LogUtil.d(TAG, "InsertNewMessageAction: Inserted SMS message "
                + message.getMessageId() + " (uri = " + message.getSmsMessageUri()
                + ", timestamp = " + message.getReceivedTimeStamp() + ")")
        } else {
            LogUtil.e(TAG, "InsertNewMessageAction: No uri for SMS inserted into telephony DB")
        }

        return message
    }

    /** 旧 insertSendingMmsMessage(:419-449)。 */
    private fun insertSendingMmsMessage(
        conversationId: String?,
        message: MessageData,
        timestamp: Long,
    ): MessageData {
        val db = DataModel.get().getDatabase()
        db.beginTransaction()
        try {
            // Insert "draft" message as placeholder until the final message is written to
            // the telephony db
            message.updateSendingMessage(conversationId, null /* messageUri */, timestamp)

            // No need to inform SyncManager as message currently has no Uri...
            BugleDatabaseOperations.insertNewMessageInTransaction(db, message)

            BugleDatabaseOperations.updateConversationMetadataInTransaction(
                db, conversationId, message.getMessageId(), timestamp,
                false /* senderBlocked */, false /* shouldAutoSwitchSelfId */)

            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }

        LogUtil.d(TAG, "InsertNewMessageAction: Inserted MMS message "
            + message.getMessageId() + " (timestamp = " + timestamp + ")")

        return message
    }

    /**
     * 旧四参静态入口(:77-82)+ createMessage 编排(:122-130 的 message==null 分支)。
     * 空收件人/空文本的 Assert.fail 前置(:108-110)在 [LegacyMessagingOperationsImpl]
     * 与 NoConfirmationSmsSendService 的调用面等价保留。
     */
    @JvmStatic
    fun insertNewMessage(
        subId: Int,
        recipients: String,
        messageText: String,
        subject: String?,
    ): MessageData? {
        val message = createMessage(recipients, messageText, subject, subId)
            ?: return null
        return insertNewMessage(message, ParticipantData.DEFAULT_SELF_SUB_ID)
    }

    /**
     * 旧 WriteDraftMessageAction.executeAction(:37-65)直连体;返回 messageId(旧返回值)。
     */
    @JvmStatic
    fun writeDraftMessage(conversationId: String, message: MessageData): String? {
        val db = DataModel.get().getDatabase()
        if (message.getSelfId() == null || message.getParticipantId() == null) {
            // This could happen when this occurs before the draft message is loaded
            // In this case, we just use the conversation's current self id as draft's
            // self id and/or participant id
            val conversation = ConversationListItemData.getExistingConversation(db, conversationId)
            if (conversation != null) {
                val senderAndSelf = conversation.getSelfId()
                if (message.getSelfId() == null) {
                    message.bindSelfId(senderAndSelf)
                }
                if (message.getParticipantId() == null) {
                    message.bindParticipantId(senderAndSelf)
                }
            } else {
                LogUtil.w(LogUtil.BUGLE_DATAMODEL_TAG, "Conversation " + conversationId +
                    "already deleted before saving draft message " +
                    message.getMessageId() + ". Aborting WriteDraftMessageAction.")
                return null
            }
        }
        // Drafts are only kept in the local DB...
        return BugleDatabaseOperations.updateDraftMessageData(
            db, conversationId, message, UPDATE_MODE_ADD_DRAFT)
    }

    /**
     * 旧 DeleteMessageAction.doBackgroundWork(:47-90)直连体:本地删先行(与 sync 竞态
     * 注释照旧),telephony 侧按 sms_message_uri 逐条删。
     */
    @JvmStatic
    fun deleteMessage(messageId: String) {
        val db = DataModel.get().getDatabase()

        if (!TextUtils.isEmpty(messageId)) {
            // Check message still exists
            val message = BugleDatabaseOperations.readMessage(db, messageId)
            if (message != null) {
                // Delete from local DB
                var count = BugleDatabaseOperations.deleteMessage(db, messageId)
                if (count > 0) {
                    LogUtil.i(TAG, "DeleteMessageAction: Deleted local message " + messageId)
                } else {
                    LogUtil.w(TAG, "DeleteMessageAction: Could not delete local message " + messageId)
                }
                // We may have changed the conversation list

                val messageUri = message.getSmsMessageUri()
                if (messageUri != null) {
                    // Delete from telephony DB
                    count = MmsUtils.deleteMessage(messageUri)
                    if (count > 0) {
                        LogUtil.i(TAG, "DeleteMessageAction: Deleted telephony message " + messageUri)
                    } else {
                        LogUtil.w(TAG, "DeleteMessageAction: Could not delete message from "
                            + "telephony: messageId = " + messageId + ", telephony uri = "
                            + messageUri)
                    }
                } else {
                    LogUtil.i(TAG, "DeleteMessageAction: Local message " + messageId
                        + " has no telephony uri.")
                }
            } else {
                LogUtil.w(TAG, "DeleteMessageAction: Message " + messageId + " no longer exists")
            }
        }
    }

    /**
     * 旧 ResendMessageAction.executeAction(:54-90)直连体:仅 canResendMessage 态生效,
     * 状态回 YET_TO_SEND + retry_start=now,队列扳机按 self 的 subId。返回 message(旧返回值)。
     */
    @JvmStatic
    fun resendMessage(messageId: String): MessageData? {
        val db = DataModel.get().getDatabase()
        val message = BugleDatabaseOperations.readMessage(db, messageId)
        if (message != null && message.canResendMessage()) {
            val isMms = message.getIsMms()
            var timestamp = System.currentTimeMillis()
            if (isMms) {
                timestamp = 1000 * ((timestamp + 500) / 1000)
            }
            LogUtil.i(TAG, "ResendMessageAction: Resending message " + messageId
                + "; changed timestamp from " + message.getReceivedTimeStamp() + " to " + timestamp)
            val values = android.content.ContentValues()
            values.put(DatabaseHelper.MessageColumns.STATUS, MessageData.BUGLE_STATUS_OUTGOING_YET_TO_SEND)
            values.put(DatabaseHelper.MessageColumns.RETRY_START_TIMESTAMP, timestamp)
            BugleDatabaseOperations.updateMessageRow(db, message.getMessageId(), values)
            // S7b L2.3d:队列扳机翻转(pokeSendAndDownload,默认短信应用门同旧 queueActions)。
            if (PhoneUtils.getDefault().isDefaultSmsApp()) {
                QueueEngineAccess.pokeSendAndDownload(
                    Factory.get().applicationContext,
                    BugleDatabaseOperations.getSelfSubscriptionId(db, message.getSelfId()))
            }
            return message
        } else {
            var error = "ResendMessageAction: Cannot resend message " + messageId + "; "
            error += if (message != null) {
                "status = " + MessageData.getStatusDescription(message.getStatus())
            } else {
                "not found in database"
            }
            LogUtil.e(LogUtil.BUGLE_TAG, error)
            return null
        }
    }

    /**
     * 旧 RedownloadMmsAction.executeAction(:66-109)直连体:仅 canRedownloadMessage 态生效,
     * 状态回 RETRYING_MANUAL_DOWNLOAD + retry_start=now,队列扳机 + 通知刷新(成功失败都刷,
     * 以清 heads-up 通知)。返回 message(旧返回值)。
     */
    @JvmStatic
    fun redownloadMessage(messageId: String): MessageData? {
        val db = DataModel.get().getDatabase()
        var message = BugleDatabaseOperations.readMessage(db, messageId)
        if (message != null && message.canRedownloadMessage()) {
            val timestamp = System.currentTimeMillis()
            val values = android.content.ContentValues(2)
            values.put(DatabaseHelper.MessageColumns.STATUS,
                MessageData.BUGLE_STATUS_INCOMING_RETRYING_MANUAL_DOWNLOAD)
            values.put(DatabaseHelper.MessageColumns.RETRY_START_TIMESTAMP, timestamp)

            // Row must exist as was just loaded above (on ActionService thread)
            BugleDatabaseOperations.updateMessageRow(db, message.getMessageId(), values)

            // Whether we succeeded or failed we will check and maybe schedule some more work
            // S7b L2.3d:队列扳机翻转(pokeSendAndDownload,默认短信应用门同旧 queueActions)。
            if (PhoneUtils.getDefault().isDefaultSmsApp()) {
                QueueEngineAccess.pokeSendAndDownload(
                    Factory.get().applicationContext,
                    BugleDatabaseOperations.getSelfSubscriptionId(db, message.getSelfId()))
            }
        } else {
            message = null
            LogUtil.e(LogUtil.BUGLE_TAG, "Attempt to download a missing or un-redownloadable message")
        }
        // Immediately update the notifications in case we came from the download action from a
        // heads-up notification. This will dismiss the heads-up notification.
        BugleNotifications.update(false /* silent */, BugleNotifications.UPDATE_ALL)
        return message
    }

    /**
     * 异步包装(NotificationReceiver 通知按钮入口,BroadcastReceiver 主线程):后台单发
     * 执行器承载(旧 ActionService 工作线程同型)。
     */
    @JvmStatic
    fun redownloadMessageAsync(messageId: String) {
        java.util.concurrent.Executors.newSingleThreadExecutor().execute {
            redownloadMessage(messageId)
        }
    }
}
