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

/**
 * Helper class for systrace (see http://developer.android.com/tools/help/systrace.html).
 * To enable, set log.tag.Bugle_Trace (defined by [TAG] to VERBOSE before
 * the process starts.
 *
 * S7b L3.4: Java -> Kotlin 忠实搬移(静态选取 TraceJBMR2/TraceShim 的分支语义原样——
 * object 首次访问时初始化一次,选取时点与 Java 类加载等价)。
 */
object Trace {
    private const val TAG = "Bugle_Trace"

    private abstract class AbstractTrace {
        abstract fun beginSection(sectionName: String)
        abstract fun endSection()
    }

    // Static initializer to pick the correct trace class to handle tracing.
    // Use android.util.Log instead of LogUtil here to avoid pulling in Gservices
    // too early in app startup.
    private val sTrace: AbstractTrace =
        if (android.util.Log.isLoggable(TAG, android.util.Log.VERBOSE)) {
            TraceJBMR2()
        } else {
            TraceShim()
        }

    /**
     * Writes a trace message to indicate that a given section of code has begun. This call must
     * be followed by a corresponding call to [endSection] on the same thread.
     *
     * At this time the vertical bar character '|', newline character '\n', and
     * null character '\0' are used internally by the tracing mechanism.  If sectionName contains
     * these characters they will be replaced with a space character in the trace.
     *
     * @param sectionName The name of the code section to appear in the trace.  This may be at
     * most 127 Unicode code units long.
     */
    @JvmStatic
    fun beginSection(sectionName: String) {
        LogUtil.v(TAG, "beginSection() $sectionName")
        sTrace.beginSection(sectionName)
    }

    /**
     * Writes a trace message to indicate that a given section of code has ended. This call must
     * be preceeded by a corresponding call to [beginSection]. Calling this method
     * will mark the end of the most recently begun section of code, so care must be taken to
     * ensure that beginSection / endSection pairs are properly nested and called from the same
     * thread.
     */
    @JvmStatic
    fun endSection() {
        sTrace.endSection()
        LogUtil.v(TAG, "endSection()")
    }

    /**
     * Internal class that we use if we really did enable tracing.
     */
    private class TraceJBMR2 : AbstractTrace() {
        override fun beginSection(sectionName: String) {
            android.os.Trace.beginSection(sectionName)
        }

        override fun endSection() {
            android.os.Trace.endSection()
        }
    }

    /**
     * Placeholder class that we use if we aren't really tracing.
     */
    private class TraceShim : AbstractTrace() {
        override fun beginSection(sectionName: String) {
        }

        override fun endSection() {
        }
    }
}
