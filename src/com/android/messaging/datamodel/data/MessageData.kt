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

package com.android.messaging.datamodel.data

import android.content.ContentValues
import android.database.Cursor
import android.database.sqlite.SQLiteStatement
import android.net.Uri
import android.os.Parcel
import android.os.Parcelable
import android.text.TextUtils
import androidx.core.content.IntentCompat
import androidx.core.os.ParcelCompat

import com.android.messaging.datamodel.DatabaseHelper
import com.android.messaging.datamodel.DatabaseHelper.MessageColumns
import com.android.messaging.datamodel.DatabaseWrapper
import com.android.messaging.sms.MmsUtils
import com.android.messaging.util.Assert
import com.android.messaging.util.BugleGservicesKeys
import com.android.messaging.util.Dates
import com.android.messaging.util.OsUtil

import java.util.ArrayList
import java.util.Arrays
import java.util.List

/**
 * S7b L3.3: Java -> Kotlin 忠实搬移。sProjection/INSERT_MESSAGE_SQL(18 绑定位)逐字节保留;
 * 状态机常量与 parcel 序列化顺序逐字节保留。
 */
class MessageData : Parcelable {
    private var mMessageId: String? = null
    private var mConversationId: String? = null
    private var mParticipantId: String? = null
    private var mSelfId: String? = null
    private var mSentTimestamp: Long = 0
    private var mReceivedTimestamp: Long = 0
    private var mSeen = false
    private var mRead = false
    private var mProtocol = 0
    private var mSmsMessageUri: Uri? = null
    private var mSmsPriority = 0
    private var mSmsMessageSize: Long = 0
    private var mMmsSubject: String? = null
    private var mMmsTransactionId: String? = null
    private var mMmsContentLocation: String? = null
    private var mMmsExpiry: Long = 0
    private var mRawStatus = 0
    private var mStatus = 0
    private val mParts: ArrayList<MessagePartData>
    private var mRetryStartTimestamp: Long = 0

    /**
     * Create an "empty" message
     */
    constructor() {
        mParts = ArrayList()
    }

    fun addPart(part: MessagePartData) {
        if (part is PendingAttachmentData) {
            // Pending attachments may only be added to shared message data that's not associated
            // with any particular conversation, in order to store shared images.
            Assert.isTrue(mConversationId == null)
        }
        mParts.add(part)
    }

    fun getParts(): Iterable<MessagePartData> {
        return mParts
    }

    fun bind(cursor: Cursor) {
        mMessageId = cursor.getString(INDEX_ID)
        mConversationId = cursor.getString(INDEX_CONVERSATION_ID)
        mParticipantId = cursor.getString(INDEX_PARTICIPANT_ID)
        mSelfId = cursor.getString(INDEX_SELF_ID)
        mSentTimestamp = cursor.getLong(INDEX_SENT_TIMESTAMP)
        mReceivedTimestamp = cursor.getLong(INDEX_RECEIVED_TIMESTAMP)
        mSeen = cursor.getInt(INDEX_SEEN) != 0
        mRead = cursor.getInt(INDEX_READ) != 0
        mProtocol = cursor.getInt(INDEX_PROTOCOL)
        mStatus = cursor.getInt(INDEX_BUGLE_STATUS)
        val smsMessageUri = cursor.getString(INDEX_SMS_MESSAGE_URI)
        mSmsMessageUri = if (smsMessageUri == null) null else Uri.parse(smsMessageUri)
        mSmsPriority = cursor.getInt(INDEX_SMS_PRIORITY)
        mSmsMessageSize = cursor.getLong(INDEX_SMS_MESSAGE_SIZE)
        mMmsExpiry = cursor.getLong(INDEX_MMS_EXPIRY)
        mRawStatus = cursor.getInt(INDEX_RAW_TELEPHONY_STATUS)
        mMmsSubject = cursor.getString(INDEX_MMS_SUBJECT)
        mMmsTransactionId = cursor.getString(INDEX_MMS_TRANSACTION_ID)
        mMmsContentLocation = cursor.getString(INDEX_MMS_CONTENT_LOCATION)
        mRetryStartTimestamp = cursor.getLong(INDEX_RETRY_START_TIMESTAMP)
    }

    /**
     * Bind to the draft message data for a conversation. The conversation's self id is used as
     * the draft's self id.
     */
    fun bindDraft(cursor: Cursor, conversationSelfId: String?) {
        bind(cursor)
        mSelfId = conversationSelfId
    }

    fun populate(values: ContentValues) {
        values.put(MessageColumns.CONVERSATION_ID, mConversationId)
        values.put(MessageColumns.SENDER_PARTICIPANT_ID, mParticipantId)
        values.put(MessageColumns.SELF_PARTICIPANT_ID, mSelfId)
        values.put(MessageColumns.SENT_TIMESTAMP, mSentTimestamp)
        values.put(MessageColumns.RECEIVED_TIMESTAMP, mReceivedTimestamp)
        values.put(MessageColumns.SEEN, if (mSeen) 1 else 0)
        values.put(MessageColumns.READ, if (mRead) 1 else 0)
        values.put(MessageColumns.PROTOCOL, mProtocol)
        values.put(MessageColumns.STATUS, mStatus)
        val smsMessageUri = mSmsMessageUri?.toString()
        values.put(MessageColumns.SMS_MESSAGE_URI, smsMessageUri)
        values.put(MessageColumns.SMS_PRIORITY, mSmsPriority)
        values.put(MessageColumns.SMS_MESSAGE_SIZE, mSmsMessageSize)
        values.put(MessageColumns.MMS_EXPIRY, mMmsExpiry)
        values.put(MessageColumns.MMS_SUBJECT, mMmsSubject)
        values.put(MessageColumns.MMS_TRANSACTION_ID, mMmsTransactionId)
        values.put(MessageColumns.MMS_CONTENT_LOCATION, mMmsContentLocation)
        values.put(MessageColumns.RAW_TELEPHONY_STATUS, mRawStatus)
        values.put(MessageColumns.RETRY_START_TIMESTAMP, mRetryStartTimestamp)
    }

    /**
     * Note this is not thread safe so callers need to make sure they own the wrapper + statements
     * while they call this and use the returned value.
     */
    fun getInsertStatement(db: DatabaseWrapper): SQLiteStatement {
        val insert = db.getStatementInTransaction(
            DatabaseWrapper.INDEX_INSERT_MESSAGE, INSERT_MESSAGE_SQL)
        insert.clearBindings()
        insert.bindString(INDEX_CONVERSATION_ID, mConversationId)
        insert.bindString(INDEX_PARTICIPANT_ID, mParticipantId)
        insert.bindString(INDEX_SELF_ID, mSelfId)
        insert.bindLong(INDEX_SENT_TIMESTAMP, mSentTimestamp)
        insert.bindLong(INDEX_RECEIVED_TIMESTAMP, mReceivedTimestamp)
        insert.bindLong(INDEX_SEEN, if (mSeen) 1 else 0)
        insert.bindLong(INDEX_READ, if (mRead) 1 else 0)
        insert.bindLong(INDEX_PROTOCOL, mProtocol.toLong())
        insert.bindLong(INDEX_BUGLE_STATUS, mStatus.toLong())
        if (mSmsMessageUri != null) {
            insert.bindString(INDEX_SMS_MESSAGE_URI, mSmsMessageUri.toString())
        }
        insert.bindLong(INDEX_SMS_PRIORITY, mSmsPriority.toLong())
        insert.bindLong(INDEX_SMS_MESSAGE_SIZE, mSmsMessageSize)
        insert.bindLong(INDEX_MMS_EXPIRY, mMmsExpiry)
        if (mMmsSubject != null) {
            insert.bindString(INDEX_MMS_SUBJECT, mMmsSubject)
        }
        if (mMmsTransactionId != null) {
            insert.bindString(INDEX_MMS_TRANSACTION_ID, mMmsTransactionId)
        }
        if (mMmsContentLocation != null) {
            insert.bindString(INDEX_MMS_CONTENT_LOCATION, mMmsContentLocation)
        }
        insert.bindLong(INDEX_RAW_TELEPHONY_STATUS, mRawStatus.toLong())
        insert.bindLong(INDEX_RETRY_START_TIMESTAMP, mRetryStartTimestamp)
        return insert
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

    fun getSelfId(): String? {
        return mSelfId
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

    fun getProtocol(): Int {
        return mProtocol
    }

    fun getStatus(): Int {
        return mStatus
    }

    fun getSmsMessageUri(): Uri? {
        return mSmsMessageUri
    }

    fun getSmsPriority(): Int {
        return mSmsPriority
    }

    fun getSmsMessageSize(): Long {
        return mSmsMessageSize
    }

    fun getMmsSubject(): String? {
        return mMmsSubject
    }

    fun setMmsSubject(subject: String?) {
        mMmsSubject = subject
    }

    fun getMmsContentLocation(): String? {
        return mMmsContentLocation
    }

    fun getMmsTransactionId(): String? {
        return mMmsTransactionId
    }

    fun getMessageSeen(): Boolean {
        return mSeen
    }

    fun getMmsExpiry(): Long {
        return mMmsExpiry
    }

    /**
     * For incoming MMS messages this returns the retrieve-status value
     * For sent MMS messages this returns the response-status value
     * See PduHeaders.java for possible values
     * Otherwise (SMS etc) this is RAW_TELEPHONY_STATUS_UNDEFINED
     */
    fun getRawTelephonyStatus(): Int {
        return mRawStatus
    }

    fun setMessageSeen(hasSeen: Boolean) {
        mSeen = hasSeen
    }

    fun getInResendWindow(now: Long): Boolean {
        val maxAgeToResend = BugleGservicesKeys.MESSAGE_RESEND_TIMEOUT_MS_DEFAULT
        val age = now - mRetryStartTimestamp
        return age < maxAgeToResend
    }

    fun getInDownloadWindow(now: Long): Boolean {
        val maxAgeToRedownload = BugleGservicesKeys.MESSAGE_DOWNLOAD_TIMEOUT_MS_DEFAULT
        val age = now - mRetryStartTimestamp
        return age < maxAgeToRedownload
    }

    fun canDownloadMessage(): Boolean {
        if (OsUtil.isSecondaryUser()) {
            // Secondary users can't download mms's. Mms's are downloaded by bugle running as the
            // primary user.
            return false
        }
        // Can download if status is retrying auto/manual downloading
        return (mStatus == BUGLE_STATUS_INCOMING_RETRYING_MANUAL_DOWNLOAD ||
                mStatus == BUGLE_STATUS_INCOMING_RETRYING_AUTO_DOWNLOAD)
    }

    fun canRedownloadMessage(): Boolean {
        if (OsUtil.isSecondaryUser()) {
            // Secondary users can't download mms's. Mms's are downloaded by bugle running as the
            // primary user.
            return false
        }
        // Can redownload if status is manual download not started or download failed
        // If debug is enabled, allow to download an expired or unavailable message.
        return (mStatus == BUGLE_STATUS_INCOMING_DOWNLOAD_FAILED ||
                mStatus == BUGLE_STATUS_INCOMING_YET_TO_MANUAL_DOWNLOAD)
    }

    fun canResendMessage(): Boolean {
        // Manual retry allowed only from failed
        return mStatus == BUGLE_STATUS_OUTGOING_FAILED
    }

    fun canSendMessage(): Boolean {
        // Sending messages must be in yet_to_send or awaiting_retry state
        return (mStatus == BUGLE_STATUS_OUTGOING_YET_TO_SEND ||
                mStatus == BUGLE_STATUS_OUTGOING_AWAITING_RETRY)
    }

    fun getYetToSend(): Boolean {
        return mStatus == BUGLE_STATUS_OUTGOING_YET_TO_SEND
    }

    fun getIsMms(): Boolean {
        return (mProtocol == PROTOCOL_MMS ||
                mProtocol == PROTOCOL_MMS_PUSH_NOTIFICATION)
    }

    fun getIsSms(): Boolean {
        return getIsSmsStatic(mProtocol)
    }

    fun getIsIncoming(): Boolean {
        return getIsIncomingStatic(mStatus)
    }

    fun getRetryStartTimestamp(): Long {
        return mRetryStartTimestamp
    }

    fun getMessageText(): String {
        val separator = System.lineSeparator()
        val text = StringBuilder()
        for (part in mParts) {
            if (!part.isAttachment() && !TextUtils.isEmpty(part.getText())) {
                if (text.length > 0) {
                    text.append(separator)
                }
                text.append(part.getText())
            }
        }
        return text.toString()
    }

    /**
     * Takes all captions from attachments and adds them as a prefix to the first text part or
     * appends a text part
     */
    fun consolidateText() {
        val separator = System.lineSeparator()
        val captionText = StringBuilder()
        var firstTextPart: MessagePartData? = null
        var firstTextPartIndex = -1
        for (i in mParts.indices) {
            val part = mParts[i]
            if (firstTextPart == null && !part.isAttachment()) {
                firstTextPart = part
                firstTextPartIndex = i
            }
            if (part.isAttachment() && !TextUtils.isEmpty(part.getText())) {
                if (captionText.length > 0) {
                    captionText.append(separator)
                }
                captionText.append(part.getText())
            }
        }

        if (captionText.length == 0) {
            // Nothing to consolidate
            return
        }

        if (firstTextPart == null) {
            addPart(MessagePartData.createTextMessagePart(captionText.toString()))
        } else {
            val partText = firstTextPart.getText()
            if (partText!!.length > 0) {
                captionText.append(separator)
                captionText.append(partText)
            }
            mParts[firstTextPartIndex] =
                MessagePartData.createTextMessagePart(captionText.toString())
        }
    }

    fun getFirstAttachment(): MessagePartData? {
        for (part in mParts) {
            if (part.isAttachment()) {
                return part
            }
        }
        return null
    }

    /**
     * Updates the messageId for this message.
     * Can be used to reset the messageId prior to persisting (which will assign a new messageId)
     *  or can be called on a message that does not yet have a valid messageId to set it.
     */
    fun updateMessageId(messageId: String?) {
        Assert.isTrue(TextUtils.isEmpty(messageId) || TextUtils.isEmpty(mMessageId))
        mMessageId = messageId

        // TODO : This should probably also call updateMessageId on the message parts. We
        // may also want to make messages effectively immutable once they have a valid message id.
    }

    fun updateSendingMessage(conversationId: String?, messageUri: Uri?, timestamp: Long) {
        mConversationId = conversationId
        mSmsMessageUri = messageUri
        mRead = true
        mSeen = true
        mReceivedTimestamp = timestamp
        mSentTimestamp = timestamp
        mStatus = BUGLE_STATUS_OUTGOING_YET_TO_SEND
        mRetryStartTimestamp = timestamp
    }

    fun markMessageManualResend(timestamp: Long) {
        // Manual send updates timestamp and transitions back to initial sending status.
        mReceivedTimestamp = timestamp
        mSentTimestamp = timestamp
        mStatus = BUGLE_STATUS_OUTGOING_SENDING
    }

    fun markMessageSending(timestamp: Long) {
        // Initial send
        mStatus = BUGLE_STATUS_OUTGOING_SENDING
        mSentTimestamp = timestamp
    }

    fun markMessageResending(timestamp: Long) {
        // Auto resend of message
        mStatus = BUGLE_STATUS_OUTGOING_RESENDING
        mSentTimestamp = timestamp
    }

    fun markMessageSent(timestamp: Long) {
        mSentTimestamp = timestamp
        mStatus = BUGLE_STATUS_OUTGOING_COMPLETE
    }

    fun markMessageFailed(timestamp: Long) {
        mSentTimestamp = timestamp
        mStatus = BUGLE_STATUS_OUTGOING_FAILED
    }

    fun markMessageFailedEmergencyNumber(timestamp: Long) {
        mSentTimestamp = timestamp
        mStatus = BUGLE_STATUS_OUTGOING_FAILED_EMERGENCY_NUMBER
    }

    fun markMessageNotSent(timestamp: Long) {
        mSentTimestamp = timestamp
        mStatus = BUGLE_STATUS_OUTGOING_AWAITING_RETRY
    }

    fun setRawTelephonyStatus(rawStatus: Int) {
        mRawStatus = rawStatus
    }

    fun hasContent(): Boolean {
        return !TextUtils.isEmpty(mMmsSubject) ||
                getFirstAttachment() != null ||
                !TextUtils.isEmpty(getMessageText())
    }

    fun bindSelfId(selfId: String?) {
        mSelfId = selfId
    }

    fun bindParticipantId(participantId: String?) {
        mParticipantId = participantId
    }

    constructor(`in`: Parcel) {
        mMessageId = `in`.readString()
        mConversationId = `in`.readString()
        mParticipantId = `in`.readString()
        mSelfId = `in`.readString()
        mSentTimestamp = `in`.readLong()
        mReceivedTimestamp = `in`.readLong()
        mSeen = `in`.readInt() != 0
        mRead = `in`.readInt() != 0
        mProtocol = `in`.readInt()
        mStatus = `in`.readInt()
        val smsMessageUri = `in`.readString()
        mSmsMessageUri = if (smsMessageUri == null) null else Uri.parse(smsMessageUri)
        mSmsPriority = `in`.readInt()
        mSmsMessageSize = `in`.readLong()
        mMmsExpiry = `in`.readLong()
        mMmsSubject = `in`.readString()
        mMmsTransactionId = `in`.readString()
        mMmsContentLocation = `in`.readString()
        mRawStatus = `in`.readInt()
        mRetryStartTimestamp = `in`.readLong()

        // Read parts
        mParts = ArrayList()
        val partCount = `in`.readInt()
        for (i in 0 until partCount) {
            val part = ParcelCompat.readParcelable(
                `in`,
                MessagePartData::class.java.classLoader,
                MessagePartData::class.java
            )
            mParts.add(part!!)
        }
    }

    override fun describeContents(): Int {
        return 0
    }

    override fun writeToParcel(dest: Parcel, flags: Int) {
        dest.writeString(mMessageId)
        dest.writeString(mConversationId)
        dest.writeString(mParticipantId)
        dest.writeString(mSelfId)
        dest.writeLong(mSentTimestamp)
        dest.writeLong(mReceivedTimestamp)
        dest.writeInt(if (mRead) 1 else 0)
        dest.writeInt(if (mSeen) 1 else 0)
        dest.writeInt(mProtocol)
        dest.writeInt(mStatus)
        val smsMessageUri = mSmsMessageUri?.toString()
        dest.writeString(smsMessageUri)
        dest.writeInt(mSmsPriority)
        dest.writeLong(mSmsMessageSize)
        dest.writeLong(mMmsExpiry)
        dest.writeString(mMmsSubject)
        dest.writeString(mMmsTransactionId)
        dest.writeString(mMmsContentLocation)
        dest.writeInt(mRawStatus)
        dest.writeLong(mRetryStartTimestamp)

        // Write parts
        dest.writeInt(mParts.size)
        for (messagePartData in mParts) {
            dest.writeParcelable(messagePartData, flags)
        }
    }

    override fun toString(): String {
        @Suppress("UNCHECKED_CAST")
        return Companion.toString(mMessageId, mParts as java.util.List<MessagePartData>)
    }

    companion object {
        private val sProjection = arrayOf(
            MessageColumns._ID,
            MessageColumns.CONVERSATION_ID,
            MessageColumns.SENDER_PARTICIPANT_ID,
            MessageColumns.SELF_PARTICIPANT_ID,
            MessageColumns.SENT_TIMESTAMP,
            MessageColumns.RECEIVED_TIMESTAMP,
            MessageColumns.SEEN,
            MessageColumns.READ,
            MessageColumns.PROTOCOL,
            MessageColumns.STATUS,
            MessageColumns.SMS_MESSAGE_URI,
            MessageColumns.SMS_PRIORITY,
            MessageColumns.SMS_MESSAGE_SIZE,
            MessageColumns.MMS_SUBJECT,
            MessageColumns.MMS_TRANSACTION_ID,
            MessageColumns.MMS_CONTENT_LOCATION,
            MessageColumns.MMS_EXPIRY,
            MessageColumns.RAW_TELEPHONY_STATUS,
            MessageColumns.RETRY_START_TIMESTAMP,
        )

        private const val INDEX_ID = 0
        private const val INDEX_CONVERSATION_ID = 1
        private const val INDEX_PARTICIPANT_ID = 2
        private const val INDEX_SELF_ID = 3
        private const val INDEX_SENT_TIMESTAMP = 4
        private const val INDEX_RECEIVED_TIMESTAMP = 5
        private const val INDEX_SEEN = 6
        private const val INDEX_READ = 7
        private const val INDEX_PROTOCOL = 8
        private const val INDEX_BUGLE_STATUS = 9
        private const val INDEX_SMS_MESSAGE_URI = 10
        private const val INDEX_SMS_PRIORITY = 11
        private const val INDEX_SMS_MESSAGE_SIZE = 12
        private const val INDEX_MMS_SUBJECT = 13
        private const val INDEX_MMS_TRANSACTION_ID = 14
        private const val INDEX_MMS_CONTENT_LOCATION = 15
        private const val INDEX_MMS_EXPIRY = 16
        private const val INDEX_RAW_TELEPHONY_STATUS = 17
        private const val INDEX_RETRY_START_TIMESTAMP = 18

        // SQL statement to insert a "complete" message row (columns based on the projection above).
        private val INSERT_MESSAGE_SQL =
            "INSERT INTO " + DatabaseHelper.MESSAGES_TABLE + " ( " +
                    TextUtils.join(", ", Arrays.copyOfRange(sProjection, 1,
                        INDEX_RETRY_START_TIMESTAMP + 1)) +
                    ") VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)"

        // PROTOCOL Values
        const val PROTOCOL_UNKNOWN = -1 // Unknown type
        const val PROTOCOL_SMS = 0 // SMS message
        const val PROTOCOL_MMS = 1 // MMS message
        const val PROTOCOL_MMS_PUSH_NOTIFICATION = 2 // MMS WAP push notification

        // Bugle STATUS Values
        const val BUGLE_STATUS_UNKNOWN = 0

        // Outgoing
        const val BUGLE_STATUS_OUTGOING_COMPLETE = 1
        const val BUGLE_STATUS_OUTGOING_DELIVERED = 2

        // Transitions to either YET_TO_SEND or SEND_AFTER_PROCESSING depending attachments.
        const val BUGLE_STATUS_OUTGOING_DRAFT = 3
        const val BUGLE_STATUS_OUTGOING_YET_TO_SEND = 4
        const val BUGLE_STATUS_OUTGOING_SENDING = 5
        const val BUGLE_STATUS_OUTGOING_RESENDING = 6
        const val BUGLE_STATUS_OUTGOING_AWAITING_RETRY = 7
        const val BUGLE_STATUS_OUTGOING_FAILED = 8
        const val BUGLE_STATUS_OUTGOING_FAILED_EMERGENCY_NUMBER = 9

        // Incoming
        const val BUGLE_STATUS_INCOMING_COMPLETE = 100
        const val BUGLE_STATUS_INCOMING_YET_TO_MANUAL_DOWNLOAD = 101
        const val BUGLE_STATUS_INCOMING_RETRYING_MANUAL_DOWNLOAD = 102
        const val BUGLE_STATUS_INCOMING_MANUAL_DOWNLOADING = 103
        const val BUGLE_STATUS_INCOMING_RETRYING_AUTO_DOWNLOAD = 104
        const val BUGLE_STATUS_INCOMING_AUTO_DOWNLOADING = 105
        const val BUGLE_STATUS_INCOMING_DOWNLOAD_FAILED = 106
        const val BUGLE_STATUS_INCOMING_EXPIRED_OR_NOT_AVAILABLE = 107

        // All incoming messages expect to have status >= BUGLE_STATUS_FIRST_INCOMING
        const val BUGLE_STATUS_FIRST_INCOMING = BUGLE_STATUS_INCOMING_COMPLETE

        // Detailed MMS failures. Most of the values are defined in PduHeaders. However, a few are
        // defined here instead. These are never returned in the MMS HTTP response, but are used
        // internally. The values here must not conflict with any of the existing PduHeader values.
        const val RAW_TELEPHONY_STATUS_UNDEFINED = MmsUtils.PDU_HEADER_VALUE_UNDEFINED
        const val RAW_TELEPHONY_STATUS_MESSAGE_TOO_BIG = 10000

        // Unknown result code for MMS sending/downloading. This is used as the default value
        // for result code returned from platform MMS API.
        const val UNKNOWN_RESULT_CODE = 0

        @JvmStatic
        fun getStatusDescription(status: Int): String {
            return when (status) {
                BUGLE_STATUS_UNKNOWN -> "UNKNOWN"
                BUGLE_STATUS_OUTGOING_COMPLETE -> "OUTGOING_COMPLETE"
                BUGLE_STATUS_OUTGOING_DELIVERED -> "OUTGOING_DELIVERED"
                BUGLE_STATUS_OUTGOING_DRAFT -> "OUTGOING_DRAFT"
                BUGLE_STATUS_OUTGOING_YET_TO_SEND -> "OUTGOING_YET_TO_SEND"
                BUGLE_STATUS_OUTGOING_SENDING -> "OUTGOING_SENDING"
                BUGLE_STATUS_OUTGOING_RESENDING -> "OUTGOING_RESENDING"
                BUGLE_STATUS_OUTGOING_AWAITING_RETRY -> "OUTGOING_AWAITING_RETRY"
                BUGLE_STATUS_OUTGOING_FAILED -> "OUTGOING_FAILED"
                BUGLE_STATUS_OUTGOING_FAILED_EMERGENCY_NUMBER -> "OUTGOING_FAILED_EMERGENCY_NUMBER"
                BUGLE_STATUS_INCOMING_COMPLETE -> "INCOMING_COMPLETE"
                BUGLE_STATUS_INCOMING_YET_TO_MANUAL_DOWNLOAD -> "INCOMING_YET_TO_MANUAL_DOWNLOAD"
                BUGLE_STATUS_INCOMING_RETRYING_MANUAL_DOWNLOAD -> "INCOMING_RETRYING_MANUAL_DOWNLOAD"
                BUGLE_STATUS_INCOMING_MANUAL_DOWNLOADING -> "INCOMING_MANUAL_DOWNLOADING"
                BUGLE_STATUS_INCOMING_RETRYING_AUTO_DOWNLOAD -> "INCOMING_RETRYING_AUTO_DOWNLOAD"
                BUGLE_STATUS_INCOMING_AUTO_DOWNLOADING -> "INCOMING_AUTO_DOWNLOADING"
                BUGLE_STATUS_INCOMING_DOWNLOAD_FAILED -> "INCOMING_DOWNLOAD_FAILED"
                BUGLE_STATUS_INCOMING_EXPIRED_OR_NOT_AVAILABLE ->
                    "INCOMING_EXPIRED_OR_NOT_AVAILABLE"
                else -> status.toString() + " (check MessageData)"
            }
        }

        @JvmStatic
        fun getProjection(): Array<String> {
            return sProjection
        }

        /**
         * Create a draft message for a particular conversation based on supplied content
         */
        @JvmStatic
        fun createDraftMessage(conversationId: String?, selfId: String?,
            content: MessageData?): MessageData {
            val message = MessageData()
            message.mStatus = BUGLE_STATUS_OUTGOING_DRAFT
            message.mProtocol = PROTOCOL_UNKNOWN
            message.mConversationId = conversationId
            message.mParticipantId = selfId
            message.mReceivedTimestamp = System.currentTimeMillis()
            if (content == null) {
                message.mParts.add(MessagePartData.createTextMessagePart(""))
            } else {
                if (!TextUtils.isEmpty(content.mParticipantId)) {
                    message.mParticipantId = content.mParticipantId
                }
                if (!TextUtils.isEmpty(content.mMmsSubject)) {
                    message.mMmsSubject = content.mMmsSubject
                }
                for (part in content.getParts()) {
                    message.mParts.add(part)
                }
            }
            message.mSelfId = selfId
            return message
        }

        /**
         * Create a draft sms message for a particular conversation
         */
        @JvmStatic
        fun createDraftSmsMessage(conversationId: String?, selfId: String?,
            messageText: String?): MessageData {
            val message = MessageData()
            message.mStatus = BUGLE_STATUS_OUTGOING_DRAFT
            message.mProtocol = PROTOCOL_SMS
            message.mConversationId = conversationId
            message.mParticipantId = selfId
            message.mSelfId = selfId
            message.mParts.add(MessagePartData.createTextMessagePart(messageText))
            message.mReceivedTimestamp = System.currentTimeMillis()
            return message
        }

        /**
         * Create a draft mms message for a particular conversation
         */
        @JvmStatic
        fun createDraftMmsMessage(conversationId: String?, selfId: String?,
            messageText: String?, subjectText: String?): MessageData {
            val message = MessageData()
            message.mStatus = BUGLE_STATUS_OUTGOING_DRAFT
            message.mProtocol = PROTOCOL_MMS
            message.mConversationId = conversationId
            message.mParticipantId = selfId
            message.mSelfId = selfId
            message.mMmsSubject = subjectText
            message.mReceivedTimestamp = System.currentTimeMillis()
            if (!TextUtils.isEmpty(messageText)) {
                message.mParts.add(MessagePartData.createTextMessagePart(messageText))
            }
            return message
        }

        /**
         * Create a message received from a particular number in a particular conversation
         */
        @JvmStatic
        fun createReceivedSmsMessage(uri: Uri, conversationId: String?,
            participantId: String?, selfId: String?, messageText: String?,
            subject: String?, sent: Long, recieved: Long,
            seen: Boolean, read: Boolean): MessageData {
            val message = MessageData()
            message.mSmsMessageUri = uri
            message.mConversationId = conversationId
            message.mParticipantId = participantId
            message.mSelfId = selfId
            message.mProtocol = PROTOCOL_SMS
            message.mStatus = BUGLE_STATUS_INCOMING_COMPLETE
            message.mMmsSubject = subject
            message.mReceivedTimestamp = recieved
            message.mSentTimestamp = sent
            message.mParts.add(MessagePartData.createTextMessagePart(messageText))
            message.mSeen = seen
            message.mRead = read
            return message
        }

        /**
         * Create a message not yet associated with a particular conversation
         */
        @JvmStatic
        fun createSharedMessage(messageText: String?, subjectText: String?): MessageData {
            val message = MessageData()
            message.mStatus = BUGLE_STATUS_OUTGOING_DRAFT
            message.mMmsSubject = subjectText
            if (!TextUtils.isEmpty(messageText)) {
                message.mParts.add(MessagePartData.createTextMessagePart(messageText))
            }
            return message
        }

        /**
         * Create a message from Sms table fields
         */
        @JvmStatic
        fun createSmsMessage(messageUri: String, participantId: String?,
            selfId: String?, conversationId: String?, bugleStatus: Int,
            seen: Boolean, read: Boolean, sent: Long,
            recieved: Long, messageText: String?): MessageData {
            val message = MessageData()
            message.mParticipantId = participantId
            message.mSelfId = selfId
            message.mConversationId = conversationId
            message.mSentTimestamp = sent
            message.mReceivedTimestamp = recieved
            message.mSeen = seen
            message.mRead = read
            message.mProtocol = PROTOCOL_SMS
            message.mStatus = bugleStatus
            message.mSmsMessageUri = Uri.parse(messageUri)
            message.mParts.add(MessagePartData.createTextMessagePart(messageText))
            return message
        }

        /**
         * Create a message from Mms table fields
         */
        @JvmStatic
        fun createMmsMessage(messageUri: String, participantId: String?,
            selfId: String?, conversationId: String?, isNotification: Boolean,
            bugleStatus: Int, contentLocation: String?, transactionId: String?,
            smsPriority: Int, subject: String?, seen: Boolean, read: Boolean,
            size: Long, rawStatus: Int, expiry: Long, sent: Long,
            received: Long): MessageData {
            val message = MessageData()
            message.mParticipantId = participantId
            message.mSelfId = selfId
            message.mConversationId = conversationId
            message.mSentTimestamp = sent
            message.mReceivedTimestamp = received
            message.mMmsContentLocation = contentLocation
            message.mMmsTransactionId = transactionId
            message.mSeen = seen
            message.mRead = read
            message.mStatus = bugleStatus
            message.mProtocol = if (isNotification) PROTOCOL_MMS_PUSH_NOTIFICATION else PROTOCOL_MMS
            message.mSmsMessageUri = Uri.parse(messageUri)
            message.mSmsPriority = smsPriority
            message.mSmsMessageSize = size
            message.mMmsSubject = subject
            message.mMmsExpiry = expiry
            message.mRawStatus = rawStatus
            if (bugleStatus == BUGLE_STATUS_INCOMING_RETRYING_AUTO_DOWNLOAD ||
                bugleStatus == BUGLE_STATUS_OUTGOING_RESENDING
            ) {
                // Set the retry start timestamp if this message is already in process of retrying
                // Either as autodownload is starting or sending already in progress (MMS update)
                message.mRetryStartTimestamp = received
            }
            return message
        }

        internal fun getShowDownloadMessage(status: Int): Boolean {
            if (OsUtil.isSecondaryUser()) {
                // Secondary users can't download mms's. Mms's are downloaded by bugle running as
                // the primary user.
                return false
            }
            // Should show option for manual download if status is manual download or failed
            // If debug is enabled, allow to download an expired or unavailable message.
            return (status == BUGLE_STATUS_INCOMING_DOWNLOAD_FAILED ||
                    status == BUGLE_STATUS_INCOMING_YET_TO_MANUAL_DOWNLOAD)
        }

        internal fun getShowResendMessage(status: Int): Boolean {
            // Should show option to resend if status is failed
            return status == BUGLE_STATUS_OUTGOING_FAILED
        }

        internal fun getOneClickResendMessage(status: Int, rawStatus: Int): Boolean {
            // Should show option to resend if status is failed
            return (status == BUGLE_STATUS_OUTGOING_FAILED &&
                    rawStatus == RAW_TELEPHONY_STATUS_UNDEFINED)
        }

        @JvmStatic
        fun getIsSms(protocol: Int): Boolean {
            return protocol == PROTOCOL_SMS
        }

        private fun getIsSmsStatic(protocol: Int): Boolean {
            return getIsSms(protocol)
        }

        @JvmStatic
        fun getIsIncoming(status: Int): Boolean {
            return status >= BUGLE_STATUS_FIRST_INCOMING
        }

        private fun getIsIncomingStatic(status: Int): Boolean {
            return getIsIncoming(status)
        }

        @JvmStatic
        fun toString(messageId: String?, parts: java.util.List<MessagePartData>): String {
            val sb = StringBuilder()
            if (messageId != null) {
                sb.append(messageId)
                sb.append(": ")
            }
            for (part in parts) {
                sb.append(part.toString())
                sb.append(" ")
            }
            return sb.toString()
        }

        @JvmField
        val CREATOR: Parcelable.Creator<MessageData> = object : Parcelable.Creator<MessageData> {
            override fun createFromParcel(`in`: Parcel): MessageData {
                return MessageData(`in`)
            }

            override fun newArray(size: Int): Array<MessageData?> {
                return arrayOfNulls(size)
            }
        }
    }
}
