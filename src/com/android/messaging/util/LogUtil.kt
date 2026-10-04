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

import android.util.Log

/**
 * Log utility class.
 *
 * S7b L3.4: Java -> Kotlin 忠实搬移(const 静态字段 + @JvmStatic 方法,Java 媒体框架/
 * PDU 资产/util 调用点零改)。w(tag,msg,tr) 的原文 quirk(第二行仅打 stacktrace、
 * 不与 msg 拼接)逐行保留;sanitizePII 返回 "Redacted-<len>"(与 KDoc 的 "--" 不符,
 * 以代码为准)忠实保留。
 */
object LogUtil {
    const val BUGLE_TAG = "MessagingApp"
    const val PROFILE_TAG = "MessagingAppProf"
    const val BUGLE_DATABASE_TAG = "MessagingAppDb"
    const val BUGLE_DATABASE_PERF_TAG = "MessagingAppDbPerf"
    const val BUGLE_DATAMODEL_TAG = "MessagingAppDataModel"
    const val BUGLE_IMAGE_TAG = "MessagingAppImage"
    const val BUGLE_NOTIFICATIONS_TAG = "MessagingAppNotif"
    const val BUGLE_WIDGET_TAG = "MessagingAppWidget"

    const val DEBUG = android.util.Log.DEBUG
    const val WARN = android.util.Log.WARN
    const val VERBOSE = android.util.Log.VERBOSE
    const val INFO = android.util.Log.INFO
    const val ERROR = android.util.Log.ERROR

    /**
     * Send a [VERBOSE] log message.
     * @param tag Used to identify the source of a log message.  It usually identifies
     * the class or activity where the log call occurs.
     * @param msg The message you would like logged.
     */
    @JvmStatic
    fun v(tag: String, msg: String) {
        if (isLoggable(tag, VERBOSE)) {
            println(VERBOSE, tag, msg)
        }
    }

    /**
     * Send a [VERBOSE] log message.
     * @param tag Used to identify the source of a log message.  It usually identifies
     * the class or activity where the log call occurs.
     * @param msg The message you would like logged.
     * @param tr An exception to log
     */
    @JvmStatic
    fun v(tag: String, msg: String, tr: Throwable) {
        println(VERBOSE, tag, msg + '\n' + Log.getStackTraceString(tr))
    }

    /**
     * Send a [DEBUG] log message.
     * @param tag Used to identify the source of a log message.  It usually identifies
     * the class or activity where the log call occurs.
     * @param msg The message you would like logged.
     */
    @JvmStatic
    fun d(tag: String, msg: String) {
        println(DEBUG, tag, msg)
    }

    /**
     * Send a [DEBUG] log message and log the exception.
     * @param tag Used to identify the source of a log message.  It usually identifies
     * the class or activity where the log call occurs.
     * @param msg The message you would like logged.
     * @param tr An exception to log
     */
    @JvmStatic
    fun d(tag: String, msg: String, tr: Throwable) {
        println(DEBUG, tag, msg + '\n' + Log.getStackTraceString(tr))
    }

    /**
     * Send an [INFO] log message.
     * @param tag Used to identify the source of a log message.  It usually identifies
     * the class or activity where the log call occurs.
     * @param msg The message you would like logged.
     */
    @JvmStatic
    fun i(tag: String, msg: String) {
        println(INFO, tag, msg)
    }

    /**
     * Send a [INFO] log message and log the exception.
     * @param tag Used to identify the source of a log message.  It usually identifies
     * the class or activity where the log call occurs.
     * @param msg The message you would like logged.
     * @param tr An exception to log
     */
    @JvmStatic
    fun i(tag: String, msg: String, tr: Throwable) {
        println(INFO, tag, msg + '\n' + Log.getStackTraceString(tr))
    }

    /**
     * Send a [WARN] log message.
     * @param tag Used to identify the source of a log message.  It usually identifies
     * the class or activity where the log call occurs.
     * @param msg The message you would like logged.
     */
    @JvmStatic
    fun w(tag: String, msg: String) {
        println(WARN, tag, msg)
    }

    /**
     * Send a [WARN] log message and log the exception.
     * @param tag Used to identify the source of a log message.  It usually identifies
     * the class or activity where the log call occurs.
     * @param msg The message you would like logged.
     * @param tr An exception to log
     */
    @JvmStatic
    fun w(tag: String, msg: String, tr: Throwable) {
        println(WARN, tag, msg)
        println(WARN, tag, android.util.Log.getStackTraceString(tr))
    }

    /**
     * Send an [ERROR] log message.
     * @param tag Used to identify the source of a log message.  It usually identifies
     * the class or activity where the log call occurs.
     * @param msg The message you would like logged.
     */
    @JvmStatic
    fun e(tag: String, msg: String) {
        println(ERROR, tag, msg)
    }

    /**
     * Send a [ERROR] log message and log the exception.
     * @param tag Used to identify the source of a log message.  It usually identifies
     * the class or activity where the log call occurs.
     * @param msg The message you would like logged.
     * @param tr An exception to log
     */
    @JvmStatic
    fun e(tag: String, msg: String, tr: Throwable) {
        println(ERROR, tag, msg)
        println(ERROR, tag, Log.getStackTraceString(tr))
    }

    /**
     * What a Terrible Failure: Report a condition that should never happen.
     * The error will always be logged at level ASSERT with the call stack.
     * Depending on system configuration, a report may be added to the
     * [android.os.DropBoxManager] and/or the process may be terminated
     * immediately with an error dialog.
     * @param tag Used to identify the source of a log message.
     * @param msg The message you would like logged.
     */
    @JvmStatic
    fun wtf(tag: String, msg: String) {
        // Make sure this goes into our log buffer
        println(android.util.Log.ASSERT, tag, "wtf\n$msg")
        wtf(tag, msg, Exception())
    }

    /**
     * What a Terrible Failure: Report a condition that should never happen.
     * The error will always be logged at level ASSERT with the call stack.
     * Depending on system configuration, a report may be added to the
     * [android.os.DropBoxManager] and/or the process may be terminated
     * immediately with an error dialog.
     * @param tag Used to identify the source of a log message.
     * @param msg The message you would like logged.
     * @param tr An exception to log
     */
    @JvmStatic
    fun wtf(tag: String, msg: String, tr: Throwable) {
        // Make sure this goes into our log buffer
        println(
            android.util.Log.ASSERT, tag, "wtf\n$msg" + '\n' +
                Log.getStackTraceString(tr)
        )
        Log.wtf(tag, msg, tr)
    }

    /**
     * Low-level logging call.
     * @param level The priority/type of this log message
     * @param tag Used to identify the source of a log message.  It usually identifies
     * the class or activity where the log call occurs.
     * @param msg The message you would like logged.
     */
    private fun println(level: Int, tag: String, msg: String) {
        Log.println(level, tag, msg)
    }

    /**
     * Checks to see whether or not a log for the specified tag is loggable at the specified level.
     * See [android.util.Log.isLoggable] for more discussion.
     */
    @JvmStatic
    fun isLoggable(tag: String, level: Int): Boolean {
        return Log.isLoggable(tag, level)
    }

    /**
     * Returns text as is if `BUGLE_TAG`'s log level is set to DEBUG or VERBOSE;
     * returns "--" otherwise. Useful for log statements where we don't want to log
     * various strings (e.g., usernames) with default logging to avoid leaking PII in logcat.
     */
    @JvmStatic
    fun sanitizePII(text: String?): String? {
        if (text == null) {
            return null
        }

        return if (Log.isLoggable(BUGLE_TAG, DEBUG)) {
            text
        } else {
            "Redacted-" + text.length
        }
    }
}
