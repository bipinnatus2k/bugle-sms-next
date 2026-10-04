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

import android.content.ContentValues
import android.database.Cursor
import android.database.sqlite.SQLiteStatement
import android.graphics.Rect
import android.net.Uri
import android.os.Parcel
import android.os.Parcelable
import android.support.v7.mms.pdu.ContentType
import android.text.TextUtils

import com.android.messaging.Factory
import com.android.messaging.datamodel.DatabaseHelper
import com.android.messaging.datamodel.DatabaseHelper.PartColumns
import com.android.messaging.datamodel.DatabaseWrapper
import com.android.messaging.datamodel.MediaScratchFileProvider
import com.android.messaging.datamodel.media.ImageRequest
import com.android.messaging.sms.MmsUtils
import com.android.messaging.util.Assert
import com.android.messaging.util.Assert.DoesNotRunOnMainThread
import com.android.messaging.util.GifTranscoder
import com.android.messaging.util.ImageUtils
import com.android.messaging.util.LogUtil
import com.android.messaging.util.UriUtil

import java.util.Arrays
import java.util.concurrent.Executors

/**
 * Represents a single message part. Messages consist of one or more parts which may contain
 * either text or media.
 *
 * S7b L3.3: Java -> Kotlin 忠实搬移。sProjection/INSERT_MESSAGE_PART_SQL 逐字节保留;
 * 字段可变形态与 parcel 序列化顺序逐字节保留;equals 的 null/equals 语义按 Java 原样。
 */
open class MessagePartData : Parcelable {
    private var mPartId: String? = null
    private var mMessageId: String? = null
    private var mText: String? = null
    private var mContentUri: Uri? = null
    private var mContentType: String? = null
    private var mWidth = 0
    private var mHeight = 0

    // This kind of part can only be attached once and with no other attachment
    private var mSinglePartOnly = false

    /** Transient data: true if destroy was already called */
    private var mDestroyed = false

    /**
     * Create an "empty" message part
     */
    protected constructor() {
        init(null, null, null, null, UNSPECIFIED_SIZE, UNSPECIFIED_SIZE,
            false /*singlePartOnly*/)
    }

    /**
     * Create a populated text message part
     */
    protected constructor(messageText: String?) {
        init(null, messageText, ContentType.TEXT_PLAIN, null, UNSPECIFIED_SIZE, UNSPECIFIED_SIZE,
            false /*singlePartOnly*/)
    }

    /**
     * Create a populated attachment message part
     */
    protected constructor(contentType: String?, contentUri: Uri?, width: Int, height: Int) {
        init(null, null, contentType, contentUri, width, height, false /*singlePartOnly*/)
    }

    /**
     * Create a populated attachment message part, with additional caption text
     */
    protected constructor(messageText: String?, contentType: String?, contentUri: Uri?,
        width: Int, height: Int) {
        init(null, messageText, contentType, contentUri, width, height, false /*singlePartOnly*/)
    }

    /**
     * Create a populated attachment message part, with additional caption text, single part only
     */
    protected constructor(messageText: String?, contentType: String?, contentUri: Uri?,
        width: Int, height: Int, singlePartOnly: Boolean) {
        init(null, messageText, contentType, contentUri, width, height, singlePartOnly)
    }

    /**
     * Create a populated message part
     */
    private constructor(messageId: String?, messageText: String?, contentType: String?,
        contentUri: Uri?, width: Int, height: Int, singlePartOnly: Boolean) {
        init(messageId, messageText, contentType, contentUri, width, height, singlePartOnly)
    }

    private fun init(messageId: String?, messageText: String?, contentType: String?,
        contentUri: Uri?, width: Int, height: Int, singlePartOnly: Boolean) {
        mMessageId = messageId
        mText = messageText
        mContentType = contentType
        mContentUri = contentUri
        mWidth = width
        mHeight = height
        mSinglePartOnly = singlePartOnly
    }

    protected constructor(`in`: Parcel) {
        mMessageId = `in`.readString()
        mText = `in`.readString()
        mContentUri = UriUtil.uriFromString(`in`.readString())
        mContentType = `in`.readString()
        mWidth = `in`.readInt()
        mHeight = `in`.readInt()
    }

    /**
     * Updates the part id.
     * Can be used to reset the partId just prior to persisting (which will assign a new partId)
     *  or can be called on a part that does not yet have a valid part id to set it.
     */
    fun updatePartId(partId: String?) {
        Assert.isTrue(TextUtils.isEmpty(partId) || TextUtils.isEmpty(mPartId))
        mPartId = partId
    }

    /**
     * Updates the messageId for the part.
     * Can be used to reset the messageId prior to persisting (which will assign a new messageId)
     *  or can be called on a part that does not yet have a valid messageId to set it.
     */
    fun updateMessageId(messageId: String?) {
        Assert.isTrue(TextUtils.isEmpty(messageId) || TextUtils.isEmpty(mMessageId))
        mMessageId = messageId
    }

    protected fun bind(cursor: Cursor) {
        mPartId = cursor.getString(INDEX_ID)
        mMessageId = cursor.getString(INDEX_MESSAGE_ID)
        mText = cursor.getString(INDEX_TEXT)
        mContentUri = UriUtil.uriFromString(cursor.getString(INDEX_CONTENT_URI))
        mContentType = cursor.getString(INDEX_CONTENT_TYPE)
        mWidth = cursor.getInt(INDEX_WIDTH)
        mHeight = cursor.getInt(INDEX_HEIGHT)
    }

    fun populate(values: ContentValues) {
        // Must have a valid messageId on a part
        Assert.isTrue(!TextUtils.isEmpty(mMessageId))
        values.put(PartColumns.MESSAGE_ID, mMessageId)
        values.put(PartColumns.TEXT, mText)
        values.put(PartColumns.CONTENT_URI, UriUtil.stringFromUri(mContentUri))
        values.put(PartColumns.CONTENT_TYPE, mContentType)
        if (mWidth != UNSPECIFIED_SIZE) {
            values.put(PartColumns.WIDTH, mWidth)
        }
        if (mHeight != UNSPECIFIED_SIZE) {
            values.put(PartColumns.HEIGHT, mHeight)
        }
    }

    /**
     * Note this is not thread safe so callers need to make sure they own the wrapper + statements
     * while they call this and use the returned value.
     */
    fun getInsertStatement(db: DatabaseWrapper, conversationId: String?): SQLiteStatement {
        val insert = db.getStatementInTransaction(
            DatabaseWrapper.INDEX_INSERT_MESSAGE_PART, INSERT_MESSAGE_PART_SQL)
        insert.clearBindings()
        insert.bindString(INDEX_MESSAGE_ID, mMessageId)
        if (mText != null) {
            insert.bindString(INDEX_TEXT, mText)
        }
        if (mContentUri != null) {
            insert.bindString(INDEX_CONTENT_URI, mContentUri.toString())
        }
        if (mContentType != null) {
            insert.bindString(INDEX_CONTENT_TYPE, mContentType)
        }
        insert.bindLong(INDEX_WIDTH, mWidth.toLong())
        insert.bindLong(INDEX_HEIGHT, mHeight.toLong())
        insert.bindString(INDEX_CONVERSATION_ID, conversationId)
        return insert
    }

    fun getPartId(): String? {
        return mPartId
    }

    fun getMessageId(): String? {
        return mMessageId
    }

    fun getText(): String? {
        return mText
    }

    fun getContentUri(): Uri? {
        return mContentUri
    }

    fun isAttachment(): Boolean {
        return mContentUri != null
    }

    fun isText(): Boolean {
        return ContentType.isTextType(mContentType)
    }

    fun isImage(): Boolean {
        return ContentType.isImageType(mContentType)
    }

    fun isMedia(): Boolean {
        return ContentType.isMediaType(mContentType)
    }

    fun isVCard(): Boolean {
        return ContentType.isVCardType(mContentType)
    }

    fun isAudio(): Boolean {
        return ContentType.isAudioType(mContentType)
    }

    fun isVideo(): Boolean {
        return ContentType.isVideoType(mContentType)
    }

    fun getContentType(): String? {
        return mContentType
    }

    fun getWidth(): Int {
        return mWidth
    }

    fun getHeight(): Int {
        return mHeight
    }

    /**
    *
    * @return true if this part can only exist by itself, with no other attachments
    */
    fun getSinglePartOnly(): Boolean {
        return mSinglePartOnly
    }

    override fun describeContents(): Int {
        return 0
    }

    override fun writeToParcel(dest: Parcel, flags: Int) {
        Assert.isTrue(!mDestroyed)
        dest.writeString(mMessageId)
        dest.writeString(mText)
        dest.writeString(UriUtil.stringFromUri(mContentUri))
        dest.writeString(mContentType)
        dest.writeInt(mWidth)
        dest.writeInt(mHeight)
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) {
            return true
        }

        if (other !is MessagePartData) {
            return false
        }

        val lhs = other
        return mWidth == lhs.mWidth && mHeight == lhs.mHeight &&
                TextUtils.equals(mMessageId, lhs.mMessageId) &&
                TextUtils.equals(mText, lhs.mText) &&
                TextUtils.equals(mContentType, lhs.mContentType) &&
                mContentUri == lhs.mContentUri
    }

    override fun hashCode(): Int {
        var result = 17
        result = 31 * result + mWidth
        result = 31 * result + mHeight
        result = 31 * result + (mMessageId?.hashCode() ?: 0)
        result = 31 * result + (mText?.hashCode() ?: 0)
        result = 31 * result + (mContentType?.hashCode() ?: 0)
        result = 31 * result + (mContentUri?.hashCode() ?: 0)
        return result
    }

    protected fun shouldDestroy(): Uri? {
        // We should never double-destroy.
        Assert.isTrue(!mDestroyed)
        mDestroyed = true
        var contentUri = mContentUri
        mContentUri = null
        mContentType = null
        // Only destroy the image if it's staged in our scratch space.
        if (!MediaScratchFileProvider.isMediaScratchSpaceUri(contentUri)) {
            contentUri = null
        }
        return contentUri
    }

    /**
     * If application owns content associated with this part delete it (on background thread)
     */
    fun destroyAsync() {
        val contentUri = shouldDestroy()
        if (contentUri != null) {
            Executors.newSingleThreadExecutor().execute {
                Factory.get().applicationContext.contentResolver.delete(
                    contentUri, null, null)
            }
        }
    }

    /**
     * If application owns content associated with this part delete it
     */
    fun destroySync() {
        val contentUri = shouldDestroy()
        if (contentUri != null) {
            Factory.get().applicationContext.contentResolver.delete(
                contentUri, null, null)
        }
    }

    /**
     * If this is an image part, decode the image header into the in-memory size.
     * S7b L3a: 旧 saveToStorage 分支(UpdateMessagePartSizeAction.updateSize)删除——两个调用方
     * 均恒传 false,现代 Coil 链不写回 parts 表尺寸(登记行为差异,MmsReceiveFinalizer 注释同源)。
     * 注:本方法内的 mWidth/mHeight 内存写回在岗(GIF 转码估算的输入),保留。
     */
    private fun decodeImageSizeIfImage() {
        if (isImage()) {
            val imageSize: Rect = ImageUtils.decodeImageBounds(
                Factory.get().applicationContext, mContentUri!!)
            if (imageSize.width() != ImageRequest.UNSPECIFIED_SIZE &&
                imageSize.height() != ImageRequest.UNSPECIFIED_SIZE
            ) {
                mWidth = imageSize.width()
                mHeight = imageSize.height()
            }
        }
    }

    /**
     * Computes the minimum size that this MessagePartData could be compressed/downsampled/encoded
     * before sending to meet the maximum message size imposed by the carriers. This is used to
     * determine right before sending a message whether a message could possibly be sent. If not
     * then the user is given a chance to unselect some/all of the attachments.
     *
     * TODO: computing the minimum size could be expensive. Should we cache the
     * computed value in db to be retrieved later?
     *
     * @return the carrier-independent minimum size, in bytes.
     */
    @DoesNotRunOnMainThread
    fun getMinimumSizeInBytesForSending(): Long {
        Assert.isNotMainThread()
        if (!isAttachment()) {
            // No limit is imposed on non-attachment part (i.e. plain text), so treat it as zero.
            return NO_MINIMUM_SIZE
        } else if (isImage()) {
            // GIFs are resized by the native transcoder (exposed by GifTranscoder).
            if (ImageUtils.isGif(mContentType, mContentUri!!)) {
                val originalImageSize = UriUtil.getContentSize(mContentUri!!)
                // Wish we could save the size here, but we don't have a part id yet
                decodeImageSizeIfImage()
                return if (GifTranscoder.canBeTranscoded(mWidth, mHeight)) {
                    GifTranscoder.estimateFileSizeAfterTranscode(originalImageSize)
                } else {
                    originalImageSize
                }
            }
            // Other images should be arbitrarily resized by ImageResizer before sending.
            return MmsUtils.MIN_IMAGE_BYTE_SIZE.toLong()
        } else if (isMedia()) {
            // We can't compress attachments except images.
            return UriUtil.getContentSize(mContentUri!!)
        } else {
            // This is some unknown media type that we don't know how to handle. Log an error
            // and try sending it anyway.
            LogUtil.e(LogUtil.BUGLE_DATAMODEL_TAG, "Unknown attachment type " + getContentType())
            return NO_MINIMUM_SIZE
        }
    }

    override fun toString(): String {
        return if (isText()) {
            // Java 期 sanitizePII 可返回 null 且 toString 返回 null(串接处显 "null");
            // Kotlin toString 非空返回,以同值 "null" 兜底。
            LogUtil.sanitizePII(getText()) ?: "null"
        } else {
            getContentType() + " (" + getContentUri() + ")"
        }
    }

    /**
     *
     * @return true if this part can only exist by itself, with no other attachments
     */
    fun isSinglePartOnly(): Boolean {
        return mSinglePartOnly
    }

    fun setSinglePartOnly(isSinglePartOnly: Boolean) {
        mSinglePartOnly = isSinglePartOnly
    }

    companion object {
        const val UNSPECIFIED_SIZE = -1

        @JvmField
        val ACCEPTABLE_GALLERY_MEDIA_TYPES = arrayOf(
            // Acceptable image types
            ContentType.IMAGE_JPEG, ContentType.IMAGE_JPG, ContentType.IMAGE_PNG,
            ContentType.IMAGE_GIF, ContentType.IMAGE_WBMP, ContentType.IMAGE_X_MS_BMP,
            // Acceptable video types
            ContentType.VIDEO_3GP, ContentType.VIDEO_3GPP, ContentType.VIDEO_3G2,
            ContentType.VIDEO_H263, ContentType.VIDEO_M4V, ContentType.VIDEO_MP4,
            ContentType.VIDEO_MPEG, ContentType.VIDEO_MPEG4, ContentType.VIDEO_WEBM,
            // Acceptable audio types
            ContentType.AUDIO_MP3, ContentType.AUDIO_MP4, ContentType.AUDIO_MIDI,
            ContentType.AUDIO_MID, ContentType.AUDIO_AMR, ContentType.AUDIO_X_WAV,
            ContentType.AUDIO_AAC, ContentType.AUDIO_X_MIDI, ContentType.AUDIO_X_MID,
            ContentType.AUDIO_X_MP3
        )

        private val sProjection = arrayOf(
            PartColumns._ID,
            PartColumns.MESSAGE_ID,
            PartColumns.TEXT,
            PartColumns.CONTENT_URI,
            PartColumns.CONTENT_TYPE,
            PartColumns.WIDTH,
            PartColumns.HEIGHT,
        )

        private const val INDEX_ID = 0
        private const val INDEX_MESSAGE_ID = 1
        private const val INDEX_TEXT = 2
        private const val INDEX_CONTENT_URI = 3
        private const val INDEX_CONTENT_TYPE = 4
        private const val INDEX_WIDTH = 5
        private const val INDEX_HEIGHT = 6

        // This isn't part of the projection
        private const val INDEX_CONVERSATION_ID = 7

        // SQL statement to insert a "complete" message part row (columns based on projection above).
        private val INSERT_MESSAGE_PART_SQL =
            "INSERT INTO " + DatabaseHelper.PARTS_TABLE + " ( " +
                    TextUtils.join(",", Arrays.copyOfRange(sProjection, 1, INDEX_CONVERSATION_ID)) +
                    ", " + PartColumns.CONVERSATION_ID +
                    ") VALUES (?, ?, ?, ?, ?, ?, ?)"

        // Used for stuff that's ignored or arbitrarily compressed.
        private const val NO_MINIMUM_SIZE: Long = 0

        /**
         * Create a "text" message part
         */
        @JvmStatic
        fun createTextMessagePart(messageText: String?): MessagePartData {
            return MessagePartData(messageText)
        }

        /**
         * Create a "media" message part
         */
        @JvmStatic
        fun createMediaMessagePart(contentType: String?, contentUri: Uri?,
            width: Int, height: Int): MessagePartData {
            return MessagePartData(contentType, contentUri, width, height)
        }

        /**
         * Create a "media" message part with caption
         */
        @JvmStatic
        fun createMediaMessagePart(caption: String?, contentType: String?, contentUri: Uri?,
            width: Int, height: Int): MessagePartData {
            return MessagePartData(null, caption, contentType, contentUri, width, height,
                false /*singlePartOnly*/
            )
        }

        /**
         * Create an empty "text" message part
         */
        @JvmStatic
        fun createEmptyMessagePart(): MessagePartData {
            return MessagePartData("")
        }

        /**
         * Creates a new message part reading from the cursor
         */
        @JvmStatic
        fun createFromCursor(cursor: Cursor): MessagePartData {
            val part = MessagePartData()
            part.bind(cursor)
            return part
        }

        @JvmStatic
        fun getProjection(): Array<String> {
            return sProjection
        }

        @JvmStatic
        fun isSupportedMediaType(contentType: String?): Boolean {
            return ContentType.isVCardType(contentType) ||
                    Arrays.asList(*ACCEPTABLE_GALLERY_MEDIA_TYPES).contains(contentType)
        }

        protected fun getMessageId(cursor: Cursor): String? {
            return cursor.getString(INDEX_MESSAGE_ID)
        }

        @JvmField
        val CREATOR: Parcelable.Creator<MessagePartData> =
            object : Parcelable.Creator<MessagePartData> {
                override fun createFromParcel(`in`: Parcel): MessagePartData {
                    return MessagePartData(`in`)
                }

                override fun newArray(size: Int): Array<MessagePartData?> {
                    return arrayOfNulls(size)
                }
            }
    }
}
