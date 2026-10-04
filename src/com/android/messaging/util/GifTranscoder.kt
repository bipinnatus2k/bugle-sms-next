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

import android.content.Context
import android.text.format.Formatter
import com.google.common.base.Stopwatch
import java.io.File
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * Compresses a GIF so it can be sent via MMS.
 *
 * The entry point lives in its own class, we can defer loading the native GIF transcoding library
 * into memory until we actually need it.
 *
 * S7b L3.4: Java -> Kotlin 忠实搬移(libgiftranscode 的 loadLibrary 时点(首次触碰类)
 * 与 JNI 符号名零差;计时/压缩比日志格式串逐字节保留)。
 */
object GifTranscoder {
    private const val TAG = LogUtil.BUGLE_TAG

    private const val MIN_HEIGHT = 100
    private const val MIN_WIDTH = 100

    init {
        System.loadLibrary("giftranscode")
    }

    @JvmStatic
    fun transcode(context: Context, filePath: String, outFilePath: String): Boolean {
        val inputSize = File(filePath).length()
        val stopwatch = Stopwatch.createStarted()
        val success = transcodeInternal(filePath, outFilePath)
        stopwatch.stop()
        val elapsedMs = stopwatch.elapsed(TimeUnit.MILLISECONDS)
        val outputSize = File(outFilePath).length()
        val compression = if (inputSize > 0) (outputSize.toFloat() / inputSize) else 0f

        if (success) {
            LogUtil.i(
                TAG, String.format(
                    Locale.getDefault(),
                    "Resized GIF (%s) in %d ms, %s => %s (%.0f%%)",
                    LogUtil.sanitizePII(filePath),
                    elapsedMs,
                    Formatter.formatShortFileSize(context, inputSize),
                    Formatter.formatShortFileSize(context, outputSize),
                    compression * 100.0f
                )
            )
        }
        return success
    }

    private external fun transcodeInternal(filePath: String, outFilePath: String): Boolean

    /**
     * Estimates the size of a GIF transcoded from a GIF with the specified size.
     */
    @JvmStatic
    fun estimateFileSizeAfterTranscode(fileSize: Long): Long {
        // I tested transcoding on ~70 GIFs and found that the transcoded files are in general
        // about 25-35% the size of the original. This compression ratio is very consistent for the
        // class of GIFs we care about most: those converted from video clips and 1-3 MB in size.
        return (fileSize * 0.35f).toLong()
    }

    @JvmStatic
    fun canBeTranscoded(width: Int, height: Int): Boolean {
        return width >= MIN_WIDTH && height >= MIN_HEIGHT
    }
}
