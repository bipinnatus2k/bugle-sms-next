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
package com.android.messaging.util

import android.content.ContentResolver
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.text.TextUtils
import com.android.messaging.Factory
import java.io.IOException

/**
 * Convenience wrapper for [MediaMetadataRetriever] to help with its eccentric error handling.
 *
 * S7b L3.4: Java -> Kotlin 忠实搬移(try-with-resources 的 fd 关闭语义以 use 同形;
 * RuntimeException→release+IOException 包装原样)。
 */
class MediaMetadataRetrieverWrapper {
    private val mRetriever = MediaMetadataRetriever()

    @Throws(IOException::class)
    fun setDataSource(uri: Uri) {
        val resolver = Factory.get().applicationContext.contentResolver
        try {
            resolver.openAssetFileDescriptor(uri, "r").use { fd ->
                if (fd == null) {
                    throw IOException("openAssetFileDescriptor returned null for $uri")
                }
                mRetriever.setDataSource(fd.fileDescriptor)
            }
        } catch (e: RuntimeException) {
            release()
            throw IOException(e)
        }
    }

    fun extractInteger(key: Int, defaultValue: Int): Int {
        val s = mRetriever.extractMetadata(key)
        if (TextUtils.isEmpty(s)) {
            return defaultValue
        }
        return Integer.parseInt(s)
    }

    fun extractMetadata(key: Int): String? {
        return mRetriever.extractMetadata(key)
    }

    fun getFrameAtTime(): Bitmap? {
        return mRetriever.getFrameAtTime()
    }

    fun getFrameAtTime(timeUs: Long): Bitmap? {
        return mRetriever.getFrameAtTime(timeUs)
    }

    fun release() {
        try {
            mRetriever.release()
        } catch (e: RuntimeException) {
            LogUtil.e(LogUtil.BUGLE_TAG, "MediaMetadataRetriever.release failed", e)
        } catch (e: IOException) {
            LogUtil.e(LogUtil.BUGLE_TAG, "MediaMetadataRetriever.release failed", e)
        }
    }
}
