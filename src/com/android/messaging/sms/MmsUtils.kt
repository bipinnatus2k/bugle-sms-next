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

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.res.AssetFileDescriptor
import android.database.Cursor
import android.database.sqlite.SQLiteException
import android.net.Uri
import android.provider.Telephony.Mms
import android.provider.Telephony.Sms
import android.support.v7.mms.pdu.ContentType
import android.telephony.SmsMessage
import android.text.TextUtils

import com.android.messaging.mmslib.SqliteWrapper
import com.android.messaging.util.BuglePrefs
import com.android.messaging.util.BugleStaticContext
import com.android.messaging.util.LogUtil
import com.android.messaging.util.PhoneUtils

import java.io.FileNotFoundException
import java.io.IOException
import java.util.GregorianCalendar
import java.util.Locale

/**
 * Utils for sending sms/mms messages.
 *
 * S7b L3.3: Java -> Kotlin 忠实搬移(PDU 组装/SMIL 模板/telephony 读写/去重查询逐行保留;
 * 特征测试在岗面 insertSmsMessage/insertSendingMmsMessage/parseReceivedSmsMessage/
 * getOrCreateSmsThreadId/updateSmsReadStatus/sendSmsMessage 契约零改)。
 *
 * S13③ 死面修剪(以幸存面清单反推):② 后本文件的外部生产消费只剩七个符号——
 * hasSmsDateSentColumn(消费方 DatabaseMessages)、loadMms/getMediaFileSize(同前)、
 * allowMmsAutoRetrieve/MMS_REQUEST_MANUAL_RETRY/parseReceivedSmsMessage/getMessageDate
 * (消费方 LegacyMmsOperationsImpl/SmsReceiver;git grep 逐符号核定,死面总量按"幸存面
 * 为正集"闭合计算)。原体为 1946 行的 PDU 组装/消息发送/会话元数据死簇(消费方
 * MessageData/MessagePartData/BDO/CLID/BugleActionToasts 随 ③ 同亡),连同其依赖的
 * EmailAddress/BugleGservicesKeys/PduPersister/PduParser 面一并退场——无替身,纯删。
 * 幸存函数的 Factory 行(:413/:442/:1243/:1587)改引导装配静态上下文,函数体逐行零漂移。
 */
object MmsUtils {
    private val TAG = LogUtil.BUGLE_TAG

    private val TEST_DATE_SENT_PROJECTION = arrayOf(Sms.DATE_SENT)
    private var sHasSmsDateSentColumn: Boolean? = null

    /**
     * MMS request failed with an error and can be retried manually
     */
    const val MMS_REQUEST_MANUAL_RETRY = 2

    private val MMS_PART_CONTENT_URI = Uri.parse("content://mms/part")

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
                // S13③:Factory 上下文 → 引导装配静态上下文(只换
                // context 来路,探测语义/sHasSmsDateSentColumn 缓存零漂移)。
                val context: Context = BugleStaticContext.get()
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
        // S13③:Factory 上下文 → 引导装配静态上下文(pdu 装载完整性
        // 逐行零漂移)。
        val context: Context = BugleStaticContext.get()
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
     * Get the size of the media file for the given uri
     *
     * @param uri The media file uri
     * @return the size of the media, or 0 if error
     */
    @JvmStatic
    fun getMediaFileSize(uri: Uri?): Long {
        // S13③:Factory 上下文 → 引导装配静态上下文(fd 语义零漂移)。
        val context: Context = BugleStaticContext.get()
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

    // Parse the message body from message PDUs
    private fun replaceFormFeeds(s: String?): String {
        return if (s == null) "" else s.replace('\u000C', '\n')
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
     * @return Whether to auto retrieve MMS
     */
    @JvmStatic
    fun allowMmsAutoRetrieve(subId: Int): Boolean {
        // S13③:Factory 上下文 → 引导装配静态上下文;BuglePrefs
        // accessor 经改缝后的同一实例(BugleApplicationPrefs/BugleSubscriptionPrefs 基类
        // 在岗),偏好/漫游判定逐行零漂移。
        val context: Context = BugleStaticContext.get()
        val resources = context.resources
        val prefs = BuglePrefs.getSubscriptionPrefs(subId)
        val autoRetrieve = prefs.getBoolean(
            resources.getString(com.android.messaging.R.string.auto_retrieve_mms_pref_key),
            resources.getBoolean(com.android.messaging.R.bool.auto_retrieve_mms_pref_default))
        if (autoRetrieve) {
            val autoRetrieveInRoaming = prefs.getBoolean(
                resources.getString(com.android.messaging.R.string.auto_retrieve_mms_when_roaming_pref_key),
                resources.getBoolean(com.android.messaging.R.bool.auto_retrieve_mms_when_roaming_pref_default))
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

}
