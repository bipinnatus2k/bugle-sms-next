/*
 * Copyright (C) 2026 The Android Open Source Project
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
package dev.bipinnatus.messaging.core.data.debug

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import java.io.File

/**
 * 环形日志的 ADB 导出触发(S11/T11.4 票面"ADB 广播驱动"):
 * `adb shell am broadcast -a dev.bipinnatus.messaging.debug.RINGLOG_DUMP`
 * → 两档全文落到 app 外部私有目录(app-specific external,无需存储权限),logcat 回显
 * 落点路径,`adb shell cat` / `adb pull` 直接取。
 *
 * 安全:exported=true(adb shell 定向广播所需),但**仅 debuggable 构建生效**——
 * release 构建静默 no-op(日志含消息内容,不开放给生产面)。
 */
class RingLogDumpReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_DUMP) return
        val appContext = context.applicationContext
        val debuggable = (appContext.applicationInfo.flags and
            android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0
        if (!debuggable) {
            Log.w(TAG, "RINGLOG_DUMP ignored (non-debuggable build)")
            return
        }
        RingLog.attach(appContext)
        val dir = appContext.getExternalFilesDir(null) ?: appContext.filesDir
        val out = File(dir, "ringlog-dump.txt")
        try {
            out.writeText(RingLog.dump())
            Log.i(TAG, "ring log dumped to ${out.absolutePath}")
        } catch (e: Exception) {
            Log.w(TAG, "ring log dump failed: $e")
        }
    }

    companion object {
        const val ACTION_DUMP = "dev.bipinnatus.messaging.debug.RINGLOG_DUMP"
        private const val TAG = "RingLogDump"
    }
}
