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

import android.content.Context
import android.net.Uri

import com.android.messaging.Factory
import com.android.messaging.util.LogUtil

import java.io.File
import java.io.IOException

/**
 * A very simple content provider that can serve mms files from our cache directory.
 *
 * S7b L3.3: Java -> Kotlin 忠实搬移(manifest provider FQN 不变)。
 */
class MmsFileProvider : FileProvider() {
    override fun getFile(path: String?, extension: String?): File? {
        return getFileInternal(path)
    }

    companion object {
        private val TAG = LogUtil.BUGLE_TAG

        internal const val AUTHORITY = "com.android.messaging.datamodel.MmsFileProvider"
        private const val RAW_MMS_DIR = "rawmms"

        /**
         * Returns a uri that can be used to access a raw mms file.
         *
         * @return the URI for an raw mms file
         */
        @JvmStatic
        fun buildRawMmsUri(): Uri {
            val uri = FileProvider.buildFileUri(AUTHORITY, null)
            val file = getFile(uri)
            if (!FileProvider.ensureFileExists(file)) {
                LogUtil.e(TAG, "Failed to create temp file " + file!!.absolutePath)
            }
            return uri
        }

        @JvmStatic
        fun getFile(uri: Uri): File? {
            return getFileInternal(uri.path)
        }

        private fun getFileInternal(path: String?): File? {
            val context: Context = Factory.get().applicationContext
            val filePath = File(getDirectory(context), path + ".dat")

            try {
                if (!filePath.canonicalPath
                    .startsWith(getDirectory(context).canonicalPath)
                ) {
                    LogUtil.e(TAG, "getFile: path " +
                        filePath.canonicalPath +
                        " does not start with " +
                        getDirectory(context).canonicalPath)
                    return null
                }
            } catch (e: IOException) {
                LogUtil.e(TAG, "getFile: getCanonicalPath failed ", e)
                return null
            }
            return filePath
        }

        private fun getDirectory(context: Context): File {
            return File(context.cacheDir, RAW_MMS_DIR)
        }
    }
}
