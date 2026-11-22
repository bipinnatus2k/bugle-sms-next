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

package com.android.messaging.datamodel

import android.content.ContentResolver
import android.content.Context
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.provider.OpenableColumns
import android.text.TextUtils

import androidx.collection.SimpleArrayMap

import com.android.messaging.util.BugleStaticContext
import com.android.messaging.util.Assert
import com.android.messaging.util.LogUtil

import java.io.File
import java.io.IOException

/**
 * A very simple content provider that can serve media files from our cache directory.
 *
 * S7b L3.3: Java -> Kotlin 忠实搬移(manifest provider FQN 不变;displayName 缓存锁原样)。
 */
class MediaScratchFileProvider : FileProvider() {
    override fun getFile(path: String?, extension: String?): File? {
        return getFileWithExtension(path, extension)
    }

    override fun query(uri: Uri, projection: Array<String>?, selection: String?,
        selectionArgs: Array<String>?, sortOrder: String?): Cursor? {
        if (projection != null && projection.isNotEmpty() &&
            TextUtils.equals(projection[0], OpenableColumns.DISPLAY_NAME) &&
            isMediaScratchSpaceUri(uri)
        ) {
            // Retrieve the display name associated with a temp file. This is used by the Contacts
            // ImportVCardActivity to retrieve the name of the contact(s) being imported.
            val displayName: String?
            synchronized(sUriToDisplayNameMap) {
                displayName = sUriToDisplayNameMap[uri]
            }
            if (!TextUtils.isEmpty(displayName)) {
                val cursor = MatrixCursor(arrayOf(OpenableColumns.DISPLAY_NAME))
                val row = cursor.newRow()
                row.add(displayName)
                return cursor
            }
        }
        return null
    }

    companion object {
        private val TAG = LogUtil.BUGLE_TAG

        private val sUriToDisplayNameMap = SimpleArrayMap<Uri, String>()

        const val AUTHORITY =
            "com.android.messaging.datamodel.MediaScratchFileProvider"
        private const val MEDIA_SCRATCH_SPACE_DIR = "mediascratchspace"

        @JvmStatic
        fun isMediaScratchSpaceUri(uri: Uri?): Boolean {
            if (uri == null) {
                return false
            }

            val segments = uri.pathSegments
            return (TextUtils.equals(uri.scheme, ContentResolver.SCHEME_CONTENT) &&
                TextUtils.equals(uri.authority, AUTHORITY) &&
                segments.size == 1 && FileProvider.isValidFileId(segments[0]))
        }

        /**
         * Returns a uri that can be used to access a raw mms file.
         *
         * @return the URI for an raw mms file
         */
        @JvmStatic
        fun buildMediaScratchSpaceUri(extension: String?): Uri {
            val uri = FileProvider.buildFileUri(AUTHORITY, extension)
            val file = getFileWithExtension(uri.path, extension)
            if (!FileProvider.ensureFileExists(file)) {
                LogUtil.e(TAG, "Failed to create temp file " + file!!.absolutePath)
            }
            return uri
        }

        @JvmStatic
        fun getFileFromUri(uri: Uri): File? {
            Assert.equals(AUTHORITY, uri.authority)
            return getFileWithExtension(uri.path, FileProvider.getExtensionFromUri(uri))
        }

        @JvmStatic
        fun getUriBuilder(): Uri.Builder {
            return Uri.Builder().authority(AUTHORITY).scheme(ContentResolver.SCHEME_CONTENT)
        }

        private fun getFileWithExtension(path: String?, extension: String?): File? {
            val context: Context = BugleStaticContext.get()
            val filePath = File(getDirectory(context),
                if (TextUtils.isEmpty(extension)) path else path + "." + extension)

            try {
                if (!filePath.canonicalPath
                    .startsWith(getDirectory(context).canonicalPath)
                ) {
                    LogUtil.e(TAG, "getFileWithExtension: path " +
                        filePath.canonicalPath +
                        " does not start with " +
                        getDirectory(context).canonicalPath)
                    return null
                }
            } catch (e: IOException) {
                LogUtil.e(TAG, "getFileWithExtension: getCanonicalPath failed ", e)
                return null
            }
            return filePath
        }

        private fun getDirectory(context: Context): File {
            return File(context.cacheDir, MEDIA_SCRATCH_SPACE_DIR)
        }

        @JvmStatic
        fun addUriToDisplayNameEntry(scratchFileUri: Uri,
            displayName: String?) {
            if (TextUtils.isEmpty(displayName)) {
                return
            }
            synchronized(sUriToDisplayNameMap) {
                sUriToDisplayNameMap.put(scratchFileUri, displayName!!)
            }
        }
    }
}
