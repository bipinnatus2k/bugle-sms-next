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

package com.android.messaging.datamodel

import android.content.ContentResolver
import android.content.ContentValues
import android.database.Cursor
import android.database.sqlite.SQLiteDoneException
import android.database.sqlite.SQLiteStatement
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.support.v7.mms.pdu.ContentType
import android.text.TextUtils

import androidx.collection.ArrayMap
import androidx.collection.SimpleArrayMap

import com.android.messaging.Factory
import com.android.messaging.datamodel.DatabaseHelper.ConversationColumns
import com.android.messaging.datamodel.DatabaseHelper.ConversationParticipantsColumns
import com.android.messaging.datamodel.DatabaseHelper.MessageColumns
import com.android.messaging.datamodel.DatabaseHelper.PartColumns
import com.android.messaging.datamodel.DatabaseHelper.ParticipantColumns
import com.android.messaging.datamodel.data.ConversationListItemData
import com.android.messaging.datamodel.data.MessageData
import com.android.messaging.datamodel.data.MessagePartData
import com.android.messaging.datamodel.data.ParticipantData
import com.android.messaging.sms.MmsUtils
import com.android.messaging.ui.UIIntents
import com.android.messaging.util.Assert
import com.android.messaging.util.Assert.DoesNotRunOnMainThread
import com.android.messaging.util.AvatarUriUtil
import com.android.messaging.util.LogUtil
import com.android.messaging.util.PhoneUtils
import com.android.messaging.util.UriUtil

import java.io.IOException
import java.util.HashSet

/**
 * This class manages updating our local database
 *
 * S7b L3.3: Java -> Kotlin 忠实搬移。unwrap getOrCreateConversation/participant/metadata
 * refresh 等在岗体逐行转;SQL/ContentValues/投影逐字节保留;
 * sNormalizedPhoneNumberToParticipantIdCache @JvmField 同名静态字段
 * (CharacterizationTestRule 反射清空锚点)。
 */
object BugleDatabaseOperations {
    // 原文各查询的 selectionArgs 以 Java 平台类型直传(String[] 容忍 null 元素,绑定为 SQL NULL);
    // Kotlin 侧 Array<String> 非空约束下以此显式转换保形(null 元素沿旧路径流动,零漂移)。
    @Suppress("UNCHECKED_CAST")
    private fun argsOf(vararg values: String?): Array<String> = values as Array<String>

    /**
     * Convert list of recipient strings (email/phone number) into list of ConversationParticipants
     *
     * @param recipients The recipient list
     * @param refSubId The subId used to normalize phone numbers in the recipients
     */
    @JvmStatic
    internal fun getConversationParticipantsFromRecipients(
        recipients: List<String>?,
        refSubId: Int,
    ): MutableList<ParticipantData> {
        // Generate a list of partially formed participants
        val participants = ArrayList<ParticipantData>()

        if (recipients != null) {
            for (recipient in recipients) {
                participants.add(ParticipantData.getFromRawPhoneBySimLocale(recipient, refSubId))
            }
        }
        return participants
    }

    /**
     * Sanitize a given list of conversation participants by de-duping and stripping out self
     * phone number in group conversation.
     */
    @JvmStatic
    @DoesNotRunOnMainThread
    fun sanitizeConversationParticipants(participants: MutableList<ParticipantData>) {
        Assert.isNotMainThread()
        if (participants.size > 0) {
            // First remove redundant phone numbers(null 归一化目标可入集,Java HashSet 语义)
            val recipients = HashSet<String?>()
            for (i in participants.indices.reversed()) {
                val recipient = participants[i].getNormalizedDestination()
                if (!recipients.contains(recipient)) {
                    recipients.add(recipient)
                } else {
                    participants.removeAt(i)
                }
            }
            if (participants.size > 1) {
                // Remove self phone number from group conversation.
                val selfNumbers =
                    PhoneUtils.getDefault().getNormalizedSelfNumbers()
                var removed = 0
                // Do this two-pass scan to avoid unnecessary memory allocation.
                // Prescan to count the self numbers in the list
                for (p in participants) {
                    if (selfNumbers.contains(p.getNormalizedDestination())) {
                        removed++
                    }
                }
                // If all are self numbers, maybe that's what the user wants, just leave
                // the participants as is. Otherwise, do another scan to remove self numbers.
                if (removed < participants.size) {
                    for (i in participants.indices.reversed()) {
                        val recipient = participants[i].getNormalizedDestination()
                        if (selfNumbers.contains(recipient)) {
                            participants.removeAt(i)
                        }
                    }
                }
            }
        }
    }

    /**
     * Convert list of ConversationParticipants into recipient strings (email/phone number)
     */
    @JvmStatic
    @DoesNotRunOnMainThread
    fun getRecipientsFromConversationParticipants(
        participants: List<ParticipantData>,
    ): ArrayList<String> {
        Assert.isNotMainThread()
        // First find the thread id for this list of participants.
        val recipients = ArrayList<String>()

        for (participant in participants) {
            recipients.add(participant.getSendDestination()!!)
        }
        return recipients
    }

    /**
     * Get or create a conversation based on the message's thread id
     *
     * NOTE: There are phones on which you can't get the recipients from the thread id for SMS
     * until you have a message, so use getOrCreateConversationFromRecipient instead.
     *
     * TODO: Should this be in MMS/SMS code?
     *
     * @param db the database
     * @param threadId The message's thread
     * @param senderBlocked Flag whether sender of message is in blocked people list
     * @param refSubId The reference subId for canonicalize phone numbers
     * @return conversationId
     */
    @JvmStatic
    @DoesNotRunOnMainThread
    fun getOrCreateConversationFromThreadId(db: DatabaseWrapper,
        threadId: Long, senderBlocked: Boolean, refSubId: Int): String? {
        Assert.isNotMainThread()
        val recipients = MmsUtils.getRecipientsByThread(threadId)
        val participants =
            getConversationParticipantsFromRecipients(recipients, refSubId)

        return getOrCreateConversation(db, threadId, senderBlocked,
            ArrayList(participants))
    }

    /**
     * Get or create a conversation based on provided recipient
     *
     * @param db the database
     * @param threadId The message's thread
     * @param senderBlocked Flag whether sender of message is in blocked people list
     * @param recipient recipient for thread
     * @return conversationId
     */
    @JvmStatic
    @DoesNotRunOnMainThread
    fun getOrCreateConversationFromRecipient(db: DatabaseWrapper,
        threadId: Long, senderBlocked: Boolean, recipient: ParticipantData): String? {
        Assert.isNotMainThread()
        val recipients = ArrayList<ParticipantData>(1)
        recipients.add(recipient)
        return getOrCreateConversation(db, threadId, senderBlocked, recipients)
    }

    /**
     * Get or create a conversation based on provided participants
     *
     * @param db the database
     * @param threadId The message's thread
     * @param archived Flag whether the conversation should be created archived
     * @param participants list of conversation participants
     * @return a conversation id
     */
    @JvmStatic
    @DoesNotRunOnMainThread
    fun getOrCreateConversation(db: DatabaseWrapper, threadId: Long,
        archived: Boolean, participants: ArrayList<ParticipantData>): String? {
        Assert.isNotMainThread()

        // Check to see if this conversation is already in out local db cache
        var conversationId = getExistingConversation(db, threadId,
            false)

        // 体内统一以 kotlin List 流转(参数保持 ArrayList 以兼容 Java 调用方 SendChainTestSupport)
        val participantsList: List<ParticipantData> = participants.toList()
        if (conversationId == null) {
            val conversationName = ConversationListItemData.generateConversationName(
                participantsList)

            // Create the conversation with the default self participant which always maps to
            // the system default subscription.
            val self = ParticipantData.getSelfParticipant(
                ParticipantData.DEFAULT_SELF_SUB_ID)

            db.beginTransaction()
            try {
                // Look up the "self" participantId (creating if necessary)
                val selfId =
                    getOrCreateParticipantInTransaction(db, self)
                // Create a new conversation
                conversationId = createConversationInTransaction(
                    db, threadId, conversationName, selfId, participantsList, archived)
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
        }

        return conversationId
    }

    /**
     * Get a conversation from the local DB based on the message's thread id.
     *
     * @param dbWrapper     The database
     * @param threadId      The message's thread in the SMS database
     * @param senderBlocked Flag whether sender of message is in blocked people list
     * @return The existing conversation id or null
     */
    @JvmStatic
    @DoesNotRunOnMainThread
    fun getExistingConversation(dbWrapper: DatabaseWrapper,
        threadId: Long, senderBlocked: Boolean): String? {
        Assert.isNotMainThread()
        var conversationId: String? = null

        dbWrapper.rawQuery("SELECT " + ConversationColumns._ID +
            " FROM " + DatabaseHelper.CONVERSATIONS_TABLE +
            " WHERE " + ConversationColumns.SMS_THREAD_ID + "=" + threadId,
            null).use { cursor ->
            // Look for an existing conversation in the db with this thread id

            if (cursor.moveToFirst()) {
                Assert.isTrue(cursor.count == 1)
                conversationId = cursor.getString(0)
            }
        }

        return conversationId
    }

    /**
     * Get the thread id for an existing conversation from the local DB.
     *
     * @param dbWrapper The database
     * @param conversationId The conversation to look up thread for
     * @return The thread id. Returns -1 if the conversation was not found or if it was found
     * but the thread column was NULL.
     */
    @JvmStatic
    @DoesNotRunOnMainThread
    fun getThreadId(dbWrapper: DatabaseWrapper, conversationId: String?): Long {
        Assert.isNotMainThread()
        var threadId: Long = -1

        dbWrapper.query(DatabaseHelper.CONVERSATIONS_TABLE,
            arrayOf(ConversationColumns.SMS_THREAD_ID),
            ConversationColumns._ID + " =?",
            argsOf(conversationId),
            null, null, null).use { cursor ->
            if (cursor.moveToFirst()) {
                Assert.isTrue(cursor.count == 1)
                if (!cursor.isNull(0)) {
                    threadId = cursor.getLong(0)
                }
            }
        }

        return threadId
    }

    @JvmStatic
    @DoesNotRunOnMainThread
    fun isBlockedDestination(db: DatabaseWrapper, destination: String?): Boolean {
        Assert.isNotMainThread()
        return isBlockedParticipant(db, destination, ParticipantColumns.NORMALIZED_DESTINATION)
    }

    @JvmStatic
    internal fun isBlockedParticipant(db: DatabaseWrapper, participantId: String?): Boolean {
        return isBlockedParticipant(db, participantId, ParticipantColumns._ID)
    }

    internal fun isBlockedParticipant(db: DatabaseWrapper, value: String?,
        column: String): Boolean {
        db.query(DatabaseHelper.PARTICIPANTS_TABLE,
            arrayOf(ParticipantColumns.BLOCKED),
            column + "=? AND " + ParticipantColumns.SUB_ID + "=?",
            argsOf(value,
                java.lang.String.valueOf(ParticipantData.OTHER_THAN_SELF_SUB_ID)),
            null, null, null).use { cursor ->
            Assert.inRange(cursor.count, 0, 1)
            if (cursor.moveToFirst()) {
                return cursor.getInt(0) == 1
            }
        }
        return false // if there's no row, it's not blocked :-)
    }

    /**
     * Create a conversation in the local DB based on the message's thread id.
     *
     * It's up to the caller to make sure that this is all inside a transaction.  It will return
     * null if it's not in the local DB.
     *
     * @param dbWrapper     The database
     * @param threadId      The message's thread
     * @param selfId        The selfId to make default for this conversation
     * @param archived      Flag whether the conversation should be created archived
     * @return The existing conversation id or new conversation id
     */
    internal fun createConversationInTransaction(dbWrapper: DatabaseWrapper,
        threadId: Long, conversationName: String?, selfId: String?,
        participants: List<ParticipantData>, archived: Boolean): String? {
        // We want conversation and participant creation to be atomic
        Assert.isTrue(dbWrapper.unwrap().inTransaction())
        var hasEmailAddress = false
        for (participant in participants) {
            Assert.isTrue(!participant.isSelf())
            if (participant.isEmail()) {
                hasEmailAddress = true
            }
        }

        // TODO : Conversations state - normal vs. archived

        // Insert a new local conversation for this thread id
        val values = ContentValues()
        values.put(ConversationColumns.SMS_THREAD_ID, threadId)
        // Start with conversation hidden - sending a message or saving a draft will change that
        values.put(ConversationColumns.SORT_TIMESTAMP, 0L)
        values.put(ConversationColumns.CURRENT_SELF_ID, selfId)
        values.put(ConversationColumns.PARTICIPANT_COUNT, participants.size)
        values.put(ConversationColumns.INCLUDE_EMAIL_ADDRESS, if (hasEmailAddress) 1 else 0)
        if (archived) {
            values.put(ConversationColumns.ARCHIVE_STATUS, 1)
        }

        fillParticipantData(values, participants)

        val conversationRowId = dbWrapper.insert(DatabaseHelper.CONVERSATIONS_TABLE, null,
            values)

        Assert.isTrue(conversationRowId != -1L)
        if (conversationRowId == -1L) {
            LogUtil.e(TAG, "BugleDatabaseOperations : failed to insert conversation into table")
            return null
        }

        val conversationId = java.lang.String.valueOf(conversationRowId)

        // Make sure that participants are added for this conversation
        for (participant in participants) {
            // TODO: Use blocking information
            addParticipantToConversation(dbWrapper, participant, conversationId)
        }

        // Now fully resolved participants available can update conversation name / avatar.
        // b/16437575: We cannot use the participants directly, but instead have to call
        // getParticipantsForConversation() to retrieve the actual participants. This is needed
        // because the call to addParticipantToConversation() won't fill up the ParticipantData
        // if the participant already exists in the participant table. For example, say you have
        // an existing conversation with John. Now if you create a new group conversation with
        // Jeff & John with only their phone numbers, then when we try to add John's number to the
        // group conversation, we see that he's already in the participant table, therefore we
        // short-circuit any steps to actually fill out the ParticipantData for John other than
        // just returning his participant id. Eventually, the ParticipantData we have is still the
        // raw data with just the phone number. getParticipantsForConversation(), on the other
        // hand, will fill out all the info for each participant from the participants table.
        updateConversationNameAndAvatarInTransaction(dbWrapper, conversationId,
            getParticipantsForConversation(dbWrapper, conversationId))

        return conversationId
    }

    // Internal
    private fun addParticipantToConversation(dbWrapper: DatabaseWrapper,
        participant: ParticipantData, conversationId: String) {
        val participantId: String = getOrCreateParticipantInTransaction(dbWrapper, participant)
        Assert.notNull(participantId)

        // Add the participant to the conversation participants table
        val values = ContentValues()
        values.put(ConversationParticipantsColumns.CONVERSATION_ID, conversationId)
        values.put(ConversationParticipantsColumns.PARTICIPANT_ID, participantId)
        dbWrapper.insert(DatabaseHelper.CONVERSATION_PARTICIPANTS_TABLE, null, values)
    }

    private fun fillParticipantData(values: ContentValues,
        participants: List<ParticipantData>?) {
        if (participants != null && !participants.isEmpty()) {
            val avatarUri = AvatarUriUtil.createAvatarUri(participants)
            values.put(ConversationColumns.ICON, avatarUri.toString())

            val contactId: Long
            var lookupKey: String?
            var destination: String?
            if (participants.size == 1) {
                val firstParticipant = participants[0]
                contactId = firstParticipant.getContactId()
                lookupKey = firstParticipant.getLookupKey()
                destination = firstParticipant.getNormalizedDestination()
            } else {
                contactId = 0
                lookupKey = null
                destination = null
            }

            values.put(ConversationColumns.PARTICIPANT_CONTACT_ID, contactId)
            values.put(ConversationColumns.PARTICIPANT_LOOKUP_KEY, lookupKey)
            values.put(ConversationColumns.OTHER_PARTICIPANT_NORMALIZED_DESTINATION, destination)
        }
    }

    /**
     * Delete conversation and associated messages/parts
     */
    @JvmStatic
    @DoesNotRunOnMainThread
    fun deleteConversation(dbWrapper: DatabaseWrapper,
        conversationId: String?, cutoffTimestamp: Long): Boolean {
        Assert.isNotMainThread()
        dbWrapper.beginTransaction()
        var conversationDeleted = false
        var conversationMessagesDeleted: Boolean
        try {
            // Delete existing messages
            if (cutoffTimestamp == java.lang.Long.MAX_VALUE) {
                // Delete parts and messages
                dbWrapper.delete(DatabaseHelper.MESSAGES_TABLE,
                    MessageColumns.CONVERSATION_ID + "=?", argsOf(conversationId))
                conversationMessagesDeleted = true
            } else {
                // Delete all messages prior to the cutoff
                dbWrapper.delete(DatabaseHelper.MESSAGES_TABLE,
                    MessageColumns.CONVERSATION_ID + "=? AND " +
                        MessageColumns.RECEIVED_TIMESTAMP + "<=?",
                    argsOf(conversationId, java.lang.String.valueOf(cutoffTimestamp)))

                // Delete any draft message. The delete above may not always include the draft,
                // because under certain scenarios (e.g. sending messages in progress), the draft
                // timestamp can be larger than the cutoff time, which is generally the conversation
                // sort timestamp. Because of how the sms/mms provider works on some newer
                // devices, it's important that we never delete all the messages in a conversation
                // without also deleting the conversation itself (see b/20262204 for details).
                dbWrapper.delete(DatabaseHelper.MESSAGES_TABLE,
                    MessageColumns.STATUS + "=? AND " + MessageColumns.CONVERSATION_ID + "=?",
                    argsOf(
                        java.lang.String.valueOf(MessageData.BUGLE_STATUS_OUTGOING_DRAFT),
                        conversationId))

                // Check to see if there are any messages left in the conversation
                val count = dbWrapper.queryNumEntries(DatabaseHelper.MESSAGES_TABLE,
                    MessageColumns.CONVERSATION_ID + "=?", argsOf(conversationId))
                conversationMessagesDeleted = count == 0L

                // Log detail information if there are still messages left in the conversation
                if (!conversationMessagesDeleted) {
                    val maxTimestamp =
                        getConversationMaxTimestamp(dbWrapper, conversationId)
                    LogUtil.w(TAG, "BugleDatabaseOperations:"
                        + " cannot delete all messages in a conversation"
                        + ", after deletion: count=" + count
                        + ", max timestamp=" + maxTimestamp
                        + ", cutoff timestamp=" + cutoffTimestamp)
                }
            }

            if (conversationMessagesDeleted) {
                // Delete conversation row
                val count = dbWrapper.delete(DatabaseHelper.CONVERSATIONS_TABLE,
                    ConversationColumns._ID + "=?", argsOf(conversationId))
                conversationDeleted = count > 0
            }
            dbWrapper.setTransactionSuccessful()
        } finally {
            dbWrapper.endTransaction()
        }
        return conversationDeleted
    }

    /**
     * Get the max received timestamp of a conversation's messages
     */
    private fun getConversationMaxTimestamp(dbWrapper: DatabaseWrapper,
        conversationId: String?): Long {
        val cursor = dbWrapper.query(
            DatabaseHelper.MESSAGES_TABLE,
            arrayOf(MAX_RECEIVED_TIMESTAMP),
            MessageColumns.CONVERSATION_ID + "=?",
            argsOf(conversationId),
            null, null, null)
        if (cursor != null) {
            cursor.use {
                if (it.moveToFirst()) {
                    return it.getLong(0)
                }
            }
        }
        return 0
    }

    @JvmStatic
    @DoesNotRunOnMainThread
    fun updateConversationMetadataInTransaction(dbWrapper: DatabaseWrapper,
        conversationId: String?, messageId: String?, latestTimestamp: Long,
        keepArchived: Boolean, smsServiceCenter: String?,
        shouldAutoSwitchSelfId: Boolean) {
        Assert.isNotMainThread()
        Assert.isTrue(dbWrapper.unwrap().inTransaction())

        val values = ContentValues()
        values.put(ConversationColumns.LATEST_MESSAGE_ID, messageId)
        values.put(ConversationColumns.SORT_TIMESTAMP, latestTimestamp)
        if (!TextUtils.isEmpty(smsServiceCenter)) {
            values.put(ConversationColumns.SMS_SERVICE_CENTER, smsServiceCenter)
        }

        // When the conversation gets updated with new messages, unarchive the conversation unless
        // the sender is blocked, or we have been told to keep it archived.
        if (!keepArchived) {
            values.put(ConversationColumns.ARCHIVE_STATUS, 0)
        }

        val message = readMessage(dbWrapper, messageId)
        addSnippetTextAndPreviewToContentValues(message, false /* showDraft */, values)

        if (shouldAutoSwitchSelfId) {
            addSelfIdAutoSwitchInfoToContentValues(dbWrapper, message, conversationId, values)
        }

        // Conversation always exists as this method is called from ActionService only after
        // reading and if necessary creating the conversation.
        updateConversationRow(dbWrapper, conversationId, values)

        if (shouldAutoSwitchSelfId) {
            // Normally, the draft message compose UI trusts its UI state for providing up-to-date
            // conversation self id. Therefore, notify UI through local broadcast receiver about
            // this external change so the change can be properly reflected.
            UIIntents.get().broadcastConversationSelfIdChange(dbWrapper.context,
                conversationId, getConversationSelfId(dbWrapper, conversationId))
        }
    }

    @JvmStatic
    @DoesNotRunOnMainThread
    fun updateConversationMetadataInTransaction(db: DatabaseWrapper,
        conversationId: String?, messageId: String?, latestTimestamp: Long,
        keepArchived: Boolean, shouldAutoSwitchSelfId: Boolean) {
        Assert.isNotMainThread()
        updateConversationMetadataInTransaction(
            db, conversationId, messageId, latestTimestamp, keepArchived, null,
            shouldAutoSwitchSelfId)
    }

    @JvmStatic
    @DoesNotRunOnMainThread
    fun updateConversationArchiveStatusInTransaction(dbWrapper: DatabaseWrapper,
        conversationId: String?, isArchived: Boolean) {
        Assert.isNotMainThread()
        Assert.isTrue(dbWrapper.unwrap().inTransaction())
        val values = ContentValues()
        values.put(ConversationColumns.ARCHIVE_STATUS, if (isArchived) 1 else 0)
        updateConversationRowIfExists(dbWrapper, conversationId, values)
    }

    internal fun addSnippetTextAndPreviewToContentValues(message: MessageData?,
        showDraft: Boolean, values: ContentValues) {
        values.put(ConversationColumns.SHOW_DRAFT, if (showDraft) 1 else 0)
        values.put(ConversationColumns.SNIPPET_TEXT, message?.getMessageText())
        values.put(ConversationColumns.SUBJECT_TEXT, message?.getMmsSubject())

        var type: String? = null
        var uriString: String? = null
        if (message != null) {
            for (part in message.getParts()) {
                if (part.isAttachment() &&
                    ContentType.isConversationListPreviewableType(part.getContentType())
                ) {
                    uriString = part.getContentUri().toString()
                    type = part.getContentType()
                    break
                }
            }
        }
        values.put(ConversationColumns.PREVIEW_CONTENT_TYPE, type)
        values.put(ConversationColumns.PREVIEW_URI, uriString)
    }

    /**
     * Adds self-id auto switch info for a conversation if the last message has a different
     * subscription than the conversation's.
     * @return true if self id will need to be changed, false otherwise.
     */
    internal fun addSelfIdAutoSwitchInfoToContentValues(dbWrapper: DatabaseWrapper,
        message: MessageData?, conversationId: String?, values: ContentValues): Boolean {
        // Only auto switch conversation self for incoming messages.
        // (原文 message.getIsIncoming() 直调——readMessage 为 null 时 Java 即 NPE,保持同型)
        if (!message!!.getIsIncoming()) {
            return false
        }

        val conversationSelfId = getConversationSelfId(dbWrapper, conversationId)
        val messageSelfId = message.getSelfId()

        if (conversationSelfId == null || messageSelfId == null) {
            return false
        }

        // Get the sub IDs in effect for both the message and the conversation and compare them:
        // 1. If message is unbound (using default sub id), then the message was sent with
        //    pre-MSIM support. Don't auto-switch because we don't know the subscription for the
        //    message.
        // 2. If message is bound,
        //    i. If conversation is unbound, use the system default sub id as its effective sub.
        //    ii. If conversation is bound, use its subscription directly.
        //    Compare the message sub id with the conversation's effective sub id. If they are
        //    different, auto-switch the conversation to the message's sub.
        val conversationSelf = getExistingParticipant(dbWrapper,
            conversationSelfId)
        val messageSelf = getExistingParticipant(dbWrapper, messageSelfId)
        if (messageSelf == null || !messageSelf.isActiveSubscription()) {
            // Don't switch if the message subscription is no longer active.
            return false
        }
        val messageSubId = messageSelf.getSubId()
        if (messageSubId == ParticipantData.DEFAULT_SELF_SUB_ID) {
            return false
        }

        val conversationEffectiveSubId =
            PhoneUtils.getDefault().getEffectiveSubId(conversationSelf!!.getSubId())

        return if (conversationEffectiveSubId != messageSubId) {
            addConversationSelfIdToContentValues(dbWrapper, messageSelf.getId(), values)
        } else {
            false
        }
    }

    /**
     * Adds conversation self id updates to ContentValues given. This performs check on the selfId
     * to ensure it's valid and active.
     * @return true if self id will need to be changed, false otherwise.
     */
    internal fun addConversationSelfIdToContentValues(dbWrapper: DatabaseWrapper,
        selfId: String?, values: ContentValues): Boolean {
        // Make sure the selfId passed in is valid and active.
        val selection = ParticipantColumns._ID + "=? AND " +
            ParticipantColumns.SIM_SLOT_ID + "<>?"
        dbWrapper.query(DatabaseHelper.PARTICIPANTS_TABLE,
            arrayOf(ParticipantColumns._ID), selection,
            argsOf(selfId, java.lang.String.valueOf(ParticipantData.INVALID_SLOT_ID)),
            null, null, null).use { cursor ->
            if (cursor != null && cursor.count > 0) {
                values.put(ConversationColumns.CURRENT_SELF_ID, selfId)
                return true
            }
        }
        return false
    }

    private fun updateConversationDraftSnippetAndPreviewInTransaction(
        dbWrapper: DatabaseWrapper, conversationId: String?,
        draftMessage: MessageData?) {
        Assert.isTrue(dbWrapper.unwrap().inTransaction())

        var sortTimestamp = 0L
        @Suppress("UNCHECKED_CAST")
        val args0 = argsOf(conversationId) as Array<String>
        dbWrapper.query(DatabaseHelper.MESSAGES_TABLE,
            REFRESH_CONVERSATION_MESSAGE_PROJECTION,
            MessageColumns.CONVERSATION_ID + "=?",
            args0, null, null,
            MessageColumns.RECEIVED_TIMESTAMP + " DESC", "1" /* limit */).use { cursor ->
            // Check to find the latest message in the conversation
            /* limit */

            if (cursor.moveToFirst()) {
                sortTimestamp = cursor.getLong(1)
            }
        }

        val values = ContentValues()
        if (draftMessage == null || !draftMessage.hasContent()) {
            values.put(ConversationColumns.SHOW_DRAFT, 0)
            values.put(ConversationColumns.DRAFT_SNIPPET_TEXT, "")
            values.put(ConversationColumns.DRAFT_SUBJECT_TEXT, "")
            values.put(ConversationColumns.DRAFT_PREVIEW_CONTENT_TYPE, "")
            values.put(ConversationColumns.DRAFT_PREVIEW_URI, "")
        } else {
            sortTimestamp = Math.max(sortTimestamp, draftMessage.getReceivedTimeStamp())
            values.put(ConversationColumns.SHOW_DRAFT, 1)
            values.put(ConversationColumns.DRAFT_SNIPPET_TEXT, draftMessage.getMessageText())
            values.put(ConversationColumns.DRAFT_SUBJECT_TEXT, draftMessage.getMmsSubject())
            var type: String? = null
            var uriString: String? = null
            for (part in draftMessage.getParts()) {
                if (part.isAttachment() &&
                    ContentType.isConversationListPreviewableType(part.getContentType())
                ) {
                    uriString = part.getContentUri().toString()
                    type = part.getContentType()
                    break
                }
            }
            values.put(ConversationColumns.DRAFT_PREVIEW_CONTENT_TYPE, type)
            values.put(ConversationColumns.DRAFT_PREVIEW_URI, uriString)
        }
        values.put(ConversationColumns.SORT_TIMESTAMP, sortTimestamp)
        // Called in transaction after reading conversation row
        updateConversationRow(dbWrapper, conversationId, values)
    }

    @JvmStatic
    @DoesNotRunOnMainThread
    fun updateConversationRowIfExists(dbWrapper: DatabaseWrapper,
        conversationId: String?, values: ContentValues): Boolean {
        Assert.isNotMainThread()
        return updateRowIfExists(dbWrapper, DatabaseHelper.CONVERSATIONS_TABLE,
            ConversationColumns._ID, conversationId, values)
    }

    @JvmStatic
    @DoesNotRunOnMainThread
    fun updateConversationRow(dbWrapper: DatabaseWrapper,
        conversationId: String?, values: ContentValues) {
        Assert.isNotMainThread()
        val exists = updateConversationRowIfExists(dbWrapper, conversationId, values)
        Assert.isTrue(exists)
    }

    @JvmStatic
    @DoesNotRunOnMainThread
    fun updateMessageRowIfExists(dbWrapper: DatabaseWrapper,
        messageId: String?, values: ContentValues): Boolean {
        Assert.isNotMainThread()
        return updateRowIfExists(dbWrapper, DatabaseHelper.MESSAGES_TABLE, MessageColumns._ID,
            messageId, values)
    }

    @JvmStatic
    @DoesNotRunOnMainThread
    fun updateMessageRow(dbWrapper: DatabaseWrapper,
        messageId: String?, values: ContentValues) {
        Assert.isNotMainThread()
        val exists = updateMessageRowIfExists(dbWrapper, messageId, values)
        Assert.isTrue(exists)
    }

    @JvmStatic
    @DoesNotRunOnMainThread
    fun updatePartRowIfExists(dbWrapper: DatabaseWrapper,
        partId: String?, values: ContentValues): Boolean {
        Assert.isNotMainThread()
        return updateRowIfExists(dbWrapper, DatabaseHelper.PARTS_TABLE, PartColumns._ID,
            partId, values)
    }

    /**
     * Returns the default conversation name based on its participants.
     */
    private fun getDefaultConversationName(participants: List<ParticipantData>): String {
        return ConversationListItemData.generateConversationName(participants)
    }

    /**
     * Updates a given conversation's name based on its participants.
     */
    @JvmStatic
    @DoesNotRunOnMainThread
    fun updateConversationNameAndAvatarInTransaction(
        dbWrapper: DatabaseWrapper, conversationId: String?) {
        Assert.isNotMainThread()
        Assert.isTrue(dbWrapper.unwrap().inTransaction())

        val participants =
            getParticipantsForConversation(dbWrapper, conversationId)
        updateConversationNameAndAvatarInTransaction(dbWrapper, conversationId, participants)
    }

    /**
     * Updates a given conversation's name based on its participants.
     */
    private fun updateConversationNameAndAvatarInTransaction(
        dbWrapper: DatabaseWrapper, conversationId: String?,
        participants: List<ParticipantData>) {
        Assert.isTrue(dbWrapper.unwrap().inTransaction())

        val values = ContentValues()
        values.put(ConversationColumns.NAME,
            getDefaultConversationName(participants))

        // Fill in IS_ENTERPRISE.
        val hasAnyEnterpriseContact =
            ConversationListItemData.hasAnyEnterpriseContact(participants)
        values.put(ConversationColumns.IS_ENTERPRISE, hasAnyEnterpriseContact)

        fillParticipantData(values, participants)

        // Used by background thread when refreshing conversation so conversation could be deleted.
        updateConversationRowIfExists(dbWrapper, conversationId, values)
    }

    /**
     * Updates a given conversation's self id.
     */
    @JvmStatic
    @DoesNotRunOnMainThread
    fun updateConversationSelfIdInTransaction(
        dbWrapper: DatabaseWrapper, conversationId: String?, selfId: String?) {
        Assert.isNotMainThread()
        Assert.isTrue(dbWrapper.unwrap().inTransaction())
        val values = ContentValues()
        if (addConversationSelfIdToContentValues(dbWrapper, selfId, values)) {
            updateConversationRowIfExists(dbWrapper, conversationId, values)
        }
    }

    @JvmStatic
    @DoesNotRunOnMainThread
    fun getConversationSelfId(dbWrapper: DatabaseWrapper,
        conversationId: String?): String? {
        Assert.isNotMainThread()
        dbWrapper.query(DatabaseHelper.CONVERSATIONS_TABLE,
            arrayOf(ConversationColumns.CURRENT_SELF_ID),
            ConversationColumns._ID + "=?",
            argsOf(conversationId),
            null, null, null).use { cursor ->
            Assert.inRange(cursor.count, 0, 1)
            if (cursor.moveToFirst()) {
                return cursor.getString(0)
            }
        }
        return null
    }

    @JvmStatic
    @DoesNotRunOnMainThread
    fun getRecipientsForConversation(dbWrapper: DatabaseWrapper,
        conversationId: String?): ArrayList<String> {
        Assert.isNotMainThread()
        val participants =
            getParticipantsForConversation(dbWrapper, conversationId)

        val recipients = ArrayList<String>()
        for (participant in participants) {
            recipients.add(participant.getSendDestination()!!)
        }

        return recipients
    }

    @JvmStatic
    @DoesNotRunOnMainThread
    fun getSmsServiceCenterForConversation(dbWrapper: DatabaseWrapper,
        conversationId: String?): String? {
        Assert.isNotMainThread()
        dbWrapper.query(DatabaseHelper.CONVERSATIONS_TABLE,
            arrayOf(ConversationColumns.SMS_SERVICE_CENTER),
            ConversationColumns._ID + "=?",
            argsOf(conversationId),
            null, null, null).use { cursor ->
            Assert.inRange(cursor.count, 0, 1)
            if (cursor.moveToFirst()) {
                return cursor.getString(0)
            }
        }
        return null
    }

    @JvmStatic
    @DoesNotRunOnMainThread
    fun getExistingParticipant(dbWrapper: DatabaseWrapper,
        participantId: String?): ParticipantData? {
        Assert.isNotMainThread()
        var participant: ParticipantData? = null
        dbWrapper.query(DatabaseHelper.PARTICIPANTS_TABLE,
            ParticipantData.ParticipantsQuery.PROJECTION,
            ParticipantColumns._ID + " =?",
            argsOf(participantId), null, null, null).use { cursor ->
            Assert.inRange(cursor.count, 0, 1)
            if (cursor.moveToFirst()) {
                participant = ParticipantData.getFromCursor(cursor)
            }
        }

        return participant
    }

    @JvmStatic
    fun getSelfSubscriptionId(dbWrapper: DatabaseWrapper,
        selfParticipantId: String?): Int {
        val selfParticipant = getExistingParticipant(
            dbWrapper, selfParticipantId)
        if (selfParticipant != null) {
            Assert.isTrue(selfParticipant.isSelf())
            return selfParticipant.getSubId()
        }
        return ParticipantData.DEFAULT_SELF_SUB_ID
    }

    @JvmStatic
    @DoesNotRunOnMainThread
    fun getParticipantsForConversation(
        dbWrapper: DatabaseWrapper, conversationId: String?): ArrayList<ParticipantData> {
        Assert.isNotMainThread()
        val participants = ArrayList<ParticipantData>()
        dbWrapper.query(DatabaseHelper.PARTICIPANTS_TABLE,
            ParticipantData.ParticipantsQuery.PROJECTION,
            ParticipantColumns._ID + " IN ( " + "SELECT " +
                ConversationParticipantsColumns.PARTICIPANT_ID + " AS " +
                ParticipantColumns._ID +
                " FROM " + DatabaseHelper.CONVERSATION_PARTICIPANTS_TABLE +
                " WHERE " + ConversationParticipantsColumns.CONVERSATION_ID + " =? )",
            argsOf(conversationId), null, null, null).use { cursor ->
            while (cursor.moveToNext()) {
                participants.add(ParticipantData.getFromCursor(cursor))
            }
        }

        return participants
    }

    @JvmStatic
    @DoesNotRunOnMainThread
    fun readMessage(dbWrapper: DatabaseWrapper, messageId: String?): MessageData? {
        Assert.isNotMainThread()
        val message = readMessageData(dbWrapper, messageId)
        if (message != null) {
            readMessagePartsData(dbWrapper, message, false)
        }
        return message
    }

    @JvmStatic
    @DoesNotRunOnMainThread
    fun readMessageData(dbWrapper: DatabaseWrapper,
        smsMessageUri: Uri): MessageData? {
        Assert.isNotMainThread()
        var message: MessageData? = null
        dbWrapper.query(DatabaseHelper.MESSAGES_TABLE,
            MessageData.getProjection(), MessageColumns.SMS_MESSAGE_URI + "=?",
            arrayOf(smsMessageUri.toString()), null, null, null).use { cursor ->
            Assert.inRange(cursor.count, 0, 1)
            if (cursor.moveToFirst()) {
                message = MessageData()
                message!!.bind(cursor)
            }
        }
        return message
    }

    @JvmStatic
    @DoesNotRunOnMainThread
    fun readMessageData(dbWrapper: DatabaseWrapper,
        messageId: String?): MessageData? {
        Assert.isNotMainThread()
        var message: MessageData? = null
        dbWrapper.query(DatabaseHelper.MESSAGES_TABLE,
            MessageData.getProjection(), MessageColumns._ID + "=?",
            argsOf(messageId), null, null, null).use { cursor ->
            Assert.inRange(cursor.count, 0, 1)
            if (cursor.moveToFirst()) {
                message = MessageData()
                message!!.bind(cursor)
            }
        }
        return message
    }

    /**
     * Read all the parts for a message
     * @param dbWrapper database
     * @param message read parts for this message
     * @param checkAttachmentFilesExist check each attachment file and only include if file exists
     */
    private fun readMessagePartsData(dbWrapper: DatabaseWrapper,
        message: MessageData, checkAttachmentFilesExist: Boolean) {
        val contentResolver =
            Factory.get().applicationContext.contentResolver
        dbWrapper.query(DatabaseHelper.PARTS_TABLE,
            MessagePartData.getProjection(), PartColumns.MESSAGE_ID + "=?",
            argsOf(message.getMessageId()), null, null, null).use { cursor ->
            while (cursor.moveToNext()) {
                val messagePartData = MessagePartData.createFromCursor(cursor)
                if (checkAttachmentFilesExist && messagePartData.isAttachment() &&
                    !UriUtil.isBugleAppResource(messagePartData.getContentUri()!!)
                ) {
                    try {
                        // Test that the file exists before adding the attachment to the draft
                        val fileDescriptor =
                            contentResolver.openFileDescriptor(
                                messagePartData.getContentUri()!!, "r")
                        if (fileDescriptor != null) {
                            fileDescriptor.close()
                            message.addPart(messagePartData)
                        }
                    } catch (e: IOException) {
                        // The attachment's temp storage no longer exists, just ignore the file
                    } catch (e: SecurityException) {
                        // Likely thrown by openFileDescriptor due to an expired access grant.
                        if (LogUtil.isLoggable(LogUtil.BUGLE_TAG, LogUtil.DEBUG)) {
                            LogUtil.d(LogUtil.BUGLE_TAG, "uri: " + messagePartData.getContentUri())
                        }
                    }
                } else {
                    message.addPart(messagePartData)
                }
            }
        }
    }

    /**
     * Write a message part to our local database
     *
     * @param dbWrapper     The database
     * @param messagePart   The message part to insert
     * @return The row id of the newly inserted part
     */
    internal fun insertNewMessagePartInTransaction(dbWrapper: DatabaseWrapper,
        messagePart: MessagePartData, conversationId: String?): String {
        Assert.isTrue(dbWrapper.unwrap().inTransaction())
        Assert.isTrue(!TextUtils.isEmpty(messagePart.getMessageId()))

        // Insert a new part row
        val insert = messagePart.getInsertStatement(dbWrapper, conversationId)
        val rowNumber = insert.executeInsert()

        Assert.inRange(rowNumber, 0, java.lang.Long.MAX_VALUE)
        val partId = java.lang.String.valueOf(rowNumber)

        // Update the part id
        messagePart.updatePartId(partId)

        return partId
    }

    /**
     * Insert a message and its parts into the table
     */
    @JvmStatic
    @DoesNotRunOnMainThread
    fun insertNewMessageInTransaction(dbWrapper: DatabaseWrapper,
        message: MessageData) {
        Assert.isNotMainThread()
        Assert.isTrue(dbWrapper.unwrap().inTransaction())

        // Insert message row
        val insert = message.getInsertStatement(dbWrapper)
        val rowNumber = insert.executeInsert()

        Assert.inRange(rowNumber, 0, java.lang.Long.MAX_VALUE)
        val messageId = java.lang.String.valueOf(rowNumber)
        message.updateMessageId(messageId)
        //  Insert new parts
        for (messagePart in message.getParts()) {
            messagePart.updateMessageId(messageId)
            insertNewMessagePartInTransaction(dbWrapper, messagePart, message.getConversationId())
        }
    }

    /**
     * Update a message and add its parts into the table
     */
    @JvmStatic
    @DoesNotRunOnMainThread
    fun updateMessageInTransaction(dbWrapper: DatabaseWrapper,
        message: MessageData) {
        Assert.isNotMainThread()
        Assert.isTrue(dbWrapper.unwrap().inTransaction())
        val messageId = message.getMessageId()
        // Check message still exists (sms sync or delete might have purged it)
        val current = readMessage(dbWrapper, messageId)
        if (current != null) {
            // Delete existing message parts)
            deletePartsForMessage(dbWrapper, message.getMessageId())
            //  Insert new parts
            for (messagePart in message.getParts()) {
                messagePart.updatePartId(null)
                messagePart.updateMessageId(message.getMessageId())
                insertNewMessagePartInTransaction(dbWrapper, messagePart,
                    message.getConversationId())
            }
            //  Update message row
            val values = ContentValues()
            message.populate(values)
            updateMessageRowIfExists(dbWrapper, message.getMessageId(), values)
        }
    }

    @JvmStatic
    @DoesNotRunOnMainThread
    fun updateMessageAndPartsInTransaction(dbWrapper: DatabaseWrapper,
        message: MessageData, partsToUpdate: List<MessagePartData>) {
        Assert.isNotMainThread()
        Assert.isTrue(dbWrapper.unwrap().inTransaction())
        val values = ContentValues()
        for (messagePart in partsToUpdate) {
            values.clear()
            messagePart.populate(values)
            updatePartRowIfExists(dbWrapper, messagePart.getPartId(), values)
        }
        values.clear()
        message.populate(values)
        updateMessageRowIfExists(dbWrapper, message.getMessageId(), values)
    }

    /**
     * Delete all parts for a message
     */
    internal fun deletePartsForMessage(dbWrapper: DatabaseWrapper,
        messageId: String?) {
        val cnt = dbWrapper.delete(DatabaseHelper.PARTS_TABLE,
            PartColumns.MESSAGE_ID + " =?",
            argsOf(messageId))
        Assert.inRange(cnt, 0, Integer.MAX_VALUE)
    }

    /**
     * Delete one message and update the conversation (if necessary).
     *
     * @return number of rows deleted (should be 1 or 0).
     */
    @JvmStatic
    @DoesNotRunOnMainThread
    fun deleteMessage(dbWrapper: DatabaseWrapper, messageId: String?): Int {
        Assert.isNotMainThread()
        dbWrapper.beginTransaction()
        try {
            // Read message to find out which conversation it is in
            val message = readMessage(dbWrapper, messageId)

            var count = 0
            if (message != null) {
                val conversationId = message.getConversationId()
                // Delete message
                count = dbWrapper.delete(DatabaseHelper.MESSAGES_TABLE,
                    MessageColumns._ID + "=?", argsOf(messageId))

                if (!deleteConversationIfEmptyInTransaction(dbWrapper, conversationId)) {
                    // TODO: Should we leave the conversation sort timestamp alone?
                    refreshConversationMetadataInTransaction(dbWrapper, conversationId,
                        false /* shouldAutoSwitchSelfId */, false /*archived*/)
                }
            }
            dbWrapper.setTransactionSuccessful()
            return count
        } finally {
            dbWrapper.endTransaction()
        }
    }

    /**
     * Deletes the conversation if there are zero non-draft messages left.
     * <p>
     * This is necessary because the telephony database has a trigger that deletes threads after
     * their last message is deleted. We need to ensure that if a thread goes away, we also delete
     * the conversation in Bugle. We don't store draft messages in telephony, so we ignore those
     * when querying for the # of messages in the conversation.
     *
     * @return true if the conversation was deleted
     */
    @JvmStatic
    @DoesNotRunOnMainThread
    fun deleteConversationIfEmptyInTransaction(dbWrapper: DatabaseWrapper,
        conversationId: String?): Boolean {
        Assert.isNotMainThread()
        Assert.isTrue(dbWrapper.unwrap().inTransaction())
        @Suppress("UNCHECKED_CAST")
        val args1 = argsOf(conversationId) as Array<String>
        dbWrapper.query(DatabaseHelper.MESSAGES_TABLE,
            REFRESH_CONVERSATION_MESSAGE_PROJECTION,
            MessageColumns.CONVERSATION_ID + "=? AND " +
                MessageColumns.STATUS + "!=" + MessageData.BUGLE_STATUS_OUTGOING_DRAFT,
            args1, null, null,
            MessageColumns.RECEIVED_TIMESTAMP + " DESC", "1" /* limit */).use { cursor ->
            // TODO: The refreshConversationMetadataInTransaction method below uses this
            // same query; maybe they should share this logic?

            // Check to see if there are any (non-draft) messages in the conversation
            /* limit */
            return if (cursor.count == 0) {
                dbWrapper.delete(DatabaseHelper.CONVERSATIONS_TABLE,
                    ConversationColumns._ID + "=?", argsOf(conversationId))
                LogUtil.i(TAG,
                    "BugleDatabaseOperations: Deleted empty conversation " + conversationId)
                true
            } else {
                false
            }
        }
    }

    /**
     * Update conversation snippet, timestamp and optionally self id to match latest message in
     * conversation.
     */
    @JvmStatic
    @DoesNotRunOnMainThread
    fun refreshConversationMetadataInTransaction(dbWrapper: DatabaseWrapper,
        conversationId: String?, shouldAutoSwitchSelfId: Boolean,
        keepArchived: Boolean) {
        Assert.isNotMainThread()
        Assert.isTrue(dbWrapper.unwrap().inTransaction())
        @Suppress("UNCHECKED_CAST")
        val args1 = argsOf(conversationId) as Array<String>
        dbWrapper.query(DatabaseHelper.MESSAGES_TABLE,
            REFRESH_CONVERSATION_MESSAGE_PROJECTION,
            MessageColumns.CONVERSATION_ID + "=? AND " +
                MessageColumns.STATUS + "!=" + MessageData.BUGLE_STATUS_OUTGOING_DRAFT,
            args1, null, null,
            MessageColumns.RECEIVED_TIMESTAMP + " DESC", "1" /* limit */).use { cursor ->
            // Check to see if there are any (non-draft) messages in the conversation
            /* limit */

            if (cursor.moveToFirst()) {
                // Refresh latest message in conversation
                val latestMessageId = cursor.getString(0)
                val latestMessageTimestamp = cursor.getLong(1)
                val senderParticipantId = cursor.getString(2)
                val senderBlocked = isBlockedParticipant(dbWrapper, senderParticipantId)
                updateConversationMetadataInTransaction(dbWrapper, conversationId,
                    latestMessageId, latestMessageTimestamp, senderBlocked || keepArchived,
                    shouldAutoSwitchSelfId)
            }
        }
    }

    /**
     * When moving/removing an existing message update conversation metadata if necessary
     * @param dbWrapper      db wrapper
     * @param conversationId conversation to modify
     * @param messageId      message that is leaving the conversation
     * @param shouldAutoSwitchSelfId should we try to auto-switch the conversation's self-id as a
     *        result of this call when we see a new latest message?
     * @param keepArchived   should we keep the conversation archived despite refresh
     */
    @JvmStatic
    @DoesNotRunOnMainThread
    fun maybeRefreshConversationMetadataInTransaction(
        dbWrapper: DatabaseWrapper, conversationId: String?, messageId: String?,
        shouldAutoSwitchSelfId: Boolean, keepArchived: Boolean) {
        Assert.isNotMainThread()
        var refresh = true
        if (!TextUtils.isEmpty(messageId)) {
            refresh = false
            // Look for an existing conversation in the db with this conversation id
            dbWrapper.query(DatabaseHelper.CONVERSATIONS_TABLE,
                arrayOf(ConversationColumns.LATEST_MESSAGE_ID),
                ConversationColumns._ID + "=?",
                argsOf(conversationId),
                null, null, null).use { cursor ->
                Assert.inRange(cursor.count, 0, 1)
                if (cursor.moveToFirst()) {
                    refresh = TextUtils.equals(cursor.getString(0), messageId)
                }
            }
        }
        if (refresh) {
            // TODO: I think it is okay to delete the conversation if it is empty...
            refreshConversationMetadataInTransaction(dbWrapper, conversationId,
                shouldAutoSwitchSelfId, keepArchived)
        }
    }

    /**
     * Note this is not thread safe so callers need to make sure they own the wrapper + statements
     * while they call this and use the returned value.
     */
    @JvmStatic
    @DoesNotRunOnMainThread
    fun getQueryConversationsLatestMessageStatement(
        db: DatabaseWrapper, conversationId: String?): SQLiteStatement {
        Assert.isNotMainThread()
        val query = db.getStatementInTransaction(
            DatabaseWrapper.INDEX_QUERY_CONVERSATIONS_LATEST_MESSAGE,
            QUERY_CONVERSATIONS_LATEST_MESSAGE_SQL)
        query.clearBindings()
        query.bindString(1, conversationId)
        return query
    }

    /**
     * Note this is not thread safe so callers need to make sure they own the wrapper + statements
     * while they call this and use the returned value.
     */
    @JvmStatic
    @DoesNotRunOnMainThread
    fun getQueryMessagesLatestMessageStatement(
        db: DatabaseWrapper, conversationId: String?): SQLiteStatement {
        Assert.isNotMainThread()
        val query = db.getStatementInTransaction(
            DatabaseWrapper.INDEX_QUERY_MESSAGES_LATEST_MESSAGE,
            QUERY_MESSAGES_LATEST_MESSAGE_SQL)
        query.clearBindings()
        query.bindString(1, conversationId)
        return query
    }

    /**
     * Update conversation metadata if necessary
     * @param dbWrapper      db wrapper
     * @param conversationId conversation to modify
     * @param shouldAutoSwitchSelfId should we try to auto-switch the conversation's self-id as a
     *                               result of this call when we see a new latest message?
     * @param keepArchived if the conversation should be kept archived
     */
    @JvmStatic
    @DoesNotRunOnMainThread
    fun maybeRefreshConversationMetadataInTransaction(
        dbWrapper: DatabaseWrapper, conversationId: String?,
        shouldAutoSwitchSelfId: Boolean, keepArchived: Boolean) {
        Assert.isNotMainThread()
        var currentLatestMessageId: String? = null
        var latestMessageId: String? = null
        try {
            val currentLatestMessageIdSql =
                getQueryConversationsLatestMessageStatement(dbWrapper, conversationId)
            currentLatestMessageId = currentLatestMessageIdSql.simpleQueryForString()

            val latestMessageIdSql =
                getQueryMessagesLatestMessageStatement(dbWrapper, conversationId)
            latestMessageId = latestMessageIdSql.simpleQueryForString()
        } catch (e: SQLiteDoneException) {
            LogUtil.e(TAG, "BugleDatabaseOperations: Query for latest message failed", e)
        }

        if (TextUtils.isEmpty(currentLatestMessageId) ||
            !TextUtils.equals(currentLatestMessageId, latestMessageId)
        ) {
            refreshConversationMetadataInTransaction(dbWrapper, conversationId,
                shouldAutoSwitchSelfId, keepArchived)
        }
    }

    internal fun getConversationExists(dbWrapper: DatabaseWrapper,
        conversationId: String?): Boolean {
        // Look for an existing conversation in the db with this conversation id
        dbWrapper.query(DatabaseHelper.CONVERSATIONS_TABLE,
            arrayOf( /* No projection */),
            ConversationColumns._ID + "=?",
            argsOf(conversationId),
            null, null, null).use { cursor ->
            /* No projection */
            return cursor.count == 1
        }
    }

    /**
     * Update draft message for specified conversation
     * @param dbWrapper       local database (wrapped)
     * @param conversationId  conversation to update
     * @param message         Optional message to preserve attachments for (either as draft or for
     *                        sending)
     * @param updateMode      either [UPDATE_MODE_CLEAR_DRAFT] or
     *                        [UPDATE_MODE_ADD_DRAFT]
     * @return message id of newly written draft (else null)
     */
    @JvmStatic
    @DoesNotRunOnMainThread
    fun updateDraftMessageData(dbWrapper: DatabaseWrapper,
        conversationId: String?, message: MessageData?,
        updateMode: Int): String? {
        Assert.isNotMainThread()
        Assert.notNull(conversationId)
        Assert.inRange(updateMode, UPDATE_MODE_CLEAR_DRAFT, UPDATE_MODE_ADD_DRAFT)
        var messageId: String? = null
        var cursor: Cursor? = null
        dbWrapper.beginTransaction()
        try {
            // Find all draft parts for the current conversation
            val currentDraftParts = SimpleArrayMap<Uri, MessagePartData>()
            cursor = dbWrapper.query(DatabaseHelper.DRAFT_PARTS_VIEW,
                MessagePartData.getProjection(),
                MessageColumns.CONVERSATION_ID + " =?",
                argsOf(conversationId), null, null, null)
            while (cursor.moveToNext()) {
                val part = MessagePartData.createFromCursor(cursor)
                if (part.isAttachment()) {
                    // isAttachment() 已断言 uri 非空
                    currentDraftParts.put(part.getContentUri()!!, part)
                }
            }
            // Optionally, preserve attachments for "message"
            val conversationExists = getConversationExists(dbWrapper, conversationId)
            if (message != null && conversationExists) {
                for (part in message.getParts()) {
                    if (part.isAttachment()) {
                        currentDraftParts.remove(part.getContentUri()!!)
                    }
                }
            }

            // Delete orphan content
            for (index in 0 until currentDraftParts.size()) {
                val part = currentDraftParts.valueAt(index)
                part.destroySync()
            }

            // Delete existing draft (cascade deletes parts)
            dbWrapper.delete(DatabaseHelper.MESSAGES_TABLE,
                MessageColumns.STATUS + "=? AND " + MessageColumns.CONVERSATION_ID + "=?",
                argsOf(
                    java.lang.String.valueOf(MessageData.BUGLE_STATUS_OUTGOING_DRAFT),
                    conversationId))

            // Write new draft
            if (updateMode == UPDATE_MODE_ADD_DRAFT && message != null &&
                message.hasContent() && conversationExists
            ) {
                Assert.equals(MessageData.BUGLE_STATUS_OUTGOING_DRAFT,
                    message.getStatus())

                // Now add draft to message table
                insertNewMessageInTransaction(dbWrapper, message)
                messageId = message.getMessageId()
            }

            if (conversationExists) {
                updateConversationDraftSnippetAndPreviewInTransaction(
                    dbWrapper, conversationId, message)

                if (message != null && message.getSelfId() != null) {
                    updateConversationSelfIdInTransaction(dbWrapper, conversationId,
                        message.getSelfId())
                }
            }

            dbWrapper.setTransactionSuccessful()
        } finally {
            dbWrapper.endTransaction()
            cursor?.close()
        }
        LogUtil.v(TAG, "Updated draft message " + messageId + " for conversation " +
            conversationId)
        return messageId
    }

    /**
     * Read the first draft message associated with this conversation.
     * If none present create an empty (sms) draft message.
     */
    @JvmStatic
    @DoesNotRunOnMainThread
    fun readDraftMessageData(dbWrapper: DatabaseWrapper,
        conversationId: String?, conversationSelfId: String?): MessageData? {
        Assert.isNotMainThread()
        var message: MessageData? = null
        var cursor: Cursor? = null
        dbWrapper.beginTransaction()
        try {
            cursor = dbWrapper.query(DatabaseHelper.MESSAGES_TABLE,
                MessageData.getProjection(),
                MessageColumns.STATUS + "=? AND " + MessageColumns.CONVERSATION_ID + "=?",
                argsOf(
                    java.lang.String.valueOf(MessageData.BUGLE_STATUS_OUTGOING_DRAFT),
                    conversationId), null, null, null)
            Assert.inRange(cursor.count, 0, 1)
            if (cursor.moveToFirst()) {
                message = MessageData()
                message!!.bindDraft(cursor, conversationSelfId)
                readMessagePartsData(dbWrapper, message, true)
                // Disconnect draft parts from DB
                for (part in message.getParts()) {
                    part.updatePartId(null)
                    part.updateMessageId(null)
                }
                message.updateMessageId(null)
            }
            dbWrapper.setTransactionSuccessful()
        } finally {
            dbWrapper.endTransaction()
            cursor?.close()
        }
        return message
    }

    /**
     * Get string used as canonical recipient for participant cache for sub id
     */
    private fun getCanonicalRecipientFromSubId(subId: Int): String {
        return "SELF(" + subId + ")"
    }

    /**
     * Maps from a sub id or phone number to a participant id if there is one.
     *
     * @return If the participant is available in our cache, or the DB, this returns the
     * participant id for the given subid/phone number.  Otherwise it returns null.
     */
    private fun getParticipantId(dbWrapper: DatabaseWrapper,
        subId: Int, canonicalRecipient: String): String? {
        // First check our memory cache for the participant Id
        var participantId: String?
        synchronized(sNormalizedPhoneNumberToParticipantIdCache) {
            participantId = sNormalizedPhoneNumberToParticipantIdCache[canonicalRecipient]
        }

        if (participantId != null) {
            return participantId
        }

        // This code will only be executed for incremental additions.
        var cursor: Cursor? = null
        try {
            cursor = if (subId != ParticipantData.OTHER_THAN_SELF_SUB_ID) {
                // Now look for an existing participant in the db with this sub id.
                dbWrapper.query(DatabaseHelper.PARTICIPANTS_TABLE,
                    arrayOf(ParticipantColumns._ID),
                    ParticipantColumns.SUB_ID + "=?",
                    arrayOf(java.lang.String.valueOf(subId)), null, null, null)
            } else {
                // Look for existing participant with this normalized phone number and no subId.
                dbWrapper.query(DatabaseHelper.PARTICIPANTS_TABLE,
                    arrayOf(ParticipantColumns._ID),
                    ParticipantColumns.NORMALIZED_DESTINATION + "=? AND " +
                        ParticipantColumns.SUB_ID + "=?",
                    arrayOf(canonicalRecipient, java.lang.String.valueOf(subId)),
                    null, null, null)
            }

            if (cursor.moveToFirst()) {
                // TODO Is this assert correct for multi-sim where a new sim was put in?
                Assert.isTrue(cursor.count == 1)

                // We found an existing participant in the database
                participantId = cursor.getString(0)

                synchronized(sNormalizedPhoneNumberToParticipantIdCache) {
                    // Add it to the cache for next time
                    sNormalizedPhoneNumberToParticipantIdCache.put(canonicalRecipient,
                        participantId)
                }
            }
        } finally {
            cursor?.close()
        }
        return participantId
    }

    @JvmStatic
    @DoesNotRunOnMainThread
    fun getOrCreateSelf(dbWrapper: DatabaseWrapper,
        subId: Int): ParticipantData? {
        Assert.isNotMainThread()
        val participant: ParticipantData?
        dbWrapper.beginTransaction()
        try {
            val shell = ParticipantData.getSelfParticipant(subId)
            val participantId = getOrCreateParticipantInTransaction(dbWrapper, shell)
            participant = getExistingParticipant(dbWrapper, participantId)
            dbWrapper.setTransactionSuccessful()
        } finally {
            dbWrapper.endTransaction()
        }
        return participant
    }

    /**
     * Lookup and if necessary create a new participant
     * @param dbWrapper      Database wrapper
     * @param participant    Participant to find/create
     * @return participantId ParticipantId for existing or newly created participant
     */
    @JvmStatic
    @DoesNotRunOnMainThread
    fun getOrCreateParticipantInTransaction(dbWrapper: DatabaseWrapper,
        participant: ParticipantData): String {
        Assert.isNotMainThread()
        Assert.isTrue(dbWrapper.unwrap().inTransaction())
        var subId = ParticipantData.OTHER_THAN_SELF_SUB_ID
        var participantId: String?
        var canonicalRecipient: String?
        if (participant.isSelf()) {
            subId = participant.getSubId()
            canonicalRecipient = getCanonicalRecipientFromSubId(subId)
        } else {
            canonicalRecipient = participant.getNormalizedDestination()
        }
        Assert.notNull(canonicalRecipient)
        participantId = getParticipantId(dbWrapper, subId, canonicalRecipient!!)

        if (participantId != null) {
            return participantId
        }

        // S13 ①:未解析联系人的 CP2 刷新腿(ParticipantRefresh.refreshParticipant)随
        // ParticipantRefresh 一并拆除;现代链的等价面在 :core:data ParticipantRefresher
        // (接收链经 ReceiveSmsTestHarness participantInitializer 锁定)。遗留插入路径
        // 仅剩 src/ 内部互调,无生产调用方。

        // Insert the participant into the participants table
        val values = participant.toContentValues()
        val participantRow = dbWrapper.insert(DatabaseHelper.PARTICIPANTS_TABLE, null,
            values)
        participantId = java.lang.String.valueOf(participantRow)
        Assert.notNull(canonicalRecipient)

        synchronized(sNormalizedPhoneNumberToParticipantIdCache) {
            // Now that we've inserted it, add it to our cache
            sNormalizedPhoneNumberToParticipantIdCache.put(canonicalRecipient, participantId)
        }

        return participantId
    }

    @JvmStatic
    @DoesNotRunOnMainThread
    fun updateDestination(dbWrapper: DatabaseWrapper,
        destination: String?, blocked: Boolean) {
        Assert.isNotMainThread()
        val values = ContentValues()
        values.put(ParticipantColumns.BLOCKED, if (blocked) 1 else 0)
        dbWrapper.update(DatabaseHelper.PARTICIPANTS_TABLE, values,
            ParticipantColumns.NORMALIZED_DESTINATION + "=? AND " +
                ParticipantColumns.SUB_ID + "=?",
            argsOf(destination, java.lang.String.valueOf(
                ParticipantData.OTHER_THAN_SELF_SUB_ID)))
    }

    @JvmStatic
    @DoesNotRunOnMainThread
    fun getConversationFromOtherParticipantDestination(
        db: DatabaseWrapper, otherDestination: String?): String? {
        Assert.isNotMainThread()
        db.query(DatabaseHelper.CONVERSATIONS_TABLE,
            arrayOf(ConversationColumns._ID),
            ConversationColumns.OTHER_PARTICIPANT_NORMALIZED_DESTINATION + "=?",
            argsOf(otherDestination), null, null, null).use { cursor ->
            Assert.inRange(cursor.count, 0, 1)
            if (cursor.moveToFirst()) {
                return cursor.getString(0)
            }
        }
        return null
    }

    /** S13 ①:原 ParticipantRefresh.ConversationParticipantsQuery 内联(唯一消费方是
     *  本文件的 getConversationsForParticipants;ParticipantRefresh 本体已删除)。 */
    private class ConversationParticipantsQuery {
        companion object {
            @JvmField
            val PROJECTION = arrayOf(
                DatabaseHelper.ConversationParticipantsColumns._ID,
                DatabaseHelper.ConversationParticipantsColumns.CONVERSATION_ID,
                DatabaseHelper.ConversationParticipantsColumns.PARTICIPANT_ID
            )

            const val INDEX_ID = 0
            const val INDEX_CONVERSATION_ID = 1
            const val INDEX_PARTICIPANT_ID = 2
        }
    }

    /**
     * Get a list of conversations that contain any of participants specified.
     */
    private fun getConversationsForParticipants(
        participantIds: ArrayList<String>,
    ): HashSet<String> {
        val db = DatabaseHelper.getInstance(Factory.get().applicationContext).getDatabase()
        val conversationIds = HashSet<String>()

        val selection = ConversationParticipantsColumns.PARTICIPANT_ID + "=?"
        for (participantId in participantIds) {
            val selectionArgs = argsOf(participantId)
            val cursor = db.query(DatabaseHelper.CONVERSATION_PARTICIPANTS_TABLE,
                ConversationParticipantsQuery.PROJECTION,
                selection, selectionArgs, null, null, null)
            if (cursor != null) {
                try {
                    while (cursor.moveToNext()) {
                        val conversationId = cursor.getString(
                            ConversationParticipantsQuery.INDEX_CONVERSATION_ID)
                        conversationIds.add(conversationId)
                    }
                } finally {
                    cursor.close()
                }
            }
        }

        return conversationIds
    }

    /**
     * Refresh conversation names/avatars based on a list of participants that are changed.
     */
    @JvmStatic
    @DoesNotRunOnMainThread
    fun refreshConversationsForParticipants(participants: ArrayList<String>) {
        Assert.isNotMainThread()
        val conversationIds = getConversationsForParticipants(participants)
        if (conversationIds.size > 0) {
            for (conversationId in conversationIds) {
                refreshConversation(conversationId)
            }

            LogUtil.v(TAG, "Number of conversations refreshed:" + conversationIds.size)
        }
    }

    /**
     * Refresh one conversation.
     */
    private fun refreshConversation(conversationId: String) {
        val db = DatabaseHelper.getInstance(Factory.get().applicationContext).getDatabase()

        db.beginTransaction()
        try {
            updateConversationNameAndAvatarInTransaction(db,
                conversationId)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }

        // S7b L2.2: notifyParticipants/Messages/MetadataChanged 删除——ContentProvider 时代
        // 的广播,现代读者全走 Room 失效桥(QueueEngineAccess.refreshInvalidations)。
    }

    @JvmStatic
    @DoesNotRunOnMainThread
    fun updateRowIfExists(db: DatabaseWrapper, table: String,
        rowKey: String, rowId: String?, values: ContentValues): Boolean {
        Assert.isNotMainThread()
        val sb = StringBuilder()
        val whereValues = ArrayList<String?>(values.size() + 1)
        whereValues.add(rowId)

        for (key in values.keySet()) {
            if (sb.length > 0) {
                sb.append(" OR ")
            }
            val value = values.get(key)
            sb.append(key)
            if (value != null) {
                sb.append(" IS NOT ?")
                whereValues.add(value.toString())
            } else {
                sb.append(" IS NOT NULL")
            }
        }

        val whereClause = rowKey + "=?" + " AND (" + sb + ")"
        @Suppress("UNCHECKED_CAST")
        val whereValuesArray = whereValues.toTypedArray() as Array<String>
        val count = db.update(table, values, whereClause, whereValuesArray)
        if (count > 1) {
            LogUtil.w(LogUtil.BUGLE_TAG, "Updated more than 1 row " + count + "; " + table +
                " for " + rowKey + " = " + rowId + " (deleted?)")
        }
        Assert.inRange(count, 0, 1)
        return count >= 0
    }

    /** Preserve parts in message but clear the stored draft */
    const val UPDATE_MODE_CLEAR_DRAFT = 1

    /** Add the message as a draft */
    const val UPDATE_MODE_ADD_DRAFT = 2

    // Internal
    private val TAG = LogUtil.BUGLE_DATABASE_TAG

    // Global cache of phone numbers -> participant id mapping since this call is expensive.
    // 原为 private static;CharacterizationTestRule 经反射按名清空(@JvmField 同名落类)。
    @JvmField
    internal val sNormalizedPhoneNumberToParticipantIdCache =
        ArrayMap<String, String>()

    private val MAX_RECEIVED_TIMESTAMP =
        "MAX(" + MessageColumns.RECEIVED_TIMESTAMP + ")"

    private val REFRESH_CONVERSATION_MESSAGE_PROJECTION = arrayOf(
        MessageColumns._ID,
        MessageColumns.RECEIVED_TIMESTAMP,
        MessageColumns.SENDER_PARTICIPANT_ID
    )

    // SQL statement to query latest message if for particular conversation
    private val QUERY_CONVERSATIONS_LATEST_MESSAGE_SQL = "SELECT " +
        ConversationColumns.LATEST_MESSAGE_ID + " FROM " + DatabaseHelper.CONVERSATIONS_TABLE +
        " WHERE " + ConversationColumns._ID + "=? LIMIT 1"

    // SQL statement to query latest message if for particular conversation
    private val QUERY_MESSAGES_LATEST_MESSAGE_SQL = "SELECT " +
        MessageColumns._ID + " FROM " + DatabaseHelper.MESSAGES_TABLE +
        " WHERE " + MessageColumns.CONVERSATION_ID + "=? ORDER BY " +
        MessageColumns.RECEIVED_TIMESTAMP + " DESC LIMIT 1"
}
