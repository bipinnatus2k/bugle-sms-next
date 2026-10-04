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
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.support.v7.mms.pdu.ContentType
import com.android.messaging.Factory
import com.android.messaging.R
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Paths
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * S7b L3.4: Java -> Kotlin 忠实搬移(99 个重名上限/相机命名格式/_private dir 的
 * /proc/self/fd 符号链接探测链逐行保留;synchronized 方法以 @Synchronized 同形)。
 */
object FileUtil {
    /** Returns a new file name, ensuring that such a file does not already exist. */
    @Synchronized
    @Throws(IOException::class)
    private fun getNewFile(directory: File, extension: String, fileNameFormat: String): File? {
        val date = Date(System.currentTimeMillis())
        val dateFormat = SimpleDateFormat(
            fileNameFormat,
            Locale.getDefault(Locale.Category.FORMAT)
        )
        val numberedFileNameFormat = dateFormat.format(date) + "_%02d" + "." + extension
        for (i in 1..99) { // Only save 99 of the same file name.
            val newName = String.format(Locale.US, numberedFileNameFormat, i)
            val testFile = File(directory, newName)
            if (!testFile.exists()) {
                testFile.createNewFile()
                return testFile
            }
        }
        LogUtil.e(LogUtil.BUGLE_TAG, "Too many duplicate file names: $numberedFileNameFormat")
        return null
    }

    /**
     * Creates an unused name to use for creating a new file. The format happens to be similar
     * to that used by the Android camera application.
     *
     * @param directory directory that the file should be saved to
     * @param contentType of the media being saved
     * @return file name to be used for creating the new file. The caller is responsible for
     * actually creating the file.
     */
    @JvmStatic
    @Throws(IOException::class)
    fun getNewFile(directory: File, contentType: String): File {
        val fileExtension = ContentType.getExtensionFromMimeType(contentType)
        val context = Factory.get().applicationContext
        val fileNameFormat = context.getString(
            if (ContentType.isImageType(contentType)) R.string.new_image_file_name_format
            else R.string.new_file_name_format
        )
        // !! 落在 Java 期同位路径:99 个重名耗尽时 Java 返回 null,调用方
        // Uri.fromFile(null) 必然 NPE;此处 NPE 位置前移一个栈帧,触发条件相同。
        return getNewFile(directory, fileExtension, fileNameFormat)!!
    }

    // Checks if the file is in /data, and don't allow any app to send personal information.
    // We're told it's possible to create world readable hardlinks to other apps private data
    // so we ban all /data file uris.
    @JvmStatic
    fun isInPrivateDir(uri: Uri): Boolean {
        return isFileUriInPrivateDir(uri) || isContentUriInPrivateDir(uri)
    }

    private fun isFileUriInPrivateDir(uri: Uri): Boolean {
        if (!UriUtil.isFileUri(uri)) {
            return false
        }
        val file = File(uri.path)
        return isSameOrSubDirectory(Environment.getDataDirectory(), file)
    }

    private fun isContentUriInPrivateDir(uri: Uri): Boolean {
        // Java 期 scheme 为 null 时 equals 处 NPE;!! 同位(非 content scheme 一律早退)。
        if (!uri.scheme!!.equals(ContentResolver.SCHEME_CONTENT)) {
            return false
        }
        try {
            val context = Factory.get().applicationContext
            val pfd = context.contentResolver.openFileDescriptor(uri, "r")
            val fd = pfd!!.fd
            // Use the file descriptor to find out the read file path through symbolic link.
            val fdPath = Paths.get("/proc/self/fd/$fd")
            val filePath = Files.readSymbolicLink(fdPath)
            pfd.close()
            return isSameOrSubDirectory(Environment.getDataDirectory(), filePath.toFile())
        } catch (e: Exception) {
            return false
        }
    }

    /**
     * Checks, whether the child directory is the same as, or a sub-directory of the base
     * directory.
     */
    private fun isSameOrSubDirectory(base: File, child: File): Boolean {
        return try {
            var baseFile = base.canonicalFile
            var childFile = child.canonicalFile
            var parentFile: File? = childFile
            while (parentFile != null) {
                if (baseFile == parentFile) {
                    return true
                }
                parentFile = parentFile.parentFile
            }
            false
        } catch (ex: IOException) {
            LogUtil.e(LogUtil.BUGLE_TAG, "Error while accessing file", ex)
            false
        }
    }
}
