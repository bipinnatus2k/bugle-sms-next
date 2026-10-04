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
package com.android.messaging.datamodel.data

import android.database.Cursor
import android.net.Uri
import android.provider.BaseColumns
import android.provider.ContactsContract
import android.support.v7.mms.pdu.ContentType
import android.text.TextUtils
import android.text.format.DateUtils

import com.android.messaging.datamodel.DatabaseHelper
import com.android.messaging.datamodel.DatabaseHelper.MessageColumns
import com.android.messaging.datamodel.DatabaseHelper.PartColumns
import com.android.messaging.datamodel.DatabaseHelper.ParticipantColumns
import com.android.messaging.util.Assert
import com.android.messaging.util.BugleGservicesKeys
import com.android.messaging.util.Dates
import com.android.messaging.util.LogUtil
import com.google.common.base.Predicate

import java.util.ArrayList
import java.util.Collections
import java.util.LinkedList
import java.util.List

/**
 * Class representing a message within a conversation sequence. The message parts
 * are available via the getParts() method.
 *
 * TODO: See if we can delegate to MessageData for the logic that this class duplicates
 * (e.g. getIsMms).
 *
 * S7b L3.3: Java -> Kotlin 忠实搬移。CONVERSATION_MESSAGES_QUERY_SQL 族(通知/可穿戴查询)
 * 与 group_concat 解包链(quoted/unquoted 分裂、sUnquoteStringBuilder 静态复用 + 锁)逐行保留,
 * SQL 产物逐字节不变。
 */
class ConversationMessageData {
    private var mMessageId: String? = null
    private var mConversationId: String? = null
    private var mParticipantId: String? = null
    private var mPartsCount = 0
    private var mParts: List<MessagePartData>? = null
    private var mSentTimestamp: Long = 0
    private var mReceivedTimestamp: Long = 0
    private var mSeen = false
    private var mRead = false
    private var mProtocol = 0
    private var mStatus = 0
    private var mSmsMessageUri: String? = null
    private var mSmsPriority = 0
    private var mSmsMessageSize = 0
    private var mMmsSubject: String? = null
    private var mMmsExpiry: Long = 0
    private var mRawTelephonyStatus = 0
    private var mSenderFullName: String? = null
    private var mSenderFirstName: String? = null
    private var mSenderDisplayDestination: String? = null
    private var mSenderNormalizedDestination: String? = null
    private var mSenderProfilePhotoUri: String? = null
    private var mSenderContactId: Long = 0
    private var mSenderContactLookupKey: String? = null
    private var mSelfParticipantId: String? = null

    /** Are we similar enough to the previous/next messages that we can cluster them? */
    private var mCanClusterWithPreviousMessage = false
    private var mCanClusterWithNextMessage = false

    fun bind(cursor: Cursor) {
        mMessageId = cursor.getString(INDEX_MESSAGE_ID)
        mConversationId = cursor.getString(INDEX_CONVERSATION_ID)
        mParticipantId = cursor.getString(INDEX_PARTICIPANT_ID)
        mPartsCount = cursor.getInt(INDEX_PARTS_COUNT)

        mParts = makeParts(
            cursor.getString(INDEX_PARTS_IDS),
            cursor.getString(INDEX_PARTS_CONTENT_TYPES),
            cursor.getString(INDEX_PARTS_CONTENT_URIS),
            cursor.getString(INDEX_PARTS_WIDTHS),
            cursor.getString(INDEX_PARTS_HEIGHTS),
            cursor.getString(INDEX_PARTS_TEXTS),
            mPartsCount,
            mMessageId)

        mSentTimestamp = cursor.getLong(INDEX_SENT_TIMESTAMP)
        mReceivedTimestamp = cursor.getLong(INDEX_RECEIVED_TIMESTAMP)
        mSeen = cursor.getInt(INDEX_SEEN) != 0
        mRead = cursor.getInt(INDEX_READ) != 0
        mProtocol = cursor.getInt(INDEX_PROTOCOL)
        mStatus = cursor.getInt(INDEX_STATUS)
        mSmsMessageUri = cursor.getString(INDEX_SMS_MESSAGE_URI)
        mSmsPriority = cursor.getInt(INDEX_SMS_PRIORITY)
        mSmsMessageSize = cursor.getInt(INDEX_SMS_MESSAGE_SIZE)
        mMmsSubject = cursor.getString(INDEX_MMS_SUBJECT)
        mMmsExpiry = cursor.getLong(INDEX_MMS_EXPIRY)
        mRawTelephonyStatus = cursor.getInt(INDEX_RAW_TELEPHONY_STATUS)
        mSenderFullName = cursor.getString(INDEX_SENDER_FULL_NAME)
        mSenderFirstName = cursor.getString(INDEX_SENDER_FIRST_NAME)
        mSenderDisplayDestination = cursor.getString(INDEX_SENDER_DISPLAY_DESTINATION)
        mSenderNormalizedDestination = cursor.getString(INDEX_SENDER_NORMALIZED_DESTINATION)
        mSenderProfilePhotoUri = cursor.getString(INDEX_SENDER_PROFILE_PHOTO_URI)
        mSenderContactId = cursor.getLong(INDEX_SENDER_CONTACT_ID)
        mSenderContactLookupKey = cursor.getString(INDEX_SENDER_CONTACT_LOOKUP_KEY)
        mSelfParticipantId = cursor.getString(INDEX_SELF_PARTICIPIANT_ID)

        if (!cursor.isFirst && cursor.moveToPrevious()) {
            mCanClusterWithPreviousMessage = canClusterWithMessage(cursor)
            cursor.moveToNext()
        } else {
            mCanClusterWithPreviousMessage = false
        }
        if (!cursor.isLast && cursor.moveToNext()) {
            mCanClusterWithNextMessage = canClusterWithMessage(cursor)
            cursor.moveToPrevious()
        } else {
            mCanClusterWithNextMessage = false
        }
    }

    private fun canClusterWithMessage(cursor: Cursor): Boolean {
        val otherParticipantId = cursor.getString(INDEX_PARTICIPANT_ID)
        if (!TextUtils.equals(getParticipantId(), otherParticipantId)) {
            return false
        }
        val otherStatus = cursor.getInt(INDEX_STATUS)
        val otherIsIncoming = otherStatus >= MessageData.BUGLE_STATUS_FIRST_INCOMING
        if (getIsIncoming() != otherIsIncoming) {
            return false
        }
        val otherReceivedTimestamp = cursor.getLong(INDEX_RECEIVED_TIMESTAMP)
        val timestampDeltaMillis = Math.abs(mReceivedTimestamp - otherReceivedTimestamp)
        if (timestampDeltaMillis > DateUtils.MINUTE_IN_MILLIS) {
            return false
        }
        val otherSelfId = cursor.getString(INDEX_SELF_PARTICIPIANT_ID)
        if (!TextUtils.equals(getSelfParticipantId(), otherSelfId)) {
            return false
        }
        return true
    }

    fun getMessageId(): String? {
        return mMessageId
    }

    fun getConversationId(): String? {
        return mConversationId
    }

    fun getParticipantId(): String? {
        return mParticipantId
    }

    fun getParts(): List<MessagePartData> {
        return mParts!!
    }

    fun hasText(): Boolean {
        for (part in getParts()) {
            if (part.isText()) {
                return true
            }
        }
        return false
    }

    /**
     * Get a concatenation of all text parts
     *
     * @return the text that is a concatenation of all text parts
     */
    fun getText(): String? {
        // This is optimized for single text part case, which is the majority

        // For single text part, we just return the part without creating the StringBuilder
        var firstTextPart: String? = null
        var foundText = false
        // For multiple text parts, we need the StringBuilder and the separator for concatenation
        var sb: StringBuilder? = null
        var separator: String? = null
        for (part in getParts()) {
            if (part.isText()) {
                if (!foundText) {
                    // First text part
                    firstTextPart = part.getText()
                    foundText = true
                } else {
                    // Second and beyond
                    if (sb == null) {
                        // Need the StringBuilder and the separator starting from 2nd text part
                        sb = StringBuilder()
                        if (!TextUtils.isEmpty(firstTextPart)) {
                            sb.append(firstTextPart)
                        }
                        separator = BugleGservicesKeys.MMS_TEXT_CONCAT_SEPARATOR_DEFAULT
                    }
                    val partText = part.getText()
                    if (!TextUtils.isEmpty(partText)) {
                        if (!TextUtils.isEmpty(separator) && sb.length > 0) {
                            sb.append(separator)
                        }
                        sb.append(partText)
                    }
                }
            }
        }
        return if (sb == null) {
            // Only one text part
            firstTextPart
        } else {
            // More than one
            sb.toString()
        }
    }

    fun hasAttachments(): Boolean {
        for (part in getParts()) {
            if (part.isAttachment()) {
                return true
            }
        }
        return false
    }

    fun getAttachments(): List<MessagePartData> {
        return getAttachments(null)
    }

    fun getAttachments(filter: Predicate<MessagePartData>?): List<MessagePartData> {
        if (getParts().isEmpty()) {
            // 原文 Collections.emptyList()(不可变);消费方只读,等价。K2 把 Kotlin 源中
            // 的 java.util.List 声明映射为 kotlin List,java/kotlin 集合表达式须显式 cast。
            @Suppress("UNCHECKED_CAST")
            return mutableListOf<MessagePartData>() as java.util.List<MessagePartData>
        }
        val attachmentParts = mutableListOf<MessagePartData>()
        for (part in getParts()) {
            if (part.isAttachment()) {
                if (filter == null || filter.apply(part)) {
                    attachmentParts.add(part)
                }
            }
        }
        @Suppress("UNCHECKED_CAST")
        return attachmentParts as java.util.List<MessagePartData>
    }

    fun getSentTimeStamp(): Long {
        return mSentTimestamp
    }

    fun getReceivedTimeStamp(): Long {
        return mReceivedTimestamp
    }

    fun getFormattedReceivedTimeStamp(): String {
        return Dates.getMessageTimeString(mReceivedTimestamp).toString()
    }

    fun getIsSeen(): Boolean {
        return mSeen
    }

    fun getIsRead(): Boolean {
        return mRead
    }

    fun getIsMms(): Boolean {
        return (mProtocol == MessageData.PROTOCOL_MMS ||
                mProtocol == MessageData.PROTOCOL_MMS_PUSH_NOTIFICATION)
    }

    fun getIsMmsNotification(): Boolean {
        return mProtocol == MessageData.PROTOCOL_MMS_PUSH_NOTIFICATION
    }

    fun getIsSms(): Boolean {
        return mProtocol == MessageData.PROTOCOL_SMS
    }

    fun getStatus(): Int {
        return mStatus
    }

    fun getSmsMessageUri(): String? {
        return mSmsMessageUri
    }

    fun getSmsPriority(): Int {
        return mSmsPriority
    }

    fun getSmsMessageSize(): Int {
        return mSmsMessageSize
    }

    fun getMmsSubject(): String? {
        return mMmsSubject
    }

    fun getMmsExpiry(): Long {
        return mMmsExpiry
    }

    fun getRawTelephonyStatus(): Int {
        return mRawTelephonyStatus
    }

    fun getSelfParticipantId(): String? {
        return mSelfParticipantId
    }

    fun getIsIncoming(): Boolean {
        return mStatus >= MessageData.BUGLE_STATUS_FIRST_INCOMING
    }

    fun hasIncomingErrorStatus(): Boolean {
        return (mStatus == MessageData.BUGLE_STATUS_INCOMING_EXPIRED_OR_NOT_AVAILABLE ||
                mStatus == MessageData.BUGLE_STATUS_INCOMING_DOWNLOAD_FAILED)
    }

    fun getIsSendComplete(): Boolean {
        return (mStatus == MessageData.BUGLE_STATUS_OUTGOING_COMPLETE ||
                mStatus == MessageData.BUGLE_STATUS_OUTGOING_DELIVERED)
    }

    fun getSenderFullName(): String? {
        return mSenderFullName
    }

    fun getSenderFirstName(): String? {
        return mSenderFirstName
    }

    fun getSenderDisplayDestination(): String? {
        return mSenderDisplayDestination
    }

    fun getSenderNormalizedDestination(): String? {
        return mSenderNormalizedDestination
    }

    fun getSenderProfilePhotoUri(): Uri? {
        return if (mSenderProfilePhotoUri == null) null else Uri.parse(mSenderProfilePhotoUri)
    }

    fun getSenderContactId(): Long {
        return mSenderContactId
    }

    fun getSenderDisplayName(): String? {
        if (!TextUtils.isEmpty(mSenderFullName)) {
            return mSenderFullName
        }
        if (!TextUtils.isEmpty(mSenderFirstName)) {
            return mSenderFirstName
        }
        return mSenderDisplayDestination
    }

    fun getSenderContactLookupKey(): String? {
        return mSenderContactLookupKey
    }

    fun getShowDownloadMessage(): Boolean {
        return MessageData.getShowDownloadMessage(mStatus)
    }

    fun getShowResendMessage(): Boolean {
        return MessageData.getShowResendMessage(mStatus)
    }

    fun getCanForwardMessage(): Boolean {
        // Even for outgoing messages, we only allow forwarding if the message has finished sending
        // as media often has issues when send isn't complete
        return (mStatus == MessageData.BUGLE_STATUS_OUTGOING_COMPLETE ||
                mStatus == MessageData.BUGLE_STATUS_OUTGOING_DELIVERED ||
                mStatus == MessageData.BUGLE_STATUS_INCOMING_COMPLETE)
    }

    fun getCanCopyMessageToClipboard(): Boolean {
        return (hasText() &&
                (!getIsIncoming() || mStatus == MessageData.BUGLE_STATUS_INCOMING_COMPLETE))
    }

    fun getOneClickResendMessage(): Boolean {
        return MessageData.getOneClickResendMessage(mStatus, mRawTelephonyStatus)
    }

    /**
     * Get sender's lookup uri.
     * This method doesn't support corp contacts.
     *
     * @return Lookup uri of sender's contact
     */
    fun getSenderContactLookupUri(): Uri? {
        return if (mSenderContactId > ParticipantData.PARTICIPANT_CONTACT_ID_NOT_RESOLVED &&
            !TextUtils.isEmpty(mSenderContactLookupKey)
        ) {
            ContactsContract.Contacts.getLookupUri(mSenderContactId,
                mSenderContactLookupKey)
        } else {
            null
        }
    }

    fun getCanClusterWithPreviousMessage(): Boolean {
        return mCanClusterWithPreviousMessage
    }

    fun getCanClusterWithNextMessage(): Boolean {
        return mCanClusterWithNextMessage
    }

    override fun toString(): String {
        return MessageData.toString(mMessageId, getParts())
    }

    /** Data definitions */
    private interface ConversationMessageViewColumns : BaseColumns {
        companion object {
            const val _ID = MessageColumns._ID
            const val CONVERSATION_ID = MessageColumns.CONVERSATION_ID
            const val PARTICIPANT_ID = MessageColumns.SENDER_PARTICIPANT_ID
            const val PARTS_COUNT = "parts_count"
            const val SENT_TIMESTAMP = MessageColumns.SENT_TIMESTAMP
            const val RECEIVED_TIMESTAMP = MessageColumns.RECEIVED_TIMESTAMP
            const val SEEN = MessageColumns.SEEN
            const val READ = MessageColumns.READ
            const val PROTOCOL = MessageColumns.PROTOCOL
            const val STATUS = MessageColumns.STATUS
            const val SMS_MESSAGE_URI = MessageColumns.SMS_MESSAGE_URI
            const val SMS_PRIORITY = MessageColumns.SMS_PRIORITY
            const val SMS_MESSAGE_SIZE = MessageColumns.SMS_MESSAGE_SIZE
            const val MMS_SUBJECT = MessageColumns.MMS_SUBJECT
            const val MMS_EXPIRY = MessageColumns.MMS_EXPIRY
            const val RAW_TELEPHONY_STATUS = MessageColumns.RAW_TELEPHONY_STATUS
            const val SELF_PARTICIPANT_ID = MessageColumns.SELF_PARTICIPANT_ID
            const val SENDER_FULL_NAME = ParticipantColumns.FULL_NAME
            const val SENDER_FIRST_NAME = ParticipantColumns.FIRST_NAME
            const val SENDER_DISPLAY_DESTINATION = ParticipantColumns.DISPLAY_DESTINATION
            const val SENDER_NORMALIZED_DESTINATION = ParticipantColumns.NORMALIZED_DESTINATION
            const val SENDER_PROFILE_PHOTO_URI = ParticipantColumns.PROFILE_PHOTO_URI
            const val SENDER_CONTACT_ID = ParticipantColumns.CONTACT_ID
            const val SENDER_CONTACT_LOOKUP_KEY = ParticipantColumns.LOOKUP_KEY
            const val PARTS_IDS = "parts_ids"
            const val PARTS_CONTENT_TYPES = "parts_content_types"
            const val PARTS_CONTENT_URIS = "parts_content_uris"
            const val PARTS_WIDTHS = "parts_widths"
            const val PARTS_HEIGHTS = "parts_heights"
            const val PARTS_TEXTS = "parts_texts"
        }
    }

    companion object {
        private val TAG = LogUtil.BUGLE_TAG

        private const val QUOTE_CHAR = '\''
        private const val DIVIDER = '|'

        // statics to avoid unnecessary object allocation
        private val sUnquoteStringBuilder = StringBuilder()
        private val sUnquoteResults = ArrayList<String>()

        // this lock is used to guard access to the above statics
        private val sUnquoteLock = Any()

        private fun addResult(results: ArrayList<String>, value: StringBuilder) {
            results.add(if (value.length > 0) value.toString() else EMPTY_STRING)
        }

        internal fun splitUnquotedString(inputString: String?): Array<String> {
            if (TextUtils.isEmpty(inputString)) {
                return arrayOf()
            }

            val input = inputString!!
            return input.split(Regex("\\" + DIVIDER)).dropLastWhile { it.isEmpty() }
                .toTypedArray()
        }

        /**
         * Takes a group-concated and quoted string and decomposes it into its constituent
         * parts.  A quoted string starts and ends with a single quote.  Actual single quotes
         * within the string are escaped using a second single quote.  So, for example, an
         * input string with 3 constituent parts might look like this:
         *
         * 'now is the time'|'I can''t do it'|'foo'
         *
         * This would be returned as an array of 3 strings as follows:
         * now is the time
         * I can't do it
         * foo
         *
         * This is achieved by walking through the inputString, character by character,
         * ignoring the outer quotes and the divider and replacing any pair of consecutive
         * single quotes with a single single quote.
         *
         * @return array of constituent strings
         */
        internal fun splitQuotedString(inputString: String?): Array<String> {
            if (TextUtils.isEmpty(inputString)) {
                return arrayOf()
            }

            // this method can be called from multiple threads but it uses a static
            // string builder
            synchronized(sUnquoteLock) {
                val length = inputString!!.length
                val results = sUnquoteResults
                results.clear()

                var characterPos = -1
                while (++characterPos < length) {
                    val mustBeQuote = inputString[characterPos]
                    Assert.isTrue(QUOTE_CHAR == mustBeQuote)
                    while (++characterPos < length) {
                        val currentChar = inputString[characterPos]
                        if (currentChar == QUOTE_CHAR) {
                            val peekAhead = if (characterPos < length - 1) {
                                inputString[characterPos + 1]
                            } else {
                                Character.MIN_VALUE
                            }

                            if (peekAhead == QUOTE_CHAR) {
                                characterPos += 1 // skip the second quote
                            } else {
                                addResult(results, sUnquoteStringBuilder)
                                sUnquoteStringBuilder.setLength(0)

                                Assert.isTrue((peekAhead == DIVIDER) || (peekAhead == Character.MIN_VALUE))
                                characterPos += 1 // skip the divider
                                break
                            }
                        }
                        sUnquoteStringBuilder.append(currentChar)
                    }
                }
                return results.toTypedArray()
            }
        }

        internal fun makePartData(
            partId: String?,
            contentType: String?,
            contentUriString: String?,
            contentWidth: String?,
            contentHeight: String?,
            text: String?,
            messageId: String?,
        ): MessagePartData {
            return if (ContentType.isTextType(contentType)) {
                val textPart = MessagePartData.createTextMessagePart(text)
                textPart.updatePartId(partId)
                textPart.updateMessageId(messageId)
                textPart
            } else {
                val contentUri = Uri.parse(contentUriString)
                val width = Integer.parseInt(contentWidth)
                val height = Integer.parseInt(contentHeight)
                val attachmentPart = MessagePartData.createMediaMessagePart(
                    contentType, contentUri, width, height)
                attachmentPart.updatePartId(partId)
                attachmentPart.updateMessageId(messageId)
                attachmentPart
            }
        }

        internal fun makeParts(
            rawIds: String?,
            rawContentTypes: String?,
            rawContentUris: String?,
            rawWidths: String?,
            rawHeights: String?,
            rawTexts: String?,
            partsCount: Int,
            messageId: String?,
        ): List<MessagePartData> {
            val parts = mutableListOf<MessagePartData>()
            if (partsCount == 1) {
                parts.add(makePartData(
                    rawIds,
                    rawContentTypes,
                    rawContentUris,
                    rawWidths,
                    rawHeights,
                    rawTexts,
                    messageId))
            } else {
                unpackMessageParts(
                    parts,
                    splitUnquotedString(rawIds),
                    splitQuotedString(rawContentTypes),
                    splitQuotedString(rawContentUris),
                    splitUnquotedString(rawWidths),
                    splitUnquotedString(rawHeights),
                    splitQuotedString(rawTexts),
                    partsCount,
                    messageId)
            }
            @Suppress("UNCHECKED_CAST")
            return parts as java.util.List<MessagePartData>
        }

        internal fun unpackMessageParts(
            parts: MutableList<MessagePartData>,
            ids: Array<String>,
            contentTypes: Array<String>,
            contentUris: Array<String>,
            contentWidths: Array<String>,
            contentHeights: Array<String>,
            texts: Array<String>,
            partsCount: Int,
            messageId: String?,
        ) {
            Assert.equals(partsCount, ids.size)
            Assert.equals(partsCount, contentTypes.size)
            Assert.equals(partsCount, contentUris.size)
            Assert.equals(partsCount, contentWidths.size)
            Assert.equals(partsCount, contentHeights.size)
            Assert.equals(partsCount, texts.size)

            for (i in 0 until partsCount) {
                parts.add(makePartData(
                    ids[i],
                    contentTypes[i],
                    contentUris[i],
                    contentWidths[i],
                    contentHeights[i],
                    texts[i],
                    messageId))
            }

            if (parts.size != partsCount) {
                LogUtil.wtf(TAG, "Only unpacked " + parts.size + " parts from message (id=" +
                        messageId + "), expected " + partsCount + " parts")
            }
        }

        @JvmStatic
        fun getConversationMessagesQuerySql(): String {
            return (CONVERSATION_MESSAGES_QUERY_SQL + " AND "
                    // Inject the conversation id
                    + DatabaseHelper.MESSAGES_TABLE + "." + MessageColumns.CONVERSATION_ID + "=?)"
                    + CONVERSATION_MESSAGES_QUERY_SQL_GROUP_BY)
        }

        internal fun getConversationMessageIdsQuerySql(): String {
            return (CONVERSATION_MESSAGES_IDS_QUERY_SQL + " AND "
                    // Inject the conversation id
                    + DatabaseHelper.MESSAGES_TABLE + "." + MessageColumns.CONVERSATION_ID + "=?)"
                    + CONVERSATION_MESSAGES_QUERY_SQL_GROUP_BY)
        }

        @JvmStatic
        fun getNotificationQuerySql(): String {
            return (CONVERSATION_MESSAGES_QUERY_SQL + " AND " +
                    "(" + DatabaseHelper.MessageColumns.STATUS + " in (" +
                    MessageData.BUGLE_STATUS_INCOMING_COMPLETE.toString() + ", " +
                    MessageData.BUGLE_STATUS_INCOMING_YET_TO_MANUAL_DOWNLOAD + ")" +
                    " AND " +
                    DatabaseHelper.MessageColumns.SEEN + " = 0)" +
                    ")" +
                    NOTIFICATION_QUERY_SQL_GROUP_BY)
        }

        @JvmStatic
        fun getWearableQuerySql(): String {
            return (CONVERSATION_MESSAGES_QUERY_SQL + " AND " +
                    DatabaseHelper.MESSAGES_TABLE + "." + MessageColumns.CONVERSATION_ID + "=?" +
                    " AND " +
                    DatabaseHelper.MessageColumns.STATUS + " IN (" +
                    MessageData.BUGLE_STATUS_OUTGOING_DELIVERED + ", " +
                    MessageData.BUGLE_STATUS_OUTGOING_COMPLETE + ", " +
                    MessageData.BUGLE_STATUS_OUTGOING_YET_TO_SEND + ", " +
                    MessageData.BUGLE_STATUS_OUTGOING_SENDING + ", " +
                    MessageData.BUGLE_STATUS_OUTGOING_RESENDING + ", " +
                    MessageData.BUGLE_STATUS_OUTGOING_AWAITING_RETRY + ", " +
                    MessageData.BUGLE_STATUS_INCOMING_COMPLETE + ", " +
                    MessageData.BUGLE_STATUS_INCOMING_YET_TO_MANUAL_DOWNLOAD + ")" +
                    ")" +
                    NOTIFICATION_QUERY_SQL_GROUP_BY)
        }

        /*
         * Generate a sqlite snippet to call the quote function on the columnName argument.
         * The columnName doesn't strictly have to be a column name (e.g. it could be an
         * expression).
         */
        private fun quote(columnName: String): String {
            return "quote(" + columnName + ")"
        }

        private fun makeGroupConcatString(column: String): String {
            return "group_concat(" + column + ", '" + DIVIDER + "')"
        }

        private fun makeIfNullString(column: String): String {
            return "ifnull(" + column + "," + "''" + ")"
        }

        private fun makePartsTableColumnString(column: String): String {
            return DatabaseHelper.PARTS_TABLE + '.' + column
        }

        private fun makeCaseWhenString(column: String, quote: Boolean,
            asColumn: String): String {
            val fullColumn = makeIfNullString(makePartsTableColumnString(column))
            val groupConcatTerm = if (quote) {
                makeGroupConcatString(quote(fullColumn))
            } else {
                makeGroupConcatString(fullColumn)
            }
            return ("CASE WHEN (" + CONVERSATION_MESSAGE_VIEW_PARTS_COUNT + ">1) THEN " +
                    groupConcatTerm +
                    " ELSE " + makePartsTableColumnString(column) + " END AS " + asColumn)
        }

        private val CONVERSATION_MESSAGE_VIEW_PARTS_COUNT =
            "count(" + DatabaseHelper.PARTS_TABLE + '.' + PartColumns._ID + ")"

        private const val EMPTY_STRING = ""

        private val CONVERSATION_MESSAGES_QUERY_PROJECTION_SQL =
            DatabaseHelper.MESSAGES_TABLE + '.' + MessageColumns._ID +
            " as " + ConversationMessageViewColumns._ID + ", " +
            DatabaseHelper.MESSAGES_TABLE + '.' + MessageColumns.CONVERSATION_ID +
            " as " + ConversationMessageViewColumns.CONVERSATION_ID + ", " +
            DatabaseHelper.MESSAGES_TABLE + '.' + MessageColumns.SENDER_PARTICIPANT_ID +
            " as " + ConversationMessageViewColumns.PARTICIPANT_ID + ", " +

            makeCaseWhenString(PartColumns._ID, false,
                ConversationMessageViewColumns.PARTS_IDS) + ", " +
            makeCaseWhenString(PartColumns.CONTENT_TYPE, true,
                ConversationMessageViewColumns.PARTS_CONTENT_TYPES) + ", " +
            makeCaseWhenString(PartColumns.CONTENT_URI, true,
                ConversationMessageViewColumns.PARTS_CONTENT_URIS) + ", " +
            makeCaseWhenString(PartColumns.WIDTH, false,
                ConversationMessageViewColumns.PARTS_WIDTHS) + ", " +
            makeCaseWhenString(PartColumns.HEIGHT, false,
                ConversationMessageViewColumns.PARTS_HEIGHTS) + ", " +
            makeCaseWhenString(PartColumns.TEXT, true,
                ConversationMessageViewColumns.PARTS_TEXTS) + ", " +

            CONVERSATION_MESSAGE_VIEW_PARTS_COUNT +
            " as " + ConversationMessageViewColumns.PARTS_COUNT + ", " +

            DatabaseHelper.MESSAGES_TABLE + '.' + MessageColumns.SENT_TIMESTAMP +
            " as " + ConversationMessageViewColumns.SENT_TIMESTAMP + ", " +
            DatabaseHelper.MESSAGES_TABLE + '.' + MessageColumns.RECEIVED_TIMESTAMP +
            " as " + ConversationMessageViewColumns.RECEIVED_TIMESTAMP + ", " +
            DatabaseHelper.MESSAGES_TABLE + '.' + MessageColumns.SEEN +
            " as " + ConversationMessageViewColumns.SEEN + ", " +
            DatabaseHelper.MESSAGES_TABLE + '.' + MessageColumns.READ +
            " as " + ConversationMessageViewColumns.READ + ", " +
            DatabaseHelper.MESSAGES_TABLE + '.' + MessageColumns.PROTOCOL +
            " as " + ConversationMessageViewColumns.PROTOCOL + ", " +
            DatabaseHelper.MESSAGES_TABLE + '.' + MessageColumns.STATUS +
            " as " + ConversationMessageViewColumns.STATUS + ", " +
            DatabaseHelper.MESSAGES_TABLE + '.' + MessageColumns.SMS_MESSAGE_URI +
            " as " + ConversationMessageViewColumns.SMS_MESSAGE_URI + ", " +
            DatabaseHelper.MESSAGES_TABLE + '.' + MessageColumns.SMS_PRIORITY +
            " as " + ConversationMessageViewColumns.SMS_PRIORITY + ", " +
            DatabaseHelper.MESSAGES_TABLE + '.' + MessageColumns.SMS_MESSAGE_SIZE +
            " as " + ConversationMessageViewColumns.SMS_MESSAGE_SIZE + ", " +
            DatabaseHelper.MESSAGES_TABLE + '.' + MessageColumns.MMS_SUBJECT +
            " as " + ConversationMessageViewColumns.MMS_SUBJECT + ", " +
            DatabaseHelper.MESSAGES_TABLE + '.' + MessageColumns.MMS_EXPIRY +
            " as " + ConversationMessageViewColumns.MMS_EXPIRY + ", " +
            DatabaseHelper.MESSAGES_TABLE + '.' + MessageColumns.RAW_TELEPHONY_STATUS +
            " as " + ConversationMessageViewColumns.RAW_TELEPHONY_STATUS + ", " +
            DatabaseHelper.MESSAGES_TABLE + '.' + MessageColumns.SELF_PARTICIPANT_ID +
            " as " + ConversationMessageViewColumns.SELF_PARTICIPANT_ID + ", " +
            DatabaseHelper.PARTICIPANTS_TABLE + '.' + ParticipantColumns.FULL_NAME +
            " as " + ConversationMessageViewColumns.SENDER_FULL_NAME + ", " +
            DatabaseHelper.PARTICIPANTS_TABLE + '.' + ParticipantColumns.FIRST_NAME +
            " as " + ConversationMessageViewColumns.SENDER_FIRST_NAME + ", " +
            DatabaseHelper.PARTICIPANTS_TABLE + '.' + ParticipantColumns.DISPLAY_DESTINATION +
            " as " + ConversationMessageViewColumns.SENDER_DISPLAY_DESTINATION + ", " +
            DatabaseHelper.PARTICIPANTS_TABLE + '.' + ParticipantColumns.NORMALIZED_DESTINATION +
            " as " + ConversationMessageViewColumns.SENDER_NORMALIZED_DESTINATION + ", " +
            DatabaseHelper.PARTICIPANTS_TABLE + '.' + ParticipantColumns.PROFILE_PHOTO_URI +
            " as " + ConversationMessageViewColumns.SENDER_PROFILE_PHOTO_URI + ", " +
            DatabaseHelper.PARTICIPANTS_TABLE + '.' + ParticipantColumns.CONTACT_ID +
            " as " + ConversationMessageViewColumns.SENDER_CONTACT_ID + ", " +
            DatabaseHelper.PARTICIPANTS_TABLE + '.' + ParticipantColumns.LOOKUP_KEY +
            " as " + ConversationMessageViewColumns.SENDER_CONTACT_LOOKUP_KEY + " "

        private val CONVERSATION_MESSAGES_QUERY_FROM_WHERE_SQL =
            " FROM " + DatabaseHelper.MESSAGES_TABLE +
            " LEFT JOIN " + DatabaseHelper.PARTS_TABLE +
            " ON (" + DatabaseHelper.MESSAGES_TABLE + "." + MessageColumns._ID +
            "=" + DatabaseHelper.PARTS_TABLE + "." + PartColumns.MESSAGE_ID + ") " +
            " LEFT JOIN " + DatabaseHelper.PARTICIPANTS_TABLE +
            " ON (" + DatabaseHelper.MESSAGES_TABLE + '.' + MessageColumns.SENDER_PARTICIPANT_ID +
            '=' + DatabaseHelper.PARTICIPANTS_TABLE + '.' + ParticipantColumns._ID + ")" +
            // Exclude draft messages from main view
            " WHERE (" + DatabaseHelper.MESSAGES_TABLE + "." + MessageColumns.STATUS +
            " <> " + MessageData.BUGLE_STATUS_OUTGOING_DRAFT

        // This query is mostly static, except for the injection of conversation id. This is for
        // performance reasons, to ensure that the query uses indices and does not trigger full scans
        // of the messages table. See b/17160946 for more details.
        private val CONVERSATION_MESSAGES_QUERY_SQL = "SELECT " +
            CONVERSATION_MESSAGES_QUERY_PROJECTION_SQL +
            CONVERSATION_MESSAGES_QUERY_FROM_WHERE_SQL

        private val CONVERSATION_MESSAGE_IDS_PROJECTION_SQL =
            DatabaseHelper.MESSAGES_TABLE + '.' + MessageColumns._ID +
                    " as " + ConversationMessageViewColumns._ID + " "

        private val CONVERSATION_MESSAGES_IDS_QUERY_SQL = "SELECT " +
            CONVERSATION_MESSAGE_IDS_PROJECTION_SQL +
            CONVERSATION_MESSAGES_QUERY_FROM_WHERE_SQL

        // Note that we sort DESC and ConversationData reverses the cursor.  This is a performance
        // issue (improvement) for large cursors.
        private val CONVERSATION_MESSAGES_QUERY_SQL_GROUP_BY =
            " GROUP BY " + DatabaseHelper.PARTS_TABLE + '.' + PartColumns.MESSAGE_ID +
            " ORDER BY " +
            DatabaseHelper.MESSAGES_TABLE + '.' + MessageColumns.RECEIVED_TIMESTAMP + " DESC"

        private val NOTIFICATION_QUERY_SQL_GROUP_BY =
            " GROUP BY " + DatabaseHelper.PARTS_TABLE + '.' + PartColumns.MESSAGE_ID +
            " ORDER BY " +
            DatabaseHelper.MESSAGES_TABLE + '.' + MessageColumns.RECEIVED_TIMESTAMP + " DESC"

        private var sIndexIncrementer = 0

        private val INDEX_MESSAGE_ID = sIndexIncrementer++
        private val INDEX_CONVERSATION_ID = sIndexIncrementer++
        private val INDEX_PARTICIPANT_ID = sIndexIncrementer++

        private val INDEX_PARTS_IDS = sIndexIncrementer++
        private val INDEX_PARTS_CONTENT_TYPES = sIndexIncrementer++
        private val INDEX_PARTS_CONTENT_URIS = sIndexIncrementer++
        private val INDEX_PARTS_WIDTHS = sIndexIncrementer++
        private val INDEX_PARTS_HEIGHTS = sIndexIncrementer++
        private val INDEX_PARTS_TEXTS = sIndexIncrementer++

        private val INDEX_PARTS_COUNT = sIndexIncrementer++

        private val INDEX_SENT_TIMESTAMP = sIndexIncrementer++
        private val INDEX_RECEIVED_TIMESTAMP = sIndexIncrementer++
        private val INDEX_SEEN = sIndexIncrementer++
        private val INDEX_READ = sIndexIncrementer++
        private val INDEX_PROTOCOL = sIndexIncrementer++
        private val INDEX_STATUS = sIndexIncrementer++
        private val INDEX_SMS_MESSAGE_URI = sIndexIncrementer++
        private val INDEX_SMS_PRIORITY = sIndexIncrementer++
        private val INDEX_SMS_MESSAGE_SIZE = sIndexIncrementer++
        private val INDEX_MMS_SUBJECT = sIndexIncrementer++
        private val INDEX_MMS_EXPIRY = sIndexIncrementer++
        private val INDEX_RAW_TELEPHONY_STATUS = sIndexIncrementer++
        private val INDEX_SELF_PARTICIPIANT_ID = sIndexIncrementer++
        private val INDEX_SENDER_FULL_NAME = sIndexIncrementer++
        private val INDEX_SENDER_FIRST_NAME = sIndexIncrementer++
        private val INDEX_SENDER_DISPLAY_DESTINATION = sIndexIncrementer++
        private val INDEX_SENDER_NORMALIZED_DESTINATION = sIndexIncrementer++
        private val INDEX_SENDER_PROFILE_PHOTO_URI = sIndexIncrementer++
        private val INDEX_SENDER_CONTACT_ID = sIndexIncrementer++
        private val INDEX_SENDER_CONTACT_LOOKUP_KEY = sIndexIncrementer++

        private val sProjection = arrayOf(
            ConversationMessageViewColumns._ID,
            ConversationMessageViewColumns.CONVERSATION_ID,
            ConversationMessageViewColumns.PARTICIPANT_ID,

            ConversationMessageViewColumns.PARTS_IDS,
            ConversationMessageViewColumns.PARTS_CONTENT_TYPES,
            ConversationMessageViewColumns.PARTS_CONTENT_URIS,
            ConversationMessageViewColumns.PARTS_WIDTHS,
            ConversationMessageViewColumns.PARTS_HEIGHTS,
            ConversationMessageViewColumns.PARTS_TEXTS,

            ConversationMessageViewColumns.PARTS_COUNT,
            ConversationMessageViewColumns.SENT_TIMESTAMP,
            ConversationMessageViewColumns.RECEIVED_TIMESTAMP,
            ConversationMessageViewColumns.SEEN,
            ConversationMessageViewColumns.READ,
            ConversationMessageViewColumns.PROTOCOL,
            ConversationMessageViewColumns.STATUS,
            ConversationMessageViewColumns.SMS_MESSAGE_URI,
            ConversationMessageViewColumns.SMS_PRIORITY,
            ConversationMessageViewColumns.SMS_MESSAGE_SIZE,
            ConversationMessageViewColumns.MMS_SUBJECT,
            ConversationMessageViewColumns.MMS_EXPIRY,
            ConversationMessageViewColumns.RAW_TELEPHONY_STATUS,
            ConversationMessageViewColumns.SELF_PARTICIPANT_ID,
            ConversationMessageViewColumns.SENDER_FULL_NAME,
            ConversationMessageViewColumns.SENDER_FIRST_NAME,
            ConversationMessageViewColumns.SENDER_DISPLAY_DESTINATION,
            ConversationMessageViewColumns.SENDER_NORMALIZED_DESTINATION,
            ConversationMessageViewColumns.SENDER_PROFILE_PHOTO_URI,
            ConversationMessageViewColumns.SENDER_CONTACT_ID,
            ConversationMessageViewColumns.SENDER_CONTACT_LOOKUP_KEY,
        )

        @JvmStatic
        fun getProjection(): Array<String> {
            return sProjection
        }
    }
}
