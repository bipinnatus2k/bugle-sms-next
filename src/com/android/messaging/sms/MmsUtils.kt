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

package com.android.messaging.sms

import android.content.ContentResolver
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.res.AssetFileDescriptor
import android.content.res.Resources
import android.database.Cursor
import android.database.sqlite.SQLiteException
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.Telephony
import android.provider.Telephony.Mms
import android.provider.Telephony.Sms
import android.provider.Telephony.Threads
import android.support.v7.mms.pdu.CharacterSets
import android.support.v7.mms.pdu.ContentType
import android.support.v7.mms.pdu.EncodedStringValue
import android.support.v7.mms.pdu.GenericPdu
import android.support.v7.mms.pdu.InvalidHeaderValueException
import android.support.v7.mms.pdu.MmsException
import android.support.v7.mms.pdu.NotificationInd
import android.support.v7.mms.pdu.PduBody
import android.support.v7.mms.pdu.PduHeaders
import android.support.v7.mms.pdu.PduParser
import android.support.v7.mms.pdu.PduPart
import android.support.v7.mms.pdu.RetrieveConf
import android.support.v7.mms.pdu.SendReq
import android.telephony.SmsMessage
import android.text.TextUtils

import com.android.messaging.Factory
import com.android.messaging.R
import com.android.messaging.datamodel.data.MessageData
import com.android.messaging.datamodel.data.MessagePartData
import com.android.messaging.mmslib.SqliteWrapper
import com.android.messaging.mmslib.pdu.PduPersister
import com.android.messaging.util.Assert
import com.android.messaging.util.BugleGservicesKeys
import com.android.messaging.util.BuglePrefs
import com.android.messaging.util.EmailAddress
import com.android.messaging.util.ImageUtils
import com.android.messaging.util.ImageUtils.ImageResizer
import com.android.messaging.util.LogUtil
import com.android.messaging.util.MediaMetadataRetrieverWrapper
import com.android.messaging.util.PhoneUtils
import com.google.common.base.Joiner

import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream
import java.io.UnsupportedEncodingException
import java.util.ArrayList
import java.util.Calendar
import java.util.GregorianCalendar
import java.util.HashSet
import java.util.Locale

/**
 * Utils for sending sms/mms messages.
 *
 * S7b L3.3: Java -> Kotlin 忠实搬移(PDU 组装/SMIL 模板/telephony 读写/去重查询逐行保留;
 * 特征测试在岗面 insertSmsMessage/insertSendingMmsMessage/parseReceivedSmsMessage/
 * getOrCreateSmsThreadId/updateSmsReadStatus/sendSmsMessage 契约零改)。
 */
object MmsUtils {
    private val TAG = LogUtil.BUGLE_TAG

    const val DEFAULT_DELIVERY_REPORT_MODE = false
    const val DEFAULT_READ_REPORT_MODE = false
    const val DEFAULT_EXPIRY_TIME_IN_SECONDS = (7 * 24 * 60 * 60).toLong()
    const val DEFAULT_PRIORITY = PduHeaders.PRIORITY_NORMAL

    /**
     * MMS request succeeded
     */
    const val MMS_REQUEST_SUCCEEDED = 0

    /**
     * MMS request failed with a transient error and can be retried automatically
     */
    const val MMS_REQUEST_AUTO_RETRY = 1

    /**
     * MMS request failed with an error and can be retried manually
     */
    const val MMS_REQUEST_MANUAL_RETRY = 2

    /**
     * MMS request failed with a specific error and should not be retried
     */
    const val MMS_REQUEST_NO_RETRY = 3

    const val PDU_HEADER_VALUE_UNDEFINED = 0

    // amount of space to leave in a MMS for text and overhead.
    private const val MMS_MAX_SIZE_SLOP = 1024
    const val INVALID_TIMESTAMP = 0L

    @JvmField
    val MMS_PART_CONTENT_URI = Uri.parse("content://mms/part")

    const val MIN_IMAGE_BYTE_SIZE = 16 * 1024
    const val MAX_VIDEO_ATTACHMENT_COUNT = 1

    /**
     * Add an SMS to the given URI with thread_id specified.
     *
     * @param resolver the content resolver to use
     * @param uri the URI to add the message to
     * @param subId subId for the receiving sim
     * @param address the address of the sender
     * @param body the body of the message
     * @param subject the psuedo-subject of the message
     * @param date the timestamp for the message
     * @param read true if the message has been read, false if not
     * @param threadId the thread_id of the message
     * @return the URI for the new message
     */
    private fun addMessageToUri(resolver: ContentResolver,
        uri: Uri?, subId: Int, address: String?, body: String?,
        subject: String?, date: Long?, read: Boolean, seen: Boolean,
        status: Int, type: Int, threadId: Long): Uri? {
        val values = ContentValues(7)

        values.put(Telephony.Sms.ADDRESS, address)
        if (date != null) {
            values.put(Telephony.Sms.DATE, date)
        }
        values.put(Telephony.Sms.READ, if (read) 1 else 0)
        values.put(Telephony.Sms.SEEN, if (seen) 1 else 0)
        values.put(Telephony.Sms.SUBJECT, subject)
        values.put(Telephony.Sms.BODY, body)
        values.put(Telephony.Sms.SUBSCRIPTION_ID, subId)
        if (status != Telephony.Sms.STATUS_NONE) {
            values.put(Telephony.Sms.STATUS, status)
        }
        if (type != Telephony.Sms.MESSAGE_TYPE_ALL) {
            values.put(Telephony.Sms.TYPE, type)
        }
        if (threadId != -1L) {
            values.put(Telephony.Sms.THREAD_ID, threadId)
        }
        return resolver.insert(uri!!, values)
    }

    /**
     * Parse values from a received sms message
     *
     * @param msgs The received sms message content
     * @param error The received sms error
     * @return Parsed values from the message
     */
    @JvmStatic
    fun parseReceivedSmsMessage(
        context: Context?, msgs: Array<SmsMessage?>, error: Int): ContentValues {
        val sms = msgs[0]!!
        val values = ContentValues()

        values.put(Sms.ADDRESS, sms.getDisplayOriginatingAddress())
        values.put(Sms.BODY, buildMessageBodyFromPdus(msgs))
        if (hasSmsDateSentColumn()) {
            // TODO:: The boxing here seems unnecessary.
            values.put(Sms.DATE_SENT, java.lang.Long.valueOf(sms.getTimestampMillis()))
        }
        values.put(Sms.PROTOCOL, sms.getProtocolIdentifier())
        if (sms.getPseudoSubject().length > 0) {
            values.put(Sms.SUBJECT, sms.getPseudoSubject())
        }
        values.put(Sms.REPLY_PATH_PRESENT, if (sms.isReplyPathPresent) 1 else 0)
        values.put(Sms.SERVICE_CENTER, sms.getServiceCenterAddress())
        // Error code
        values.put(Sms.ERROR_CODE, error)

        return values
    }

    /**
     * Update the status and date_sent column of sms message in telephony provider
     */
    @JvmStatic
    fun updateSmsStatusAndDateSent(smsMessageUri: Uri?, status: Int,
        timeSentInMillis: Long) {
        if (smsMessageUri == null) {
            return
        }
        val values = ContentValues()
        values.put(Sms.STATUS, status)
        if (hasSmsDateSentColumn()) {
            values.put(Sms.DATE_SENT, timeSentInMillis)
        }
        val resolver = Factory.get().applicationContext.contentResolver
        resolver.update(smsMessageUri, values, null /*where*/, null /*selectionArgs*/)
    }

    /**
     * Get the SQL selection statement for matching messages with media.
     *
     * Example for MMS part table:
     * "((ct LIKE 'image/%')
     *   OR (ct LIKE 'video/%')
     *   OR (ct LIKE 'audio/%')
     *   OR (ct='application/ogg'))
     *
     * @param contentTypeColumn The content-type column name
     * @return The SQL selection statement for matching media types: image, video, audio
     */
    @JvmStatic
    fun getMediaTypeSelectionSql(contentTypeColumn: String): String {
        return String.format(
            Locale.US,
            "((%s LIKE '%s') OR (%s LIKE '%s') OR (%s LIKE '%s') OR (%s='%s'))",
            contentTypeColumn,
            "image/%",
            contentTypeColumn,
            "video/%",
            contentTypeColumn,
            "audio/%",
            contentTypeColumn,
            ContentType.AUDIO_OGG)
    }

    /**
     * Delete MMS messages with media parts.
     *
     * Because the telephony provider constraints, we can't use JOIN and delete messages in one
     * shot. We have to do a query first and then batch delete the messages based on IDs.
     *
     * @return The count of messages deleted.
     */
    @JvmStatic
    fun deleteMediaMessages(): Int {
        // Do a query first
        //
        // The WHERE clause has two parts:
        // The first part is to select the exact same types of MMS messages as when we import them
        // (so that we don't delete messages that are not in local database)
        // The second part is to select MMS with media parts, including image, video and audio
        val selection = String.format(
            Locale.US,
            "%s AND (%s IN (SELECT %s FROM part WHERE %s))",
            getMmsTypeSelectionSql(),
            Mms._ID,
            Mms.Part.MSG_ID,
            getMediaTypeSelectionSql(Mms.Part.CONTENT_TYPE))
        val resolver = Factory.get().applicationContext.contentResolver
        val cursor = resolver.query(Mms.CONTENT_URI,
            arrayOf(Mms._ID),
            selection,
            null /*selectionArgs*/,
            null /*sortOrder*/)
        var deleted = 0
        if (cursor != null) {
            val messageIds = LongArray(cursor.getCount())
            try {
                var i = 0
                while (cursor.moveToNext()) {
                    messageIds[i++] = cursor.getLong(0)
                }
            } finally {
                cursor.close()
            }
            val totalIds = messageIds.size
            if (totalIds > 0) {
                // Batch delete the messages using IDs
                // We don't want to send all IDs at once since there is a limit on SQL statement
                var start = 0
                while (start < totalIds) {
                    val end = Math.min(start + MAX_IDS_PER_QUERY, totalIds) // excluding
                    val count = end - start
                    val batchSelection = String.format(
                        Locale.US,
                        "%s IN %s",
                        Mms._ID,
                        getSqlInOperand(count))
                    val batchSelectionArgs =
                        getSqlInOperandArgs(messageIds, start, count)
                    val deletedForBatch = resolver.delete(
                        Mms.CONTENT_URI,
                        batchSelection,
                        batchSelectionArgs)
                    if (LogUtil.isLoggable(TAG, LogUtil.DEBUG)) {
                        LogUtil.d(TAG, "deleteMediaMessages: deleting IDs = " +
                            Joiner.on(',').skipNulls().join(java.util.Arrays.asList(*batchSelectionArgs!!)) +
                            ", deleted = " + deletedForBatch)
                    }
                    deleted += deletedForBatch
                    start += MAX_IDS_PER_QUERY
                }
            }
        }
        return deleted
    }

    /**
     * Delete SMS and MMS messages that are earlier than a specific timestamp
     *
     * @param cutOffTimestampInMillis The cut-off timestamp
     * @return Total number of messages deleted.
     */
    @JvmStatic
    fun deleteMessagesOlderThan(cutOffTimestampInMillis: Long): Int {
        var deleted = 0
        val resolver = Factory.get().applicationContext.contentResolver
        // Delete old SMS
        val smsSelection = String.format(
            Locale.US,
            "%s AND (%s<=%d)",
            getSmsTypeSelectionSql(),
            Sms.DATE,
            cutOffTimestampInMillis)
        deleted += resolver.delete(Sms.CONTENT_URI, smsSelection, null /*selectionArgs*/)
        // Delete old MMS
        val mmsSelection = String.format(
            Locale.US,
            "%s AND (%s<=%d)",
            getMmsTypeSelectionSql(),
            Mms.DATE,
            cutOffTimestampInMillis / 1000L)
        deleted += resolver.delete(Mms.CONTENT_URI, mmsSelection, null /*selectionArgs*/)
        return deleted
    }

    /**
     * Update the read status of SMS/MMS messages by thread and timestamp
     *
     * @param threadId The thread of sms/mms to change
     * @param timestampInMillis Change the status before this timestamp
     */
    @JvmStatic
    fun updateSmsReadStatus(threadId: Long, timestampInMillis: Long) {
        val resolver = Factory.get().applicationContext.contentResolver
        val values = ContentValues()
        values.put("read", 1)
        values.put("seen", 1) /* If you read it you saw it */
        val smsSelection = String.format(
            Locale.US,
            "%s=%d AND %s<=%d AND %s=0",
            Sms.THREAD_ID,
            threadId,
            Sms.DATE,
            timestampInMillis,
            Sms.READ)
        resolver.update(
            Sms.CONTENT_URI,
            values,
            smsSelection,
            null /*selectionArgs*/)
        val mmsSelection = String.format(
            Locale.US,
            "%s=%d AND %s<=%d AND %s=0",
            Mms.THREAD_ID,
            threadId,
            Mms.DATE,
            timestampInMillis / 1000L,
            Mms.READ)
        resolver.update(
            Mms.CONTENT_URI,
            values,
            mmsSelection,
            null /*selectionArgs*/)
    }

    /**
     * Convert a Java String to byte array using a charset name
     */
    @JvmStatic
    fun stringToBytes(string: String?, charsetName: String?): ByteArray? {
        if (string == null) {
            return null
        }
        return try {
            // 原 String.getBytes(String) 抛 UnsupportedEncodingException;等价改写
            string.toByteArray(charset = java.nio.charset.Charset.forName(charsetName))
        } catch (e: Exception) {
            // 含 UnsupportedEncodingException / IllegalCharsetNameException(原码路径只可能前者)
            LogUtil.e(TAG, "MmsUtils.stringToBytes: " + e, e)
            string.toByteArray()
        }
    }

    /**
     * Check if date_sent column exists on ICS and above devices. We need to do a test
     * query to figure that out since on some ICS+ devices, somehow the date_sent column does
     * not exist. http://b/17629135 tracks the associated compliance test.
     *
     * @return Whether "date_sent" column exists in sms table
     */
    @JvmStatic
    fun hasSmsDateSentColumn(): Boolean {
        if (sHasSmsDateSentColumn == null) {
            var cursor: Cursor? = null
            try {
                val context: Context = Factory.get().applicationContext
                val resolver = context.contentResolver
                cursor = SqliteWrapper.query(
                    context,
                    resolver,
                    Sms.CONTENT_URI,
                    TEST_DATE_SENT_PROJECTION,
                    null /*selection*/,
                    null /*selectionArgs*/,
                    Sms.DATE_SENT + " ASC LIMIT 1")
                sHasSmsDateSentColumn = java.lang.Boolean.TRUE
            } catch (e: SQLiteException) {
                LogUtil.w(TAG, "date_sent in sms table does not exist", e)
                sHasSmsDateSentColumn = java.lang.Boolean.FALSE
            } finally {
                cursor?.close()
            }
        }
        return sHasSmsDateSentColumn!!
    }

    /**
     * Load MMS from telephony
     *
     * @param mmsUri The MMS pdu Uri
     * @return A memory copy of the MMS pdu including parts (but not addresses)
     */
    @JvmStatic
    fun loadMms(mmsUri: Uri?): DatabaseMessages.MmsMessage? {
        val context: Context = Factory.get().applicationContext
        val resolver = context.contentResolver
        var mms: DatabaseMessages.MmsMessage? = null
        var cursor: Cursor? = null
        // Load pdu first
        try {
            cursor = SqliteWrapper.query(context, resolver,
                mmsUri,
                DatabaseMessages.MmsMessage.getProjection(),
                null /*selection*/, null /*selectionArgs*/, null /*sortOrder*/)
            if (cursor != null && cursor.moveToFirst()) {
                mms = DatabaseMessages.MmsMessage.get(cursor)
            }
        } catch (e: SQLiteException) {
            LogUtil.e(TAG, "MmsLoader: query pdu failure: " + e, e)
        } finally {
            cursor?.close()
        }
        if (mms == null) {
            return null
        }
        // Load parts except SMIL
        // TODO: we may need to load SMIL part in the future.
        val rowId = parseRowIdFromMessageUri(mmsUri)
        val selection = String.format(
            Locale.US,
            "%s != '%s' AND %s = ?",
            Mms.Part.CONTENT_TYPE,
            ContentType.APP_SMIL,
            Mms.Part.MSG_ID)
        try {
            cursor = SqliteWrapper.query(context, resolver,
                MMS_PART_CONTENT_URI,
                DatabaseMessages.MmsPart.PROJECTION,
                selection,
                arrayOf(java.lang.String.valueOf(rowId)),
                null /*sortOrder*/)
            if (cursor != null) {
                while (cursor.moveToNext()) {
                    mms.addPart(DatabaseMessages.MmsPart.get(cursor, true /*loadMedia*/))
                }
            }
        } catch (e: SQLiteException) {
            LogUtil.e(TAG, "MmsLoader: query parts failure: " + e, e)
        } finally {
            cursor?.close()
        }
        return mms
    }

    /**
     * Get the sender of an MMS message
     *
     * @param recipients The recipient list of the message
     * @param mmsUri The pdu uri of the MMS
     * @return The sender phone number of the MMS
     */
    @JvmStatic
    fun getMmsSender(recipients: List<String>?, mmsUri: String?): String? {
        val context: Context = Factory.get().applicationContext
        // We try to avoid the database query.
        // If this is a 1v1 conv., then the other party is the sender
        if (recipients != null && recipients.size == 1) {
            return recipients[0]
        }
        // Otherwise, we have to query the MMS addr table for sender address
        // This should only be done for a received group mms message
        val cursor = SqliteWrapper.query(
            context,
            context.contentResolver,
            Uri.withAppendedPath(Uri.parse(mmsUri), "addr"),
            arrayOf(Mms.Addr.ADDRESS, Mms.Addr.CHARSET),
            Mms.Addr.TYPE + "=" + PduHeaders.FROM,
            null /*selectionArgs*/,
            null /*sortOrder*/)
        if (cursor != null) {
            cursor.use {
                if (it.moveToFirst()) {
                    return DatabaseMessages.MmsAddr.get(it)
                }
            }
        }
        return null
    }

    @JvmStatic
    fun bugleStatusForMms(isOutgoing: Boolean, isNotification: Boolean,
        messageBox: Int): Int {
        val bugleStatus: Int
        // For a message we sync either
        if (isOutgoing) {
            bugleStatus = if (messageBox == Mms.MESSAGE_BOX_OUTBOX || messageBox == Mms.MESSAGE_BOX_FAILED) {
                // Not sent counts as failed and available for manual resend
                MessageData.BUGLE_STATUS_OUTGOING_FAILED
            } else {
                // Otherwise outgoing message is complete
                MessageData.BUGLE_STATUS_OUTGOING_COMPLETE
            }
        } else if (isNotification) {
            // Incoming MMS notifications we sync count as failed and available for manual download
            bugleStatus = MessageData.BUGLE_STATUS_INCOMING_YET_TO_MANUAL_DOWNLOAD
        } else {
            // Other incoming MMS messages are complete
            bugleStatus = MessageData.BUGLE_STATUS_INCOMING_COMPLETE
        }
        return bugleStatus
    }

    @JvmStatic
    fun createMmsMessage(mms: DatabaseMessages.MmsMessage?,
        conversationId: String?, participantId: String?, selfId: String?,
        bugleStatus: Int): MessageData {
        Assert.notNull(mms)
        val isNotification = (mms!!.mMmsMessageType ==
            PduHeaders.MESSAGE_TYPE_NOTIFICATION_IND)
        val rawMmsStatus = (if (bugleStatus < MessageData.BUGLE_STATUS_FIRST_INCOMING)
            mms.mRetrieveStatus else mms.mResponseStatus)

        val message = MessageData.createMmsMessage(mms.getUri()!!,
            participantId, selfId, conversationId, isNotification, bugleStatus,
            mms.mContentLocation, mms.mTransactionId, mms.mPriority, mms.mSubject,
            mms.mSeen, mms.mRead, mms.getSize(), rawMmsStatus,
            mms.mExpiryInMillis, mms.mSentTimestampInMillis, mms.mTimestampInMillis)

        for (part in mms.mParts) {
            val messagePart = createMmsMessagePart(part)
            // Import media and text parts (skip SMIL and others)
            if (messagePart != null) {
                message.addPart(messagePart)
            }
        }

        if (!message.getParts().iterator().hasNext()) {
            message.addPart(MessagePartData.createEmptyMessagePart())
        }

        return message
    }

    @JvmStatic
    fun createMmsMessagePart(part: DatabaseMessages.MmsPart): MessagePartData? {
        var messagePart: MessagePartData? = null
        if (part.isText()) {
            val mmsTextLengthLimit = BugleGservicesKeys.MMS_TEXT_LIMIT_DEFAULT
            var text = part.mText
            if (text != null && text.length > mmsTextLengthLimit) {
                // Limit the text to a reasonable value. We ran into a situation where a vcard
                // with a photo was sent as plain text. The massive amount of text caused the
                // app to hang, ANR, and eventually crash in native text code.
                text = text.substring(0, mmsTextLengthLimit)
            }
            messagePart = MessagePartData.createTextMessagePart(text)
        } else if (part.isMedia()) {
            messagePart = MessagePartData.createMediaMessagePart(part.mContentType,
                part.getDataUri(), MessagePartData.UNSPECIFIED_SIZE,
                MessagePartData.UNSPECIFIED_SIZE)
        }
        return messagePart
    }

    @JvmStatic
    fun clearMmsStatus(context: Context, uri: Uri?) {
        // Messaging application can leave invalid values in STATUS field of M-Notification.ind
        // messages.  Take this opportunity to clear it.
        // Downloading status just kept in local db and not reflected into telephony.
        val values = ContentValues(1)
        values.putNull(Mms.STATUS)
        SqliteWrapper.update(context, context.contentResolver,
            uri, values, null, null)
    }

    // Selection for dedup algorithm:
    // ((m_type=NOTIFICATION_IND) OR (m_type=RETRIEVE_CONF)) AND (exp>NOW)) AND (t_id=xxxxxx)
    // i.e. If it is NotificationInd or RetrieveConf and not expired
    //      AND transaction id is the input id
    private val DUP_NOTIFICATION_QUERY_SELECTION =
        "((" + Mms.MESSAGE_TYPE + "=?) OR (" + Mms.MESSAGE_TYPE + "=?)) AND (" +
            Mms.EXPIRY + ">?) AND (" + Mms.TRANSACTION_ID + "=?)"

    @JvmStatic
    fun processReceivedPdu(context: Context,
        pushData: ByteArray?, subId: Int, subPhoneNumber: String?): DatabaseMessages.MmsMessage? {
        // Parse data

        // Insert placeholder row to telephony and local db
        // Get raw PDU push-data from the message and parse it
        val parser = PduParser(pushData,
            MmsConfig.get(subId).getSupportMmsContentDisposition())
        val pdu = parser.parse()

        if (null == pdu) {
            LogUtil.e(TAG, "Invalid PUSH data")
            return null
        }

        val p = PduPersister.getPduPersister(context)
        val type = pdu.getMessageType()

        var messageUri: Uri? = null
        when (type) {
            PduHeaders.MESSAGE_TYPE_DELIVERY_IND, PduHeaders.MESSAGE_TYPE_READ_ORIG_IND -> {
                LogUtil.w(TAG, "Received unsupported WAP Push, type=" + type)
            }
            PduHeaders.MESSAGE_TYPE_NOTIFICATION_IND -> {
                val nInd = pdu as NotificationInd

                if (MmsConfig.get(subId).getTransIdEnabled()) {
                    val contentLocationTemp = nInd.getContentLocation()
                    if ('='.code.toByte() == contentLocationTemp[contentLocationTemp.size - 1]) {
                        val transactionIdTemp = nInd.getTransactionId()
                        val contentLocationWithId =
                            ByteArray(contentLocationTemp.size +
                                transactionIdTemp.size)
                        System.arraycopy(contentLocationTemp, 0, contentLocationWithId,
                            0, contentLocationTemp.size)
                        System.arraycopy(transactionIdTemp, 0, contentLocationWithId,
                            contentLocationTemp.size, transactionIdTemp.size)
                        nInd.setContentLocation(contentLocationWithId)
                    }
                }
                val dups = getDupNotifications(context, nInd)
                if (dups == null) {
                    val inboxUri: Uri?
                    try {
                        inboxUri = p.persist(pdu, Mms.Inbox.CONTENT_URI, subId, subPhoneNumber,
                            null)
                        messageUri = ContentUris.withAppendedId(Mms.CONTENT_URI,
                            ContentUris.parseId(inboxUri!!))
                    } catch (e: MmsException) {
                        LogUtil.e(TAG, "Failed to save the data from PUSH: type=" + type, e)
                    }
                } else {
                    LogUtil.w(TAG, "Received WAP Push is a dup: " + Joiner.on(',').join(dups))
                    if (LogUtil.isLoggable(TAG, LogUtil.VERBOSE)) {
                        LogUtil.w(TAG, "Dup Transaction Id=" + String(nInd.getTransactionId()))
                    }
                }
            }
            else -> LogUtil.e(TAG, "Received unrecognized WAP Push, type=" + type)
        }

        var mms: DatabaseMessages.MmsMessage? = null
        if (messageUri != null) {
            mms = loadMms(messageUri)
        }
        return mms
    }

    @JvmStatic
    fun insertSendingMmsMessage(context: Context, recipients: List<String>,
        content: MessageData?, subId: Int, subPhoneNumber: String?,
        timestamp: Long): Uri? {
        val sendReq = createMmsSendReq(
            context, subId, recipients.toTypedArray(), content,
            DEFAULT_DELIVERY_REPORT_MODE,
            DEFAULT_READ_REPORT_MODE,
            DEFAULT_EXPIRY_TIME_IN_SECONDS,
            DEFAULT_PRIORITY,
            timestamp)
        var messageUri: Uri? = null
        if (sendReq != null) {
            val outboxUri = insertSendReq(context, sendReq, subId, subPhoneNumber)
            if (outboxUri != null) {
                messageUri = ContentUris.withAppendedId(Telephony.Mms.CONTENT_URI,
                    ContentUris.parseId(outboxUri))
                if (LogUtil.isLoggable(TAG, LogUtil.DEBUG)) {
                    LogUtil.d(TAG, "Mmsutils: Inserted sending MMS message into telephony, uri: " +
                        outboxUri)
                }
            } else {
                LogUtil.e(TAG, "insertSendingMmsMessage: failed to persist message into telephony")
            }
        }
        return messageUri
    }

    @JvmStatic
    fun readSendingMmsMessage(messageUri: Uri?,
        conversationId: String?, participantId: String?, selfId: String?): MessageData? {
        var message: MessageData? = null
        if (messageUri != null) {
            val mms = loadMms(messageUri)

            // Make sure that the message has not been deleted from the Telephony DB
            if (mms != null) {
                // Transform the message
                message = createMmsMessage(mms, conversationId, participantId, selfId,
                    MessageData.BUGLE_STATUS_OUTGOING_RESENDING)
            }
        }
        return message
    }

    @JvmStatic
    fun isDeliveryReportRequired(subId: Int): Boolean {
        if (!MmsConfig.get(subId).getSMSDeliveryReportsEnabled()) {
            return false
        }
        val context: Context = Factory.get().applicationContext
        val res = context.resources
        val prefs = BuglePrefs.getSubscriptionPrefs(subId)
        val deliveryReportKey = res.getString(R.string.delivery_reports_pref_key)
        val defaultValue = res.getBoolean(R.bool.delivery_reports_pref_default)
        return prefs.getBoolean(deliveryReportKey, defaultValue)
    }

    /**
     * Delete SMS and MMS messages in a particular thread
     *
     * @return the number of messages deleted
     */
    @JvmStatic
    fun deleteThread(threadId: Long, cutOffTimestampInMillis: Long): Int {
        val resolver = Factory.get().applicationContext.contentResolver
        val threadUri = ContentUris.withAppendedId(Telephony.Threads.CONTENT_URI, threadId)
        return if (cutOffTimestampInMillis < Long.MAX_VALUE) {
            resolver.delete(threadUri, Sms.DATE + "<=?",
                arrayOf(java.lang.String.valueOf(cutOffTimestampInMillis)))
        } else {
            resolver.delete(threadUri, null /* smsSelection */, null /* selectionArgs */)
        }
    }

    /**
     * Delete single SMS and MMS message
     *
     * @return number of rows deleted (should be 1 or 0)
     */
    @JvmStatic
    fun deleteMessage(messageUri: Uri): Int {
        val resolver = Factory.get().applicationContext.contentResolver
        return resolver.delete(messageUri, null /* selection */, null /* selectionArgs */)
    }

    @JvmStatic
    fun mapRawStatusToErrorResourceId(bugleStatus: Int, rawStatus: Int): Int {
        var stringResId = R.string.message_status_send_failed
        when (rawStatus) {
            PduHeaders.RESPONSE_STATUS_ERROR_SERVICE_DENIED,
            PduHeaders.RESPONSE_STATUS_ERROR_PERMANENT_SERVICE_DENIED ->
                stringResId = R.string.mms_failure_outgoing_service
            PduHeaders.RESPONSE_STATUS_ERROR_SENDING_ADDRESS_UNRESOLVED,
            PduHeaders.RESPONSE_STATUS_ERROR_TRANSIENT_SENDNG_ADDRESS_UNRESOLVED,
            PduHeaders.RESPONSE_STATUS_ERROR_PERMANENT_SENDING_ADDRESS_UNRESOLVED ->
                stringResId = R.string.mms_failure_outgoing_address
            PduHeaders.RESPONSE_STATUS_ERROR_MESSAGE_FORMAT_CORRUPT,
            PduHeaders.RESPONSE_STATUS_ERROR_PERMANENT_MESSAGE_FORMAT_CORRUPT ->
                stringResId = R.string.mms_failure_outgoing_corrupt
            PduHeaders.RESPONSE_STATUS_ERROR_CONTENT_NOT_ACCEPTED,
            PduHeaders.RESPONSE_STATUS_ERROR_PERMANENT_CONTENT_NOT_ACCEPTED ->
                stringResId = R.string.mms_failure_outgoing_content
            PduHeaders.RESPONSE_STATUS_ERROR_UNSUPPORTED_MESSAGE ->
                stringResId = R.string.mms_failure_outgoing_unsupported
            MessageData.RAW_TELEPHONY_STATUS_MESSAGE_TOO_BIG ->
                stringResId = R.string.mms_failure_outgoing_too_large
        }
        return stringResId
    }

    // ====== 以下为上方遗漏区段的就地搬运(insert/thread/sms 发送与各 part 组装) ======

    @JvmStatic
    fun getRequestStatusDescription(status: Int): String {
        return when (status) {
            MMS_REQUEST_SUCCEEDED -> "SUCCEEDED"
            MMS_REQUEST_AUTO_RETRY -> "AUTO_RETRY"
            MMS_REQUEST_MANUAL_RETRY -> "MANUAL_RETRY"
            MMS_REQUEST_NO_RETRY -> "NO_RETRY"
            else -> status.toString() + " (check MmsUtils)"
        }
    }

    /**
     * Type selection for importing sms messages.
     *
     * @return The SQL selection for importing sms messages
     */
    @JvmStatic
    fun getSmsTypeSelectionSql(): String {
        return REMOTE_SMS_SELECTION
    }

    /**
     * Type selection for importing mms messages.
     *
     * @return The SQL selection for importing mms messages. This selects the message type,
     * not including the selection on timestamp.
     */
    @JvmStatic
    fun getMmsTypeSelectionSql(): String {
        return REMOTE_MMS_SELECTION
    }

    class MmsInfo {
        @JvmField
        var mUri: Uri? = null
        @JvmField
        var mMessageSize = 0
        @JvmField
        var mPduBody: PduBody? = null
    }

    @JvmStatic
    fun makePduBody(context: Context, message: MessageData,
        subId: Int): MmsInfo {
        val pb = PduBody()

        // Compute data size requirements for this message: count up images and total size of
        // non-image attachments.
        var totalLength = 0
        var countImage = 0
        for (part in message.getParts()) {
            if (part.isAttachment()) {
                val contentType = part.getContentType()
                if (ContentType.isImageType(contentType)) {
                    countImage++
                } else if (ContentType.isVCardType(contentType)) {
                    totalLength += getDataLength(context, part.getContentUri())
                } else {
                    totalLength += getMediaFileSize(part.getContentUri()).toInt()
                }
            }
        }
        val minSize = (countImage * MIN_IMAGE_BYTE_SIZE).toLong()
        val byteBudget = (MmsConfig.get(subId).getMaxMessageSize() - totalLength -
            MMS_MAX_SIZE_SLOP).toLong()
        val budgetFactor = if (minSize > 0) Math.max(1.0, byteBudget / minSize.toDouble()) else 1.0
        val bytesPerImage = (budgetFactor * MIN_IMAGE_BYTE_SIZE).toInt()
        val widthLimit = MmsConfig.get(subId).getMaxImageWidth()
        val heightLimit = MmsConfig.get(subId).getMaxImageHeight()

        // Actually add the attachments, shrinking images appropriately.
        var index = 0
        totalLength = 0
        var hasVisualAttachment = false
        var hasNonVisualAttachment = false
        var hasText = false
        val smilBody = StringBuilder()
        for (part in message.getParts()) {
            val srcName: String
            if (part.isAttachment()) {
                var contentType = part.getContentType()
                val extension = ContentType.getExtensionFromMimeType(contentType)
                if (ContentType.isImageType(contentType)) {
                    srcName = if (extension != null) {
                        String.format(Locale.getDefault(), "image%06d.%s", index,
                            extension)
                    } else {
                        // There's a good chance that if we selected the image from our media picker
                        // the content type is image/*. Fix the content type here for gifs so that
                        // we only need to open the input stream once. All other gif vs static image
                        // checks will only have to do a string comparison which is much cheaper.
                        val isGif = ImageUtils.isGif(contentType, part.getContentUri()!!)
                        contentType = if (isGif) ContentType.IMAGE_GIF else contentType
                        String.format(Locale.getDefault(),
                            if (isGif) "image%06d.gif" else "image%06d.jpg", index)
                    }
                    smilBody.append(String.format(sSmilImagePart, srcName))
                    totalLength += addPicturePart(context, pb, index, part,
                        widthLimit, heightLimit, bytesPerImage, srcName, contentType!!)
                    hasVisualAttachment = true
                } else if (ContentType.isVideoType(contentType)) {
                    srcName = String.format(Locale.getDefault(), "video%06d.%s", index,
                        extension ?: "mp4")
                    val length = addVideoPart(context, pb, part, srcName)
                    totalLength += length
                    smilBody.append(String.format(Locale.getDefault(), sSmilVideoPart, srcName,
                        getMediaDurationMs(context, part, DEFAULT_DURATION)))
                    hasVisualAttachment = true
                } else if (ContentType.isVCardType(contentType)) {
                    srcName = String.format(Locale.getDefault(), "contact%06d.vcf", index)
                    totalLength += addVCardPart(context, pb, part, srcName)
                    smilBody.append(String.format(sSmilPart, srcName))
                    hasNonVisualAttachment = true
                } else if (ContentType.isAudioType(contentType)) {
                    srcName = String.format(Locale.getDefault(), "recording%06d.%s",
                        index, extension ?: "amr")
                    totalLength += addOtherPart(context, pb, part, srcName)
                    val duration = getMediaDurationMs(context, part, -1)
                    Assert.isTrue(duration != -1)
                    smilBody.append(String.format(Locale.getDefault(), sSmilAudioPart, srcName,
                        duration))
                    hasNonVisualAttachment = true
                } else {
                    srcName = String.format(Locale.getDefault(), "other%06d.dat", index)
                    totalLength += addOtherPart(context, pb, part, srcName)
                    smilBody.append(String.format(sSmilPart, srcName))
                }
                index++
            }
            if (!TextUtils.isEmpty(part.getText())) {
                hasText = true
            }
        }

        if (hasText) {
            val srcName = String.format(Locale.getDefault(), "text.%06d.txt", index)
            val text = message.getMessageText()
            totalLength += addTextPart(context, pb, text!!, srcName)

            // Append appropriate SMIL to the body.
            smilBody.append(String.format(sSmilTextPart, srcName))
        }

        val smilTemplate = getSmilTemplate(hasVisualAttachment,
            hasNonVisualAttachment, hasText)
        addSmilPart(pb, smilTemplate, smilBody.toString())

        val mmsInfo = MmsInfo()
        mmsInfo.mPduBody = pb
        mmsInfo.mMessageSize = totalLength

        return mmsInfo
    }

    private fun getMediaDurationMs(context: Context, part: MessagePartData,
        defaultDurationMs: Int): Int {
        Assert.notNull(context)
        Assert.notNull(part)
        Assert.isTrue(ContentType.isAudioType(part.getContentType()) ||
            ContentType.isVideoType(part.getContentType()))

        val retriever = MediaMetadataRetrieverWrapper()
        try {
            retriever.setDataSource(part.getContentUri()!!)
            return retriever.extractInteger(
                MediaMetadataRetriever.METADATA_KEY_DURATION, defaultDurationMs)
        } catch (e: IOException) {
            LogUtil.i(LogUtil.BUGLE_TAG, "Error extracting duration from " + part.getContentUri(), e)
            return defaultDurationMs
        } finally {
            retriever.release()
        }
    }

    private fun setPartContentLocationAndId(part: PduPart, srcName: String) {
        // Set Content-Location.
        part.setContentLocation(srcName.toByteArray())

        // Set Content-Id.
        val index = srcName.lastIndexOf(".")
        val contentId = if (index == -1) srcName else srcName.substring(0, index)
        part.setContentId(contentId.toByteArray())
    }

    private fun addTextPart(context: Context, pb: PduBody,
        text: String, srcName: String): Int {
        val part = PduPart()

        // Set Charset if it's a text media.
        part.setCharset(CharacterSets.UTF_8)

        // Set Content-Type.
        part.setContentType(ContentType.TEXT_PLAIN.toByteArray())

        // Set Content-Location.
        setPartContentLocationAndId(part, srcName)

        part.setData(text.toByteArray())

        pb.addPart(part)

        return part.getData().size
    }

    private fun addPicturePart(context: Context, pb: PduBody, index: Int,
        messagePart: MessagePartData, widthLimitArg: Int, heightLimitArg: Int,
        maxPartSize: Int, srcName: String, contentType: String): Int {
        val imageUri = messagePart.getContentUri()
        val width = messagePart.getWidth()
        val height = messagePart.getHeight()
        var widthLimit = widthLimitArg
        var heightLimit = heightLimitArg

        // Swap the width and height limits to match the orientation of the image so we scale the
        // picture as little as possible.
        if ((height > width) != (heightLimit > widthLimit)) {
            val temp = widthLimit
            widthLimit = heightLimit
            heightLimit = temp
        }

        val orientation = ImageUtils.getOrientation(context, imageUri!!)
        var imageSize = getDataLength(context, imageUri)
        if (imageSize <= 0) {
            LogUtil.e(TAG, "Can't get image", Exception())
            return 0
        }

        LogUtil.v(TAG, "addPicturePart size: " + imageSize + " width: " +
            width + " widthLimit: " + widthLimit +
            " height: " + height +
            " heightLimit: " + heightLimit)

        var part: PduPart
        // Check if we're already within the limits - in which case we don't need to resize.
        // The size can be zero here, even when the media has content. See the comment in
        // MediaModel.initMediaSize. Sometimes it'll compute zero and it's costly to read the
        // whole stream to compute the size. When we call getResizedImageAsPart(), we'll correctly
        // set the size.
        part = if (imageSize <= maxPartSize &&
            width <= widthLimit &&
            height <= heightLimit &&
            (orientation == androidx.exifinterface.media.ExifInterface.ORIENTATION_UNDEFINED ||
                orientation == androidx.exifinterface.media.ExifInterface.ORIENTATION_NORMAL)
        ) {
            LogUtil.v(TAG, "addPicturePart - already sized")
            val p = PduPart()
            p.setDataUri(imageUri)
            p.setContentType(contentType.toByteArray())
            p
        } else {
            val p = getResizedImageAsPart(widthLimit, heightLimit, maxPartSize,
                width, height, orientation, imageUri!!, context, contentType)
                ?: run {
                    LogUtil.e(TAG, "Can't resize image: not enough memory?", OutOfMemoryError())
                    throw OutOfMemoryError()
                }
            imageSize = p.getData().size
            p
        }

        setPartContentLocationAndId(part, srcName)

        pb.addPart(index, part)

        LogUtil.v(TAG, "addPicturePart size: " + imageSize)

        return imageSize
    }

    private fun addPartForUri(context: Context, pb: PduBody,
        srcName: String, uri: Uri?, contentType: String?) {
        val part = PduPart()
        part.setDataUri(uri)
        // 原文 contentType.getBytes()——contentType 为 null 时 Java 即 NPE,!! 同位
        part.setContentType(contentType!!.toByteArray())

        setPartContentLocationAndId(part, srcName)

        pb.addPart(part)
    }

    private fun addVCardPart(context: Context, pb: PduBody,
        messagePart: MessagePartData, srcName: String): Int {
        val vcardUri = messagePart.getContentUri()
        val contentType = messagePart.getContentType()
        val vcardSize = getDataLength(context, vcardUri)
        if (vcardSize <= 0) {
            LogUtil.e(TAG, "Can't get vcard", Exception())
            return 0
        }

        addPartForUri(context, pb, srcName, vcardUri, contentType)

        LogUtil.v(TAG, "addVCardPart size: " + vcardSize)

        return vcardSize
    }

    /**
     * Add video part recompressing video if necessary.  If recompression fails, part is not
     * added.
     */
    private fun addVideoPart(context: Context, pb: PduBody,
        messagePart: MessagePartData, srcName: String): Int {
        val attachmentUri = messagePart.getContentUri()
        var contentType = messagePart.getContentType()

        LogUtil.v(TAG, "addPart attachmentUrl: " + attachmentUri.toString())

        if (TextUtils.isEmpty(contentType)) {
            contentType = ContentType.VIDEO_3G2
        }

        addPartForUri(context, pb, srcName, attachmentUri, contentType)
        return getMediaFileSize(attachmentUri).toInt()
    }

    private fun addOtherPart(context: Context, pb: PduBody,
        messagePart: MessagePartData, srcName: String): Int {
        val attachmentUri = messagePart.getContentUri()
        val contentType = messagePart.getContentType()

        LogUtil.v(TAG, "addPart attachmentUrl: " + attachmentUri.toString())

        val dataSize = getMediaFileSize(attachmentUri).toInt()

        addPartForUri(context, pb, srcName, attachmentUri, contentType)

        return dataSize
    }

    private fun addSmilPart(pb: PduBody, smilTemplate: String,
        smilBody: String) {
        val smilPart = PduPart()
        smilPart.setContentId("smil".toByteArray())
        smilPart.setContentLocation("smil.xml".toByteArray())
        smilPart.setContentType(ContentType.APP_SMIL.toByteArray())
        val smil = String.format(smilTemplate, smilBody)
        smilPart.setData(smil.toByteArray())
        pb.addPart(0, smilPart)
    }

    private fun getSmilTemplate(hasVisualAttachments: Boolean,
        hasNonVisualAttachments: Boolean, hasText: Boolean): String {
        return if (hasVisualAttachments) {
            if (hasText) sSmilVisualAttachmentsWithText else sSmilVisualAttachmentsOnly
        } else if (hasNonVisualAttachments) {
            if (hasText) sSmilNonVisualAttachmentsWithText else sSmilNonVisualAttachmentsOnly
        } else {
            sSmilTextOnly
        }
    }

    private fun getDataLength(context: Context, uri: Uri?): Int {
        var `is`: InputStream? = null
        try {
            `is` = context.contentResolver.openInputStream(uri!!)
            try {
                return if (`is` == null) 0 else `is`.available()
            } catch (e: IOException) {
                LogUtil.e(TAG, "getDataLength couldn't stream: " + uri, e)
            }
        } catch (e: FileNotFoundException) {
            LogUtil.e(TAG, "getDataLength couldn't open: " + uri, e)
        } finally {
            if (`is` != null) {
                try {
                    `is`.close()
                } catch (e: IOException) {
                    LogUtil.e(TAG, "getDataLength couldn't close: " + uri, e)
                }
            }
        }
        return 0
    }

    /**
     * Returns `true` if group mms is turned on,
     * `false` otherwise.
     *
     * For the group mms feature to be enabled, the following must be true:
     *  1. the feature is enabled in mms_config.xml (currently on by default)
     *  2. the feature is enabled in the SMS settings page
     *
     * @return true if group mms is supported
     */
    @JvmStatic
    fun groupMmsEnabled(subId: Int): Boolean {
        val context: Context = Factory.get().applicationContext
        val resources = context.resources
        val prefs = BuglePrefs.getSubscriptionPrefs(subId)
        val groupMmsKey = resources.getString(R.string.group_mms_pref_key)
        val groupMmsEnabledDefault = resources.getBoolean(R.bool.group_mms_pref_default)
        val groupMmsPrefOn = prefs.getBoolean(groupMmsKey, groupMmsEnabledDefault)
        return MmsConfig.get(subId).getGroupMmsEnabled() && groupMmsPrefOn
    }

    /**
     * Get a version of this image resized to fit the given dimension and byte-size limits. Note
     * that the content type of the resulting PduPart may not be the same as the content type of
     * this UriImage; always call [PduPart.getContentType] to get the new content type.
     *
     * @param widthLimit The width limit, in pixels
     * @param heightLimit The height limit, in pixels
     * @param byteLimit The binary size limit, in bytes
     * @param width The image width, in pixels
     * @param height The image height, in pixels
     * @param orientation Orientation constant from ExifInterface for rotating or flipping the
     *                    image
     * @param imageUri Uri to the image data
     * @param context Needed to open the image
     * @return A new PduPart containing the resized image data
     */
    private fun getResizedImageAsPart(widthLimit: Int,
        heightLimit: Int, byteLimit: Int, width: Int, height: Int,
        orientation: Int, imageUri: Uri, context: Context, contentType: String): PduPart? {
        val part = PduPart()

        val data = ImageResizer.getResizedImageData(width, height, orientation,
            widthLimit, heightLimit, byteLimit, imageUri, context, contentType)
        if (data == null) {
            LogUtil.v(TAG, "Resize image failed.")
            return null
        }

        part.setData(data)
        // Any static images will be compressed into a jpeg
        val contentTypeOfResizedImage = if (ImageUtils.isGif(contentType, imageUri))
            ContentType.IMAGE_GIF else ContentType.IMAGE_JPEG
        part.setContentType(contentTypeOfResizedImage.toByteArray())

        return part
    }

    /**
     * Get media file size
     */
    @JvmStatic
    fun getMediaFileSize(uri: Uri?): Long {
        val context: Context = Factory.get().applicationContext
        var fd: AssetFileDescriptor? = null
        try {
            fd = context.contentResolver.openAssetFileDescriptor(uri!!, "r")
            if (fd != null) {
                return fd.getParcelFileDescriptor().getStatSize()
            }
        } catch (e: FileNotFoundException) {
            LogUtil.e(TAG, "MmsUtils.getMediaFileSize: cound not find media file: " + e, e)
        } finally {
            if (fd != null) {
                try {
                    fd.close()
                } catch (e: IOException) {
                    LogUtil.e(TAG, "MmsUtils.getMediaFileSize: failed to close " + e, e)
                }
            }
        }
        return 0L
    }

    // Code for extracting the actual phone numbers for the participants in a conversation,
    // given a thread id.

    @JvmStatic
    fun getRecipientsByThread(threadId: Long): List<String>? {
        val spaceSepIds = getRawRecipientIdsForThread(threadId)
        if (!TextUtils.isEmpty(spaceSepIds)) {
            val context: Context = Factory.get().applicationContext
            return getAddresses(context, spaceSepIds!!)
        }
        return null
    }

    // NOTE: There are phones on which you can't get the recipients from the thread id for SMS
    // until you have a message in the conversation!
    @JvmStatic
    fun getRawRecipientIdsForThread(threadId: Long): String? {
        if (threadId <= 0) {
            return null
        }
        val context: Context = Factory.get().applicationContext
        val cr = context.contentResolver
        val thread = cr.query(
            ALL_THREADS_URI,
            RECIPIENTS_PROJECTION, "_id=?", arrayOf(java.lang.String.valueOf(threadId)), null)
        if (thread != null) {
            thread.use {
                if (it.moveToFirst()) {
                    // recipientIds will be a space-separated list of ids into the
                    // canonical addresses table.
                    return it.getString(RECIPIENT_IDS)
                }
            }
        }
        return null
    }

    private fun getAddresses(context: Context, spaceSepIds: String): List<String> {
        val numbers = ArrayList<String>()
        val ids = spaceSepIds.split(" ".toRegex()).dropLastWhile { it.isEmpty() }.toTypedArray()
        for (id in ids) {
            val longId: Long

            try {
                longId = java.lang.Long.parseLong(id)
                if (longId < 0) {
                    LogUtil.e(TAG, "MmsUtils.getAddresses: invalid id " + longId)
                    continue
                }
            } catch (ex: NumberFormatException) {
                LogUtil.e(TAG, "MmsUtils.getAddresses: invalid id. " + ex, ex)
                // skip this id
                continue
            }

            // TODO: build a single query where we get all the addresses at once.
            var c: Cursor? = null
            try {
                c = context.contentResolver.query(
                    ContentUris.withAppendedId(SINGLE_CANONICAL_ADDRESS_URI, longId),
                    null, null, null, null)
            } catch (e: Exception) {
                LogUtil.e(TAG, "MmsUtils.getAddresses: query failed for id " + longId, e)
            }
            if (c != null) {
                try {
                    if (c.moveToFirst()) {
                        val number = c.getString(0)
                        if (!TextUtils.isEmpty(number)) {
                            numbers.add(number)
                        } else {
                            LogUtil.w(TAG, "Canonical MMS/SMS address is empty for id: " + longId)
                        }
                    }
                } finally {
                    c.close()
                }
            }
        }
        if (numbers.isEmpty()) {
            LogUtil.w(TAG, "No MMS addresses found from ids string [" + spaceSepIds + "]")
        }
        return numbers
    }

    // Get telephony SMS thread ID
    @JvmStatic
    fun getOrCreateSmsThreadId(context: Context, dest: String?): Long {
        // use destinations to determine threadId
        val recipients = HashSet<String>()
        // null 收件人下游必崩(Java 同),快速失败
        recipients.add(dest!!)
        return try {
            MmsSmsUtils.Threads.getOrCreateThreadId(context, recipients)
        } catch (e: IllegalArgumentException) {
            LogUtil.e(TAG, "MmsUtils: getting thread id failed: " + e)
            -1
        }
    }

    // Get telephony SMS thread ID
    @JvmStatic
    fun getOrCreateThreadId(context: Context, dests: List<String>?): Long {
        if (dests == null || dests.size == 0) {
            return -1
        }
        // use destinations to determine threadId
        val recipients = HashSet(dests)
        return try {
            MmsSmsUtils.Threads.getOrCreateThreadId(context, recipients)
        } catch (e: IllegalArgumentException) {
            LogUtil.e(TAG, "MmsUtils: getting thread id failed: " + e)
            -1
        }
    }

    // Insert an SMS message to telephony
    @JvmStatic
    fun insertSmsMessage(context: Context, uri: Uri, subId: Int,
        dest: String?, text: String?, timestamp: Long, status: Int,
        type: Int, threadId: Long): Uri? {
        var response: Uri? = null
        try {
            response = addMessageToUri(context.contentResolver, uri, subId, dest,
                text, null /* subject */, java.lang.Long.valueOf(timestamp), true /* read */,
                true /* seen */, status, type, threadId)
            if (LogUtil.isLoggable(TAG, LogUtil.DEBUG)) {
                LogUtil.d(TAG, "Mmsutils: Inserted SMS message into telephony (type = " + type + ")" +
                    ", uri: " + response)
            }
        } catch (e: SQLiteException) {
            LogUtil.e(TAG, "MmsUtils: persist sms message failure " + e, e)
        } catch (e: IllegalArgumentException) {
            LogUtil.e(TAG, "MmsUtils: persist sms message failure " + e, e)
        }
        return response
    }

    // Update SMS message type in telephony; returns true if it succeeded.
    @JvmStatic
    fun updateSmsMessageSendingStatus(context: Context, uri: Uri,
        type: Int, date: Long): Boolean {
        try {
            val resolver = context.contentResolver
            val values = ContentValues(2)

            values.put(Telephony.Sms.TYPE, type)
            values.put(Telephony.Sms.DATE, date)
            val cnt = resolver.update(uri, values, null, null)
            if (cnt == 1) {
                if (LogUtil.isLoggable(TAG, LogUtil.DEBUG)) {
                    LogUtil.d(TAG, "Mmsutils: Updated sending SMS " + uri + "; type = " + type +
                        ", date = " + date + " (millis since epoch)")
                }
                return true
            }
        } catch (e: SQLiteException) {
            LogUtil.e(TAG, "MmsUtils: update sms message failure " + e, e)
        } catch (e: IllegalArgumentException) {
            LogUtil.e(TAG, "MmsUtils: update sms message failure " + e, e)
        }
        return false
    }

    // Persist a sent MMS message in telephony
    private fun insertSendReq(context: Context, pdu: GenericPdu, subId: Int,
        subPhoneNumber: String?): Uri? {
        val persister = PduPersister.getPduPersister(context)
        var uri: Uri? = null
        try {
            // Persist the PDU
            uri = persister.persist(
                pdu,
                Mms.Sent.CONTENT_URI,
                subId,
                subPhoneNumber,
                null /*preOpenedFiles*/)
            // Update mms table to reflect sent messages are always seen and read
            val values = ContentValues(1)
            values.put(Mms.READ, 1)
            values.put(Mms.SEEN, 1)
            SqliteWrapper.update(context, context.contentResolver, uri, values, null, null)
        } catch (e: MmsException) {
            LogUtil.e(TAG, "MmsUtils: persist mms sent message failure " + e, e)
        }
        return uri
    }

    // Persist a received MMS message in telephony
    @JvmStatic
    fun insertReceivedMmsMessage(context: Context,
        retrieveConf: RetrieveConf, subId: Int, subPhoneNumber: String?,
        receivedTimestampInSeconds: Long, expiry: Long, transactionId: String?): Uri? {
        val persister = PduPersister.getPduPersister(context)
        var uri: Uri? = null
        try {
            uri = persister.persist(
                retrieveConf,
                Mms.Inbox.CONTENT_URI,
                subId,
                subPhoneNumber,
                null /*preOpenedFiles*/)

            val values = ContentValues(3)
            // Update mms table with local time instead of PDU time
            values.put(Mms.DATE, receivedTimestampInSeconds)
            // Also update the transaction id and the expiry from NotificationInd so that
            // wap push dedup would work even after the wap push is deleted.
            values.put(Mms.TRANSACTION_ID, transactionId)
            values.put(Mms.EXPIRY, expiry)
            SqliteWrapper.update(context, context.contentResolver, uri, values, null, null)
            if (LogUtil.isLoggable(TAG, LogUtil.DEBUG)) {
                LogUtil.d(TAG, "MmsUtils: Inserted MMS message into telephony, uri: " + uri)
            }
        } catch (e: MmsException) {
            LogUtil.e(TAG, "MmsUtils: persist mms received message failure " + e, e)
            // Just returns empty uri to RetrieveMmsRequest, which triggers a permanent failure
        } catch (e: SQLiteException) {
            LogUtil.e(TAG, "MmsUtils: update mms received message failure " + e, e)
            // Time update failure is ignored.
        }
        return uri
    }

    // Update MMS message type in telephony; returns true if it succeeded.
    @JvmStatic
    fun updateMmsMessageSendingStatus(context: Context, uri: Uri,
        box: Int, timestampInMillis: Long): Boolean {
        try {
            val resolver = context.contentResolver
            val values = ContentValues()

            val timestampInSeconds = timestampInMillis / 1000L
            values.put(Telephony.Mms.MESSAGE_BOX, box)
            values.put(Telephony.Mms.DATE, timestampInSeconds)
            val cnt = resolver.update(uri, values, null, null)
            if (cnt == 1) {
                if (LogUtil.isLoggable(TAG, LogUtil.DEBUG)) {
                    LogUtil.d(TAG, "Mmsutils: Updated sending MMS " + uri + "; box = " + box +
                        ", date = " + timestampInSeconds + " (secs since epoch)")
                }
                return true
            }
        } catch (e: SQLiteException) {
            LogUtil.e(TAG, "MmsUtils: update mms message failure " + e, e)
        } catch (e: IllegalArgumentException) {
            LogUtil.e(TAG, "MmsUtils: update mms message failure " + e, e)
        }
        return false
    }

    // Some providers send formfeeds in their messages. Convert those formfeeds to newlines.
    private fun replaceFormFeeds(s: String?): String {
        return if (s == null) "" else s.replace('', '\n')
    }

    // Parse the message body from message PDUs
    private fun buildMessageBodyFromPdus(msgs: Array<SmsMessage?>): String? {
        if (msgs.size == 1) {
            // There is only one part, so grab the body directly.
            return replaceFormFeeds(msgs[0]!!.getDisplayMessageBody())
        } else {
            // Build up the body from the parts.
            val body = StringBuilder()
            for (msg in msgs) {
                try {
                    // getDisplayMessageBody() can NPE if mWrappedMessage inside is null.
                    body.append(msg!!.getDisplayMessageBody())
                } catch (e: NullPointerException) {
                    // Nothing to do
                }
            }
            return replaceFormFeeds(body.toString())
        }
    }

    // Parse the message date
    @JvmStatic
    fun getMessageDate(sms: SmsMessage?, now: Long): Long? {
        // Use now for the timestamp to avoid confusion with clock
        // drift between the handset and the SMSC.
        // Check to make sure the system is giving us a non-bogus time.
        val buildDate = GregorianCalendar(2011, 8, 18) // 18 Sep 2011
        val nowDate = GregorianCalendar()
        nowDate.setTimeInMillis(now)
        var nowValue = now
        if (nowDate.before(buildDate)) {
            // It looks like our system clock isn't set yet because the current time right now
            // is before an arbitrary time we made this build. Instead of inserting a bogus
            // receive time in this case, use the timestamp of when the message was sent.
            nowValue = sms!!.getTimestampMillis()
        }
        return nowValue
    }

    /**
     * cleanseMmsSubject will take a subject that's says, "<Subject: no subject>", and return
     * a null string. Otherwise it will return the original subject string.
     * @param resources So the function can grab string resources
     * @param subject the raw subject
     */
    @JvmStatic
    fun cleanseMmsSubject(resources: Resources, subject: String?): String? {
        if (TextUtils.isEmpty(subject)) {
            return null
        }
        if (sNoSubjectStrings == null) {
            sNoSubjectStrings =
                resources.getStringArray(R.array.empty_subject_strings)
        }
        for (noSubjectString in sNoSubjectStrings!!) {
            if (subject!!.equals(noSubjectString, ignoreCase = true)) {
                return null
            }
        }
        return subject
    }

    /**
     * @return Whether to auto retrieve MMS
     */
    @JvmStatic
    fun allowMmsAutoRetrieve(subId: Int): Boolean {
        val context: Context = Factory.get().applicationContext
        val resources = context.resources
        val prefs = BuglePrefs.getSubscriptionPrefs(subId)
        val autoRetrieve = prefs.getBoolean(
            resources.getString(R.string.auto_retrieve_mms_pref_key),
            resources.getBoolean(R.bool.auto_retrieve_mms_pref_default))
        if (autoRetrieve) {
            val autoRetrieveInRoaming = prefs.getBoolean(
                resources.getString(R.string.auto_retrieve_mms_when_roaming_pref_key),
                resources.getBoolean(R.bool.auto_retrieve_mms_when_roaming_pref_default))
            val phoneUtils = PhoneUtils.get(subId)
            if ((autoRetrieveInRoaming && phoneUtils.isDataRoamingEnabled()) ||
                !phoneUtils.isRoaming()
            ) {
                return true
            }
        }
        return false
    }

    /**
     * Parse the message row id from a message Uri.
     *
     * @param messageUri The input Uri
     * @return The message row id if valid, otherwise -1
     */
    @JvmStatic
    fun parseRowIdFromMessageUri(messageUri: Uri?): Long {
        try {
            if (messageUri != null) {
                return ContentUris.parseId(messageUri)
            }
        } catch (e: UnsupportedOperationException) {
            // Nothing to do
        } catch (e: NumberFormatException) {
            // Nothing to do
        }
        return -1
    }

    @JvmStatic
    fun getSmsMessageFromDeliveryReport(intent: Intent): SmsMessage {
        val pdu = intent.getByteArrayExtra("pdu")
        val format = intent.getStringExtra("format")
        return SmsMessage.createFromPdu(pdu, format)
    }

    /**
     * Get the (?,?,...) thing for the SQL IN operator by a count
     */
    @JvmStatic
    fun getSqlInOperand(count: Int): String? {
        if (count <= 0) {
            return null
        }
        val sb = StringBuilder()
        sb.append("(?")
        for (i in 0 until count - 1) {
            sb.append(",?")
        }
        sb.append(")")
        return sb.toString()
    }

    /**
     * Get the args for SQL IN operator from a long ID array
     *
     * @param ids The original long id array
     * @param start Start of the ids to fill the args
     * @param count Number of ids to pack
     * @return The long array with the id args
     */
    private fun getSqlInOperandArgs(
        ids: LongArray, start: Int, count: Int): Array<String?>? {
        if (count <= 0) {
            return null
        }
        val args = arrayOfNulls<String>(count)
        for (i in 0 until count) {
            args[i] = java.lang.Long.toString(ids[start + i])
        }
        return args
    }

    /**
     * Create an MMS message with subject, text and image
     *
     * @return Both the M-Send.req and the M-Send.conf for processing in the caller
     */
    private fun createMmsSendReq(context: Context, subId: Int,
        recipients: Array<String>, message: MessageData?,
        requireDeliveryReport: Boolean, requireReadReport: Boolean,
        expiryTime: Long, priority: Int, timestampMillis: Long): SendReq? {
        Assert.notNull(context)
        if (recipients.isEmpty()) {
            throw IllegalArgumentException("MMS sendReq no recipient")
        }

        // Make a copy so we don't propagate changes to recipients to outside of this method
        val recipientsCopy = arrayOfNulls<String>(recipients.size)
        // Don't send phone number as is since some received phone number is malformed
        // for sending. We need to strip the separators.
        for (i in recipients.indices) {
            val recipient = recipients[i]
            recipientsCopy[i] = if (EmailAddress.isValidEmail(recipients[i])) {
                // Don't do stripping for emails
                recipient
            } else {
                stripPhoneNumberSeparators(recipient)
            }
        }

        var sendReq: SendReq? = null
        try {
            sendReq = createSendReq(context, subId, recipientsCopy,
                message, requireDeliveryReport,
                requireReadReport, expiryTime, priority, timestampMillis)
        } catch (e: InvalidHeaderValueException) {
            LogUtil.e(TAG, "InvalidHeaderValue creating sendReq PDU")
        } catch (e: OutOfMemoryError) {
            LogUtil.e(TAG, "Out of memory error creating sendReq PDU")
        }
        return sendReq
    }

    /**
     * Stripping out the invalid characters in a phone number before sending
     * MMS. We only keep alphanumeric and '*', '#', '+'.
     */
    private fun stripPhoneNumberSeparators(phoneNumber: String?): String? {
        if (phoneNumber == null) {
            return null
        }
        val len = phoneNumber.length
        val ret = StringBuilder(len)
        for (i in 0 until len) {
            val c = phoneNumber[i]
            if (Character.isLetterOrDigit(c) || c == '+' || c == '*' || c == '#') {
                ret.append(c)
            }
        }
        return ret.toString()
    }

    /**
     * Create M-Send.req for the MMS message to be sent.
     *
     * @return the M-Send.req
     * @throws InvalidHeaderValueException if there is any error in parsing the input
     */
    @Throws(InvalidHeaderValueException::class)
    internal fun createSendReq(context: Context, subId: Int,
        recipients: Array<String?>, message: MessageData?,
        requireDeliveryReport: Boolean,
        requireReadReport: Boolean, expiryTime: Long, priority: Int,
        timestampMillis: Long): SendReq {
        val req = SendReq()
        // From, per spec
        val lineNumber = PhoneUtils.get(subId).getCanonicalForSelf(true /*allowOverride*/)
        if (!TextUtils.isEmpty(lineNumber)) {
            req.setFrom(EncodedStringValue(lineNumber))
        }
        // To
        val encodedNumbers = EncodedStringValue.encodeStrings(recipients)
        if (encodedNumbers != null) {
            req.setTo(encodedNumbers)
        }
        // Subject
        if (!TextUtils.isEmpty(message!!.getMmsSubject())) {
            req.setSubject(EncodedStringValue(message.getMmsSubject()))
        }
        // Date
        req.setDate(timestampMillis / 1000L)
        // Body
        val bodyInfo = makePduBody(context, message, subId)
        req.setBody(bodyInfo.mPduBody)
        // Message size
        req.setMessageSize(bodyInfo.mMessageSize.toLong())
        // Message class
        req.setMessageClass(PduHeaders.MESSAGE_CLASS_PERSONAL_STR.toByteArray())
        // Expiry
        req.setExpiry(expiryTime)
        // Priority
        req.setPriority(priority)
        // Delivery report
        req.setDeliveryReport(if (requireDeliveryReport) PduHeaders.VALUE_YES else PduHeaders.VALUE_NO)
        // Read report
        req.setReadReport(if (requireReadReport) PduHeaders.VALUE_YES else PduHeaders.VALUE_NO)
        return req
    }

    // Max number of operands per SQL query for deleting SMS messages
    const val MAX_IDS_PER_QUERY = 128

    private val TEST_DATE_SENT_PROJECTION = arrayOf(Sms.DATE_SENT)
    private var sHasSmsDateSentColumn: Boolean? = null

    private var sNoSubjectStrings: Array<String>? = null

    // Sync all remote messages apart from drafts
    private val REMOTE_SMS_SELECTION = String.format(
        Locale.US,
        "(%s IN (%d, %d, %d, %d, %d))",
        Sms.TYPE,
        Sms.MESSAGE_TYPE_INBOX,
        Sms.MESSAGE_TYPE_OUTBOX,
        Sms.MESSAGE_TYPE_QUEUED,
        Sms.MESSAGE_TYPE_FAILED,
        Sms.MESSAGE_TYPE_SENT)

    private val REMOTE_MMS_SELECTION = String.format(
        Locale.US,
        "((%s IN (%d, %d, %d, %d)) AND (%s IN (%d, %d, %d)))",
        Mms.MESSAGE_BOX,
        Mms.MESSAGE_BOX_INBOX,
        Mms.MESSAGE_BOX_OUTBOX,
        Mms.MESSAGE_BOX_SENT,
        Mms.MESSAGE_BOX_FAILED,
        Mms.MESSAGE_TYPE,
        PduHeaders.MESSAGE_TYPE_SEND_REQ,
        PduHeaders.MESSAGE_TYPE_NOTIFICATION_IND,
        PduHeaders.MESSAGE_TYPE_RETRIEVE_CONF)

    // SMIL spec: http://www.w3.org/TR/SMIL3

    private const val DEFAULT_DURATION = 5000 //ms

    private val sSmilImagePart =
        "<par dur=\"" + DEFAULT_DURATION + "ms\">" +
            "<img src=\"%s\" region=\"Image\" />" +
            "</par>"

    private val sSmilVideoPart =
        "<par dur=\"%2\$dms\">" +
            "<video src=\"%1\$s\" dur=\"%2\$dms\" region=\"Image\" />" +
            "</par>"

    private val sSmilAudioPart =
        "<par dur=\"%2\$dms\">" +
            "<audio src=\"%1\$s\" dur=\"%2\$dms\" />" +
            "</par>"

    private val sSmilTextPart =
        "<par dur=\"" + DEFAULT_DURATION + "ms\">" +
            "<text src=\"%s\" region=\"Text\" />" +
            "</par>"

    private val sSmilPart =
        "<par dur=\"" + DEFAULT_DURATION + "ms\">" +
            "<ref src=\"%s\" />" +
            "</par>"

    private val sSmilTextOnly =
        "<smil>" +
            "<head>" +
            "<layout>" +
            "<root-layout/>" +
            "<region id=\"Text\" top=\"0\" left=\"0\" " +
            "height=\"100%%\" width=\"100%%\"/>" +
            "</layout>" +
            "</head>" +
            "<body>" +
            "%s" + // constructed body goes here
            "</body>" +
            "</smil>"

    private val sSmilVisualAttachmentsOnly =
        "<smil>" +
            "<head>" +
            "<layout>" +
            "<root-layout/>" +
            "<region id=\"Image\" fit=\"meet\" top=\"0\" left=\"0\" " +
            "height=\"100%%\" width=\"100%%\"/>" +
            "</layout>" +
            "</head>" +
            "<body>" +
            "%s" + // constructed body goes here
            "</body>" +
            "</smil>"

    private val sSmilVisualAttachmentsWithText =
        "<smil>" +
            "<head>" +
            "<layout>" +
            "<root-layout/>" +
            "<region id=\"Image\" fit=\"meet\" top=\"0\" left=\"0\" " +
            "height=\"80%%\" width=\"100%%\"/>" +
            "<region id=\"Text\" top=\"80%%\" left=\"0\" height=\"20%%\" " +
            "width=\"100%%\"/>" +
            "</layout>" +
            "</head>" +
            "<body>" +
            "%s" + // constructed body goes here
            "</body>" +
            "</smil>"

    private val sSmilNonVisualAttachmentsOnly =
        "<smil>" +
            "<head>" +
            "<layout>" +
            "<root-layout/>" +
            "</layout>" +
            "</head>" +
            "<body>" +
            "%s" + // constructed body goes here
            "</body>" +
            "</smil>"

    private val sSmilNonVisualAttachmentsWithText = sSmilTextOnly

    private val ALL_THREADS_URI =
        Threads.CONTENT_URI.buildUpon().appendQueryParameter("simple", "true").build()

    private val RECIPIENTS_PROJECTION = arrayOf(
        Threads._ID,
        Threads.RECIPIENT_IDS
    )

    private const val RECIPIENT_IDS = 1

    private val SINGLE_CANONICAL_ADDRESS_URI =
        Uri.parse("content://mms-sms/canonical-address")

    private const val MAX_RETURN = 32

    private fun getDupNotifications(context: Context, nInd: NotificationInd): Array<String?>? {
        val rawTransactionId = nInd.getTransactionId() ?: return null
        val nowSecs = System.currentTimeMillis() / 1000
        val selectionArgs = arrayOf(
            java.lang.Integer.toString(PduHeaders.MESSAGE_TYPE_NOTIFICATION_IND),
            java.lang.Integer.toString(PduHeaders.MESSAGE_TYPE_RETRIEVE_CONF),
            java.lang.Long.toString(nowSecs),
            String(rawTransactionId)
        )

        try {
            SqliteWrapper.query(
                context, context.contentResolver,
                Mms.CONTENT_URI, arrayOf(Mms._ID),
                DUP_NOTIFICATION_QUERY_SELECTION, selectionArgs, null).use { cursor ->
                val dupCount = cursor.getCount()
                if (dupCount > 0) {
                    // We already received the same notification before.
                    // Don't want to return too many dups. It is only for debugging.
                    val returnCount = if (dupCount < MAX_RETURN) dupCount else MAX_RETURN
                    val dups = arrayOfNulls<String>(returnCount)
                    var i = 0
                    while (cursor.moveToNext() && i < returnCount) {
                        dups[i] = cursor.getString(0)
                        i++
                    }
                    return dups
                }
            }
        } catch (e: SQLiteException) {
            LogUtil.e(TAG, "query failure: " + e, e)
        }
        return null
    }
}
