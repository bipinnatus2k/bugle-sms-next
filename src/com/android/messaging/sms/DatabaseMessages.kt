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
import android.content.Context
import android.database.Cursor
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Parcel
import android.os.Parcelable
import android.provider.Telephony.Mms
import android.provider.Telephony.Sms
import android.support.v7.mms.pdu.CharacterSets
import android.support.v7.mms.pdu.ContentType
import android.text.TextUtils
import android.util.Log
import android.webkit.MimeTypeMap

import com.android.messaging.util.LogUtil
import com.android.messaging.util.BugleStaticContext
import com.android.messaging.util.MediaMetadataRetrieverWrapper
import com.android.messaging.util.PhoneUtils

import java.io.ByteArrayOutputStream
import java.io.FileNotFoundException
import java.io.IOException
import java.io.UnsupportedEncodingException
import java.nio.charset.StandardCharsets
import java.util.ArrayList

/**
 * Class contains various SMS/MMS database entities from telephony provider
 *
 * S7b L3.3: Java -> Kotlin 忠实搬移(投影索引 sIota 顺序、ISO_8859_1 主题/地址解码链、
 * part 媒体加载与 parcel 顺序逐字节保留;消费方 LegacyMmsOperationsImpl/MmsUtils 同批适配)。
 */
object DatabaseMessages {
    // S13③:MessageData 退场后随本文件在岗消费迁址的协议常量(值逐字保留,0 = SMS /
    // 1 = MMS;原消费 = MmsMessage/SmsMessage 的 getProtocol 覆盖)。
    const val PROTOCOL_SMS = 0
    const val PROTOCOL_MMS = 1

    private val TAG = LogUtil.BUGLE_TAG

    abstract class DatabaseMessage {
        abstract fun getProtocol(): Int
        abstract fun getUri(): String?
        abstract fun getTimestampInMillis(): Long

        override fun equals(other: Any?): Boolean {
            if (other !is DatabaseMessage) {
                return false
            }
            // No need to check timestamp since we only need this when we compare
            // messages at the same timestamp
            return TextUtils.equals(getUri(), other.getUri())
        }

        override fun hashCode(): Int {
            // No need to check timestamp since we only need this when we compare
            // messages at the same timestamp
            return getUri()!!.hashCode()
        }
    }

    /**
     * SMS message
     */
    class SmsMessage private constructor() : DatabaseMessage(), Parcelable {
        var mUri: String? = null
        var mAddress: String? = null
        var mBody: String? = null
        private var mRowId: Long = 0
        var mTimestampInMillis: Long = 0
        var mTimestampSentInMillis: Long = 0
        var mType = 0
        var mThreadId: Long = 0
        var mStatus = 0
        var mRead = false
        var mSeen = false
        var mSubId = 0

        /**
         * Load from a cursor of a query that returns the SMS to import
         */
        private fun load(cursor: Cursor) {
            mRowId = cursor.getLong(INDEX_ID)
            mAddress = cursor.getString(INDEX_ADDRESS)
            mBody = cursor.getString(INDEX_BODY)
            mTimestampInMillis = cursor.getLong(INDEX_DATE)
            // Before ICS, there is no "date_sent" so use copy of "date" value
            mTimestampSentInMillis = cursor.getLong(INDEX_DATE_SENT)
            mType = cursor.getInt(INDEX_TYPE)
            mThreadId = cursor.getLong(INDEX_THREAD_ID)
            mStatus = cursor.getInt(INDEX_STATUS)
            mRead = cursor.getInt(INDEX_READ) != 0
            mSeen = cursor.getInt(INDEX_SEEN) != 0
            mUri = ContentUris.withAppendedId(Sms.CONTENT_URI, mRowId).toString()
            mSubId = PhoneUtils.getDefault().getSubIdFromTelephony(cursor, INDEX_SUB_ID)
        }

        override fun getUri(): String? {
            return mUri
        }

        fun getSubId(): Int {
            return mSubId
        }

        override fun getProtocol(): Int {
            return PROTOCOL_SMS
        }

        override fun getTimestampInMillis(): Long {
            return mTimestampInMillis
        }

        override fun describeContents(): Int {
            return 0
        }

        private constructor(`in`: Parcel) : this() {
            mUri = `in`.readString()
            mRowId = `in`.readLong()
            mTimestampInMillis = `in`.readLong()
            mTimestampSentInMillis = `in`.readLong()
            mType = `in`.readInt()
            mThreadId = `in`.readLong()
            mStatus = `in`.readInt()
            mRead = `in`.readInt() != 0
            mSeen = `in`.readInt() != 0
            mSubId = `in`.readInt()

            // SMS specific
            mAddress = `in`.readString()
            mBody = `in`.readString()
        }

        override fun writeToParcel(out: Parcel, flags: Int) {
            out.writeString(mUri)
            out.writeLong(mRowId)
            out.writeLong(mTimestampInMillis)
            out.writeLong(mTimestampSentInMillis)
            out.writeInt(mType)
            out.writeLong(mThreadId)
            out.writeInt(mStatus)
            out.writeInt(if (mRead) 1 else 0)
            out.writeInt(if (mSeen) 1 else 0)
            out.writeInt(mSubId)

            // SMS specific
            out.writeString(mAddress)
            out.writeString(mBody)
        }

        companion object {
            @JvmField
            val CREATOR: Parcelable.Creator<SmsMessage> = object : Parcelable.Creator<SmsMessage> {
                override fun createFromParcel(`in`: Parcel): SmsMessage {
                    return SmsMessage(`in`)
                }

                override fun newArray(size: Int): Array<SmsMessage?> {
                    return arrayOfNulls(size)
                }
            }

            /**
             * Get a new SmsMessage by loading from the cursor of a query
             * that returns the SMS to import
             */
            @JvmStatic
            fun get(cursor: Cursor): SmsMessage {
                val msg = SmsMessage()
                msg.load(cursor)
                return msg
            }

            @JvmStatic
            fun getProjection(): Array<String> {
                if (sProjection == null) {
                    val projection = arrayOf(
                        Sms._ID,
                        Sms.TYPE,
                        Sms.ADDRESS,
                        Sms.BODY,
                        Sms.DATE,
                        Sms.THREAD_ID,
                        Sms.STATUS,
                        Sms.READ,
                        Sms.SEEN,
                        Sms.DATE_SENT,
                        Sms.SUBSCRIPTION_ID,
                    )
                    if (!MmsUtils.hasSmsDateSentColumn()) {
                        projection[INDEX_DATE_SENT] = Sms.DATE
                    }

                    sProjection = projection
                }

                return sProjection!!
            }

            private var sIota = 0
            val INDEX_ID = sIota++
            val INDEX_TYPE = sIota++
            val INDEX_ADDRESS = sIota++
            val INDEX_BODY = sIota++
            val INDEX_DATE = sIota++
            val INDEX_THREAD_ID = sIota++
            val INDEX_STATUS = sIota++
            val INDEX_READ = sIota++
            val INDEX_SEEN = sIota++
            val INDEX_DATE_SENT = sIota++
            val INDEX_SUB_ID = sIota++

            private var sProjection: Array<String>? = null
        }
    }

    /**
     * MMS message
     */
    class MmsMessage private constructor() : DatabaseMessage(), Parcelable {
        var mUri: String? = null
        var mType = 0
        var mSubject: String? = null
        var mSubjectCharset = 0
        var mTimestampInMillis: Long = 0
        var mSentTimestampInMillis: Long = 0
        var mThreadId: Long = 0
        var mPriority = 0
        var mStatus = 0
        var mRead = false
        var mSeen = false
        var mContentLocation: String? = null
        var mTransactionId: String? = null
        var mMmsMessageType = 0
        var mExpiryInMillis: Long = 0
        var mSubId = 0
        var mSender: String? = null
        var mResponseStatus = 0
        var mRetrieveStatus = 0

        var mParts: MutableList<MmsPart> = ArrayList()
        private var mPartsProcessed = false
        private var mRowId: Long = 0
        private var mSize: Long = 0

        /**
         * Load from a cursor of a query that returns the MMS to import
         */
        fun load(cursor: Cursor) {
            mRowId = cursor.getLong(INDEX_ID)
            mType = cursor.getInt(INDEX_MESSAGE_BOX)
            mSubject = cursor.getString(INDEX_SUBJECT)
            mSubjectCharset = cursor.getInt(INDEX_SUBJECT_CHARSET)
            if (!TextUtils.isEmpty(mSubject)) {
                // PduPersister stores the subject using ISO_8859_1
                // Let's load it using that encoding and convert it back to its original
                // See PduPersister.persist and PduPersister.toIsoString
                // (Refer to bug b/11162476)
                mSubject = getDecodedString(
                    getStringBytes(mSubject!!, CharacterSets.ISO_8859_1), mSubjectCharset)
            }
            mSize = cursor.getLong(INDEX_MESSAGE_SIZE)
            // MMS db times are in seconds
            mTimestampInMillis = cursor.getLong(INDEX_DATE) * 1000
            mSentTimestampInMillis = cursor.getLong(INDEX_DATE_SENT) * 1000
            mThreadId = cursor.getLong(INDEX_THREAD_ID)
            mPriority = cursor.getInt(INDEX_PRIORITY)
            mStatus = cursor.getInt(INDEX_STATUS)
            mRead = cursor.getInt(INDEX_READ) != 0
            mSeen = cursor.getInt(INDEX_SEEN) != 0
            mContentLocation = cursor.getString(INDEX_CONTENT_LOCATION)
            mTransactionId = cursor.getString(INDEX_TRANSACTION_ID)
            mMmsMessageType = cursor.getInt(INDEX_MESSAGE_TYPE)
            mExpiryInMillis = cursor.getLong(INDEX_EXPIRY) * 1000
            mResponseStatus = cursor.getInt(INDEX_RESPONSE_STATUS)
            mRetrieveStatus = cursor.getInt(INDEX_RETRIEVE_STATUS)
            // Clear all parts in case we reuse this object
            mParts.clear()
            mPartsProcessed = false
            mUri = ContentUris.withAppendedId(Mms.CONTENT_URI, mRowId).toString()
            mSubId = PhoneUtils.getDefault().getSubIdFromTelephony(cursor, INDEX_SUB_ID)
        }

        /**
         * Add a loaded MMS part
         */
        fun addPart(part: MmsPart) {
            mParts.add(part)
        }

        fun getParts(): List<MmsPart> {
            return mParts
        }

        fun getSize(): Long {
            if (!mPartsProcessed) {
                processParts()
            }
            return mSize
        }

        /**
         * Process loaded MMS parts to obtain the combined text, the combined attachment url,
         * the combined content type and the combined size.
         */
        private fun processParts() {
            if (mPartsProcessed) {
                return
            }
            mPartsProcessed = true
            // Remember the width and height of the first media part
            // These are needed when building attachment list
            var sizeOfParts = 0L
            for (part in mParts) {
                sizeOfParts += part.mSize
            }
            if (mSize <= 0) {
                mSize = (if (mSubject != null) mSubject!!.toByteArray().size.toLong() else 0L)
                mSize += sizeOfParts
            }
        }

        override fun getUri(): String? {
            return mUri
        }

        fun getId(): Long {
            return mRowId
        }

        fun getSubId(): Int {
            return mSubId
        }

        override fun getProtocol(): Int {
            return PROTOCOL_MMS
        }

        override fun getTimestampInMillis(): Long {
            return mTimestampInMillis
        }

        override fun describeContents(): Int {
            return 0
        }

        fun setSender(sender: String?) {
            mSender = sender
        }

        private constructor(`in`: Parcel) : this() {
            mUri = `in`.readString()
            mRowId = `in`.readLong()
            mTimestampInMillis = `in`.readLong()
            mSentTimestampInMillis = `in`.readLong()
            mType = `in`.readInt()
            mThreadId = `in`.readLong()
            mStatus = `in`.readInt()
            mRead = `in`.readInt() != 0
            mSeen = `in`.readInt() != 0
            mSubId = `in`.readInt()

            // MMS specific
            mSubject = `in`.readString()
            mContentLocation = `in`.readString()
            mTransactionId = `in`.readString()
            mSender = `in`.readString()

            mSize = `in`.readLong()
            mExpiryInMillis = `in`.readLong()

            mSubjectCharset = `in`.readInt()
            mPriority = `in`.readInt()
            mMmsMessageType = `in`.readInt()
            mResponseStatus = `in`.readInt()
            mRetrieveStatus = `in`.readInt()

            val nParts = `in`.readInt()
            mParts = ArrayList()
            mPartsProcessed = false
            for (i in 0 until nParts) {
                mParts.add(`in`.readParcelable(javaClass.classLoader)!!)
            }
        }

        override fun writeToParcel(out: Parcel, flags: Int) {
            out.writeString(mUri)
            out.writeLong(mRowId)
            out.writeLong(mTimestampInMillis)
            out.writeLong(mSentTimestampInMillis)
            out.writeInt(mType)
            out.writeLong(mThreadId)
            out.writeInt(mStatus)
            out.writeInt(if (mRead) 1 else 0)
            out.writeInt(if (mSeen) 1 else 0)
            out.writeInt(mSubId)

            out.writeString(mSubject)
            out.writeString(mContentLocation)
            out.writeString(mTransactionId)
            out.writeString(mSender)

            out.writeLong(mSize)
            out.writeLong(mExpiryInMillis)

            out.writeInt(mSubjectCharset)
            out.writeInt(mPriority)
            out.writeInt(mMmsMessageType)
            out.writeInt(mResponseStatus)
            out.writeInt(mRetrieveStatus)

            out.writeInt(mParts.size)
            for (part in mParts) {
                out.writeParcelable(part, 0)
            }
        }

        companion object {
            @JvmField
            val CREATOR: Parcelable.Creator<MmsMessage> = object : Parcelable.Creator<MmsMessage> {
                override fun createFromParcel(`in`: Parcel): MmsMessage {
                    return MmsMessage(`in`)
                }

                override fun newArray(size: Int): Array<MmsMessage?> {
                    return arrayOfNulls(size)
                }
            }

            /**
             * Get a new MmsMessage by loading from the cursor of a query
             * that returns the MMS to import
             */
            @JvmStatic
            fun get(cursor: Cursor): MmsMessage {
                val msg = MmsMessage()
                msg.load(cursor)
                return msg
            }

            @JvmStatic
            fun getProjection(): Array<String> {
                if (sProjection == null) {
                    sProjection = arrayOf(
                        Mms._ID,
                        Mms.MESSAGE_BOX,
                        Mms.SUBJECT,
                        Mms.SUBJECT_CHARSET,
                        Mms.MESSAGE_SIZE,
                        Mms.DATE,
                        Mms.DATE_SENT,
                        Mms.THREAD_ID,
                        Mms.PRIORITY,
                        Mms.STATUS,
                        Mms.READ,
                        Mms.SEEN,
                        Mms.CONTENT_LOCATION,
                        Mms.TRANSACTION_ID,
                        Mms.MESSAGE_TYPE,
                        Mms.EXPIRY,
                        Mms.RESPONSE_STATUS,
                        Mms.RETRIEVE_STATUS,
                        Mms.SUBSCRIPTION_ID,
                    )
                }

                return sProjection!!
            }

            private var sIota = 0
            val INDEX_ID = sIota++
            val INDEX_MESSAGE_BOX = sIota++
            val INDEX_SUBJECT = sIota++
            val INDEX_SUBJECT_CHARSET = sIota++
            val INDEX_MESSAGE_SIZE = sIota++
            val INDEX_DATE = sIota++
            val INDEX_DATE_SENT = sIota++
            val INDEX_THREAD_ID = sIota++
            val INDEX_PRIORITY = sIota++
            val INDEX_STATUS = sIota++
            val INDEX_READ = sIota++
            val INDEX_SEEN = sIota++
            val INDEX_CONTENT_LOCATION = sIota++
            val INDEX_TRANSACTION_ID = sIota++
            val INDEX_MESSAGE_TYPE = sIota++
            val INDEX_EXPIRY = sIota++
            val INDEX_RESPONSE_STATUS = sIota++
            val INDEX_RETRIEVE_STATUS = sIota++
            val INDEX_SUB_ID = sIota++

            private var sProjection: Array<String>? = null
        }
    }

    /**
     * Part of an MMS message
     */
    class MmsPart private constructor() : Parcelable {
        var mUri: String? = null
        var mRowId: Long = 0
        var mMessageId: Long = 0
        var mContentType: String? = null
        var mText: String? = null
        var mCharset = 0
        var mSize: Long = 0
        private var mWidth = 0
        private var mHeight = 0

        /**
         * Load from a cursor of a query that returns the MMS part to import
         */
        fun load(cursor: Cursor, loadMedia: Boolean) {
            mRowId = cursor.getLong(INDEX_ID)
            mMessageId = cursor.getLong(INDEX_MSG_ID)
            mContentType = cursor.getString(INDEX_CONTENT_TYPE)
            mText = cursor.getString(INDEX_TEXT)
            mCharset = cursor.getInt(INDEX_CHARSET)
            mWidth = 0
            mHeight = 0
            mSize = 0
            if (isMedia()) {
                // For importing we don't load media since performance is critical
                // For loading when we receive mms, we do load media to get enough
                // information of the media file
                if (loadMedia) {
                    if (ContentType.isImageType(mContentType)) {
                        loadImage()
                    } else if (ContentType.isVideoType(mContentType)) {
                        loadVideo()
                    } // No need to load audio for parsing
                    mSize = MmsUtils.getMediaFileSize(getDataUri())
                }
            } else {
                // Load text if not media type
                loadText()
            }
            mUri = Uri.withAppendedPath(Mms.CONTENT_URI, cursor.getString(INDEX_ID)).toString()
        }

        /**
         * Get content type from file extension
         */
        private fun extractContentType(context: Context?, uri: Uri): String? {
            val path = uri.path
            val mimeTypeMap = MimeTypeMap.getSingleton()
            var extension = MimeTypeMap.getFileExtensionFromUrl(path)
            if (TextUtils.isEmpty(extension)) {
                // getMimeTypeFromExtension() doesn't handle spaces in filenames nor can it handle
                // urlEncoded strings. Let's try one last time at finding the extension.
                val dotPos = path!!.lastIndexOf('.')
                if (0 <= dotPos) {
                    extension = path.substring(dotPos + 1)
                }
            }
            return mimeTypeMap.getMimeTypeFromExtension(extension)
        }

        /**
         * Get text of a text part
         */
        private fun loadText() {
            var data: ByteArray? = null
            if (isEmbeddedTextType()) {
                // Embedded text, get from the "text" column
                if (!TextUtils.isEmpty(mText)) {
                    data = getStringBytes(mText!!, mCharset)
                }
            } else {
                // Not embedded, load from disk
                val resolver =
                    BugleStaticContext.get().contentResolver
                val uri = getDataUri()
                var `is`: java.io.InputStream? = null
                val baos = ByteArrayOutputStream()
                try {
                    `is` = resolver.openInputStream(uri)
                    val buffer = ByteArray(256)
                    var len = `is`!!.read(buffer)
                    while (len >= 0) {
                        baos.write(buffer, 0, len)
                        len = `is`.read(buffer)
                    }
                } catch (e: IOException) {
                    LogUtil.e(TAG,
                        "DatabaseMessages.MmsPart: loading text from file failed: " + e, e)
                } finally {
                    if (`is` != null) {
                        try {
                            `is`.close()
                        } catch (e: IOException) {
                            LogUtil.e(TAG, "DatabaseMessages.MmsPart: close file failed: " + e, e)
                        }
                    }
                }
                data = baos.toByteArray()
            }
            if (data != null && data.size > 0) {
                mSize = data.size.toLong()
                mText = getDecodedString(data, mCharset)
            }
        }

        /**
         * Load image file of an image part and parse the dimensions and type
         */
        private fun loadImage() {
            val context: Context = BugleStaticContext.get()
            val resolver = context.contentResolver
            val uri = getDataUri()
            // We have to get the width and height of the image -- they're needed when adding
            // an attachment in bugle.
            var `is`: java.io.InputStream? = null
            try {
                `is` = resolver.openInputStream(uri)
                val opt = BitmapFactory.Options()
                opt.inJustDecodeBounds = true
                BitmapFactory.decodeStream(`is`, null, opt)
                mContentType = opt.outMimeType
                mWidth = opt.outWidth
                mHeight = opt.outHeight
                if (TextUtils.isEmpty(mContentType)) {
                    // BitmapFactory couldn't figure out the image type. That's got to be a bad
                    // sign, but see if we can figure it out from the file extension.
                    mContentType = extractContentType(context, uri)
                }
            } catch (e: FileNotFoundException) {
                LogUtil.e(TAG, "DatabaseMessages.MmsPart.loadImage: file not found", e)
            } finally {
                if (`is` != null) {
                    try {
                        `is`.close()
                    } catch (e: IOException) {
                        Log.e(TAG, "IOException caught while closing stream", e)
                    }
                }
            }
        }

        /**
         * Load video file of a video part and parse the dimensions and type
         */
        private fun loadVideo() {
            val uri = getDataUri()
            val retriever = MediaMetadataRetrieverWrapper()
            try {
                retriever.setDataSource(uri)
                // FLAG: This inadvertently fixes a problem with phone receiving audio
                // messages on some carrier. We should handle this in a less accidental way so that
                // we don't break it again. (The carrier changes the content type in the wrapper
                // in-transit from audio/mp4 to video/3gpp without changing the data)
                // Also note: There is a bug in some OEM device where mmr returns
                // video/ffmpeg for image files.  That shouldn't happen here but be aware.
                mContentType = retriever.extractMetadata(
                    MediaMetadataRetriever.METADATA_KEY_MIMETYPE)
                val bitmap: Bitmap? = retriever.getFrameAtTime(-1)
                if (bitmap != null) {
                    mWidth = bitmap.getWidth()
                    mHeight = bitmap.getHeight()
                } else {
                    // Get here if it's not actually video (see above)
                    LogUtil.i(LogUtil.BUGLE_TAG, "loadVideo: Got null bitmap from " + uri)
                }
            } catch (e: IOException) {
                LogUtil.i(LogUtil.BUGLE_TAG, "Error extracting metadata from " + uri, e)
            } finally {
                retriever.release()
            }
        }

        /**
         * @return If the type is a text type that stores text embedded (i.e. in db table)
         */
        private fun isEmbeddedTextType(): Boolean {
            return ContentType.TEXT_PLAIN == mContentType ||
                ContentType.APP_SMIL == mContentType ||
                ContentType.TEXT_HTML == mContentType
        }

        fun isText(): Boolean {
            return (ContentType.TEXT_PLAIN == mContentType ||
                ContentType.TEXT_HTML == mContentType ||
                ContentType.APP_WAP_XHTML == mContentType)
        }

        fun isMedia(): Boolean {
            return (ContentType.isImageType(mContentType) ||
                ContentType.isVideoType(mContentType) ||
                ContentType.isAudioType(mContentType) ||
                ContentType.isVCardType(mContentType))
        }

        fun isImage(): Boolean {
            return ContentType.isImageType(mContentType)
        }

        fun getDataUri(): Uri {
            return Uri.parse("content://mms/part/" + mRowId)
        }

        override fun describeContents(): Int {
            return 0
        }

        private constructor(`in`: Parcel) : this() {
            mUri = `in`.readString()
            mRowId = `in`.readLong()
            mMessageId = `in`.readLong()
            mContentType = `in`.readString()
            mText = `in`.readString()
            mCharset = `in`.readInt()
            mWidth = `in`.readInt()
            mHeight = `in`.readInt()
            mSize = `in`.readLong()
        }

        override fun writeToParcel(out: Parcel, flags: Int) {
            out.writeString(mUri)
            out.writeLong(mRowId)
            out.writeLong(mMessageId)
            out.writeString(mContentType)
            out.writeString(mText)
            out.writeInt(mCharset)
            out.writeInt(mWidth)
            out.writeInt(mHeight)
            out.writeLong(mSize)
        }

        companion object {
            @JvmField
            val PROJECTION = arrayOf(
                Mms.Part._ID,
                Mms.Part.MSG_ID,
                Mms.Part.CHARSET,
                Mms.Part.CONTENT_TYPE,
                Mms.Part.TEXT,
            )

            @JvmField
            val CREATOR: Parcelable.Creator<MmsPart> = object : Parcelable.Creator<MmsPart> {
                override fun createFromParcel(`in`: Parcel): MmsPart {
                    return MmsPart(`in`)
                }

                override fun newArray(size: Int): Array<MmsPart?> {
                    return arrayOfNulls(size)
                }
            }

            /**
             * Get an instance of the MMS part from the part table cursor
             *
             * @param loadMedia Whether to load the media file of the part
             */
            @JvmStatic
            fun get(cursor: Cursor, loadMedia: Boolean): MmsPart {
                val part = MmsPart()
                part.load(cursor, loadMedia)
                return part
            }

            private var sIota = 0
            val INDEX_ID = sIota++
            val INDEX_MSG_ID = sIota++
            val INDEX_CHARSET = sIota++
            val INDEX_CONTENT_TYPE = sIota++
            val INDEX_TEXT = sIota++
        }
    }

    /**
     * This class provides the same DatabaseMessage interface over a local SMS db message
     */
    class LocalDatabaseMessage internal constructor(
        localId: Long, protocol: Int, uri: String?,
        timestamp: Long, conversationId: String?,
    ) : DatabaseMessage(), Parcelable {
        var mProtocol: Int = protocol
            private set
        var mUri: String? = uri
            private set
        var mTimestamp: Long = timestamp
            private set
        var mLocalId: Long = localId
            private set
        var mConversationId: String? = conversationId
            private set

        override fun getProtocol(): Int {
            return mProtocol
        }

        override fun getTimestampInMillis(): Long {
            return mTimestamp
        }

        override fun getUri(): String? {
            return mUri
        }

        fun getLocalId(): Long {
            return mLocalId
        }

        fun getConversationId(): String? {
            return mConversationId
        }

        override fun describeContents(): Int {
            return 0
        }

        // 原 val 字段为构造参数,parcel 路径以 init 重绑(读取顺序逐字节保留)
        private constructor(`in`: Parcel) : this(0, 0, null, 0, null) {
            mUri = `in`.readString()
            mConversationId = `in`.readString()
            mLocalId = `in`.readLong()
            mTimestamp = `in`.readLong()
            mProtocol = `in`.readInt()
        }

        override fun writeToParcel(out: Parcel, flags: Int) {
            out.writeString(mUri)
            out.writeString(mConversationId)
            out.writeLong(mLocalId)
            out.writeLong(mTimestamp)
            out.writeInt(mProtocol)
        }

        companion object {
            @JvmField
            val CREATOR: Parcelable.Creator<LocalDatabaseMessage> =
                object : Parcelable.Creator<LocalDatabaseMessage> {
                    override fun createFromParcel(`in`: Parcel): LocalDatabaseMessage {
                        return LocalDatabaseMessage(`in`)
                    }

                    override fun newArray(size: Int): Array<LocalDatabaseMessage?> {
                        return arrayOfNulls(size)
                    }
                }
        }
    }

    /**
     * Address for MMS message
     */
    object MmsAddr {
        @JvmField
        val PROJECTION = arrayOf(
            Mms.Addr.ADDRESS,
            Mms.Addr.CHARSET,
        )

        @JvmStatic
        fun get(cursor: Cursor): String? {
            val charset = cursor.getInt(INDEX_CHARSET)
            // PduPersister stores the addresses using ISO_8859_1
            // Let's load it using that encoding and convert it back to its original
            // See PduPersister.persistAddress
            return getDecodedString(
                getStringBytes(cursor.getString(INDEX_ADDRESS), CharacterSets.ISO_8859_1),
                charset)
        }

        private var sIota = 0
        val INDEX_ADDRESS = sIota++
        val INDEX_CHARSET = sIota++
    }

    /**
     * Decoded string by character set
     */
    @JvmStatic
    fun getDecodedString(data: ByteArray, charset: Int): String {
        return if (CharacterSets.ANY_CHARSET == charset) {
            String(data) // system default encoding.
        } else {
            try {
                val name = CharacterSets.getMimeName(charset)
                // 原 String(ByteArray, String charsetName) 抛 UnsupportedEncodingException;
                // Charset.forName 对非法名抛 IllegalArgumentException 家族——归并捕获(失败路径
                // 理论不可达:getMimeName 仅返回内置名),行为面=回退 ISO_8859_1 不变。
                try {
                    String(data, java.nio.charset.Charset.forName(name))
                } catch (e: IllegalArgumentException) {
                    throw UnsupportedEncodingException(name)
                }
            } catch (e: UnsupportedEncodingException) {
                String(data, StandardCharsets.ISO_8859_1)
            }
        }
    }

    /**
     * Unpack a given String into a byte[].
     */
    @JvmStatic
    fun getStringBytes(data: String, charset: Int): ByteArray {
        return if (CharacterSets.ANY_CHARSET == charset) {
            data.toByteArray()
        } else {
            try {
                val name = CharacterSets.getMimeName(charset)
                // 同 getDecodedString:getMimeName 内置名恒法,IllegalArgumentException 归并
                try {
                    data.toByteArray(java.nio.charset.Charset.forName(name))
                } catch (e: IllegalArgumentException) {
                    throw UnsupportedEncodingException(name)
                }
            } catch (e: UnsupportedEncodingException) {
                data.toByteArray()
            }
        }
    }
}
