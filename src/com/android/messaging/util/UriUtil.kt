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
package com.android.messaging.util

import android.content.ContentResolver
import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import android.text.TextUtils
import com.android.messaging.Factory
import com.android.messaging.datamodel.MediaScratchFileProvider
import com.android.messaging.util.Assert.DoesNotRunOnMainThread
import com.google.common.io.ByteStreams
import java.io.BufferedInputStream
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.URL
import java.util.Arrays
import java.util.HashSet
import java.util.Locale

/**
 * S7b L3.4: Java -> Kotlin 忠实搬移(copyContent 的 flush 失败 return null 嵌套 finally
 * 结构逐行保留;公共 HashSet 集合面以 @JvmField 直露(Java 媒体框架字段读取零差);
 * isRemoteUri 的 null scheme NPE 同位以 !! 保持)。
 */
object UriUtil {
    private const val SCHEME_SMS = "sms"
    private const val SCHEME_SMSTO = "smsto"
    private const val SCHEME_MMS = "mms"
    private const val SCHEME_MMSTO = "smsto"

    @JvmField
    val SMS_MMS_SCHEMES = HashSet(
        Arrays.asList(SCHEME_SMS, SCHEME_MMS, SCHEME_SMSTO, SCHEME_MMSTO)
    )

    private const val SCHEME_HTTP = "http"
    private const val SCHEME_HTTPS = "https"

    const val SCHEME_BUGLE = "bugle"

    @JvmField
    val SUPPORTED_SCHEME = HashSet(
        Arrays.asList(
            ContentResolver.SCHEME_ANDROID_RESOURCE,
            ContentResolver.SCHEME_CONTENT,
            ContentResolver.SCHEME_FILE,
            SCHEME_BUGLE
        )
    )

    const val SCHEME_TEL = "tel:"

    /**
     * Get a Uri representation of the file path of a resource file.
     */
    @JvmStatic
    fun getUriForResourceFile(path: String): Uri? {
        return if (TextUtils.isEmpty(path)) null else Uri.fromFile(File(path))
    }

    /**
     * Extract the path from a file:// Uri, or null if the uri is of other scheme.
     */
    @JvmStatic
    fun getFilePathFromUri(uri: Uri): String? {
        if (!isFileUri(uri)) {
            return null
        }
        return uri.path
    }

    /**
     * Returns whether the given Uri is local or remote.
     */
    @JvmStatic
    fun isLocalResourceUri(uri: Uri): Boolean {
        val scheme = uri.scheme
        return TextUtils.equals(scheme, ContentResolver.SCHEME_ANDROID_RESOURCE) ||
            TextUtils.equals(scheme, ContentResolver.SCHEME_CONTENT) ||
            TextUtils.equals(scheme, ContentResolver.SCHEME_FILE)
    }

    /**
     * Returns whether the given Uri is part of Bugle's app package
     */
    @JvmStatic
    fun isBugleAppResource(uri: Uri): Boolean {
        val scheme = uri.scheme
        return TextUtils.equals(scheme, ContentResolver.SCHEME_ANDROID_RESOURCE)
    }

    /** Returns whether the given Uri is a file. */
    @JvmStatic
    fun isFileUri(uri: Uri?): Boolean {
        return uri != null &&
            uri.scheme != null &&
            uri.scheme!!.trim { it <= ' ' }.lowercase(Locale.getDefault()).contains(ContentResolver.SCHEME_FILE)
    }

    /**
     * Constructs an android.resource:// uri for the given resource id.
     */
    @JvmStatic
    fun getUriForResourceId(context: Context, resId: Int): Uri {
        return Uri.Builder()
            .scheme(ContentResolver.SCHEME_ANDROID_RESOURCE)
            .authority(context.packageName)
            .appendPath(resId.toString())
            .build()
    }

    /**
     * Returns whether the given Uri string is local.
     */
    @JvmStatic
    fun isLocalUri(uri: Uri): Boolean {
        Assert.notNull(uri)
        return SUPPORTED_SCHEME.contains(uri.scheme)
    }

    private const val MEDIA_STORE_URI_KLP = "com.android.providers.media.documents"

    /**
     * Check if a URI is from the MediaStore
     */
    @JvmStatic
    fun isMediaStoreUri(uri: Uri): Boolean {
        val uriAuthority = uri.authority
        return TextUtils.equals(ContentResolver.SCHEME_CONTENT, uri.scheme) &&
            (TextUtils.equals(MediaStore.AUTHORITY, uriAuthority) ||
                // KK changed the media store authority name
                TextUtils.equals(MEDIA_STORE_URI_KLP, uriAuthority))
    }

    /**
     * Gets the size in bytes for the content uri. Currently we only support content in the
     * scratch space.
     */
    @DoesNotRunOnMainThread
    @JvmStatic
    fun getContentSize(uri: Uri): Long {
        Assert.isNotMainThread()
        if (isLocalResourceUri(uri)) {
            try {
                Factory.get().applicationContext
                    .contentResolver.openFileDescriptor(uri, "r").use { pfd ->
                        return Math.max(pfd!!.statSize, 0)
                    }
            } catch (e: FileNotFoundException) {
                LogUtil.e(LogUtil.BUGLE_TAG, "Error getting content size", e)
            } catch (e: IOException) {
                // Do nothing.
            }
        } else {
            Assert.fail("Unsupported uri type!")
        }
        return 0
    }

    /** @return duration in milliseconds or 0 if not able to determine */
    @JvmStatic
    fun getMediaDurationMs(uri: Uri): Int {
        val retriever = MediaMetadataRetrieverWrapper()
        try {
            retriever.setDataSource(uri)
            return retriever.extractInteger(MediaMetadataRetriever.METADATA_KEY_DURATION, 0)
        } catch (e: IOException) {
            LogUtil.e(LogUtil.BUGLE_TAG, "Unable extract duration from media file: $uri", e)
            return 0
        } finally {
            retriever.release()
        }
    }

    /**
     * Persist a piece of content from the given input stream, byte by byte to the scratch
     * directory.
     * @return the output Uri if the operation succeeded, or null if failed.
     */
    @DoesNotRunOnMainThread
    @JvmStatic
    fun persistContentToScratchSpace(inputStream: InputStream): Uri? {
        val context = Factory.get().applicationContext
        val scratchSpaceUri = MediaScratchFileProvider.buildMediaScratchSpaceUri(null)
        return copyContent(context, inputStream, scratchSpaceUri)
    }

    /**
     * Persist a piece of content from the given sourceUri, byte by byte to the scratch
     * directory.
     * @return the output Uri if the operation succeeded, or null if failed.
     */
    @DoesNotRunOnMainThread
    @JvmStatic
    fun persistContentToScratchSpace(sourceUri: Uri): Uri? {
        var inputStream: InputStream? = null
        val context = Factory.get().applicationContext
        try {
            inputStream = if (isLocalResourceUri(sourceUri)) {
                context.contentResolver.openInputStream(sourceUri)
            } else {
                // The content is remote. Download it.
                val remoteStream = getInputStreamFromRemoteUri(sourceUri)
                if (remoteStream == null) {
                    return null
                }
                remoteStream
            }
            return persistContentToScratchSpace(inputStream!!)
        } catch (ex: Exception) {
            LogUtil.e(LogUtil.BUGLE_TAG, "Error while retrieving media ", ex)
            return null
        } finally {
            if (inputStream != null) {
                try {
                    inputStream.close()
                } catch (e: IOException) {
                    LogUtil.e(LogUtil.BUGLE_TAG, "error trying to close the inputStream", e)
                }
            }
        }
    }

    @DoesNotRunOnMainThread
    @Throws(IOException::class)
    private fun getInputStreamFromRemoteUri(sourceUri: Uri): InputStream? {
        return if (isRemoteUri(sourceUri)) {
            val url = URL(sourceUri.toString())
            val ucon = url.openConnection()
            BufferedInputStream(ucon.getInputStream())
        } else {
            null
        }
    }

    private fun isRemoteUri(sourceUri: Uri): Boolean {
        // Java 期 scheme 为 null 时 equals 处 NPE,!! 同位。
        return sourceUri.scheme!! == SCHEME_HTTP ||
            sourceUri.scheme == SCHEME_HTTPS
    }

    /**
     * Persist a piece of content from the given input stream, byte by byte to the specified
     * directory.
     * @return the output Uri if the operation succeeded, or null if failed.
     */
    @DoesNotRunOnMainThread
    @JvmStatic
    fun persistContent(
        inputStream: InputStream, outputDir: File, contentType: String
    ): Uri? {
        if (!outputDir.exists() && !outputDir.mkdirs()) {
            LogUtil.e(LogUtil.BUGLE_TAG, "Error creating " + outputDir.absolutePath)
            return null
        }

        val context = Factory.get().applicationContext
        try {
            val targetUri = Uri.fromFile(FileUtil.getNewFile(outputDir, contentType))
            return copyContent(context, inputStream, targetUri)
        } catch (e: IOException) {
            LogUtil.e(LogUtil.BUGLE_TAG, "Error creating file in " + outputDir.absolutePath)
            return null
        }
    }

    /**
     * Persist a piece of content from the given sourceUri, byte by byte to the
     * specified targetUri.
     */
    @DoesNotRunOnMainThread
    @JvmStatic
    fun persistContent(context: Context, sourceUri: Uri, targetUri: Uri) {
        var inputStream: InputStream? = null
        try {
            inputStream = if (isLocalResourceUri(sourceUri)) {
                context.contentResolver.openInputStream(sourceUri)
            } else {
                // The content is remote. Download it.
                val remoteStream = getInputStreamFromRemoteUri(sourceUri)
                if (remoteStream == null) {
                    return
                }
                remoteStream
            }
            copyContent(context, inputStream!!, targetUri)
        } catch (ex: Exception) {
            LogUtil.e(LogUtil.BUGLE_TAG, "Error while retrieving media ", ex)
        } finally {
            if (inputStream != null) {
                try {
                    inputStream.close()
                } catch (e: IOException) {
                    LogUtil.e(LogUtil.BUGLE_TAG, "error trying to close the inputStream", e)
                }
            }
        }
    }

    /** @return uri of target file, or null on error */
    @DoesNotRunOnMainThread
    private fun copyContent(
        context: Context, inputStream: InputStream, targetUri: Uri
    ): Uri? {
        Assert.isNotMainThread()
        var outputStream: OutputStream? = null
        try {
            outputStream = context.contentResolver.openOutputStream(targetUri)
            ByteStreams.copy(inputStream, outputStream!!)
        } catch (ex: Exception) {
            LogUtil.e(LogUtil.BUGLE_TAG, "Error while copying content ", ex)
            return null
        } finally {
            if (outputStream != null) {
                try {
                    outputStream.flush()
                } catch (e: IOException) {
                    LogUtil.e(LogUtil.BUGLE_TAG, "error trying to flush the outputStream", e)
                    return null
                } finally {
                    try {
                        outputStream.close()
                    } catch (e: IOException) {
                        // Do nothing.
                    }
                }
            }
        }
        return targetUri
    }

    @JvmStatic
    fun isSmsMmsUri(uri: Uri?): Boolean {
        return uri != null && SMS_MMS_SCHEMES.contains(uri.scheme)
    }

    /**
     * Extract recipient destinations from Uri of form SCHEME:destination[,destination]?otherstuff
     * where SCHEME is one of the supported sms/mms schemes.
     *
     * @param uri sms/mms uri
     * @return a comma-separated list of recipient destinations or null.
     */
    @JvmStatic
    fun parseRecipientsFromSmsMmsUri(uri: Uri?): String? {
        if (!isSmsMmsUri(uri)) {
            return null
        }
        val parts = uri!!.schemeSpecificPart.split("\\?").toTypedArray()
        if (TextUtils.isEmpty(parts[0])) {
            return null
        }
        // replaceUnicodeDigits will replace digits typed in other languages (i.e. Egyptian) with
        // the usual ascii equivalents.
        return TextUtil.replaceUnicodeDigits(parts[0]).replace(';', ',')
    }

    /** @return string representation of URI or null if URI was null */
    @JvmStatic
    fun stringFromUri(uri: Uri?): String? {
        return uri?.toString()
    }

    /** @return URI created from string or null if string was null or empty */
    @JvmStatic
    fun uriFromString(uriString: String?): Uri? {
        return if (TextUtils.isEmpty(uriString)) null else Uri.parse(uriString)
    }
}
