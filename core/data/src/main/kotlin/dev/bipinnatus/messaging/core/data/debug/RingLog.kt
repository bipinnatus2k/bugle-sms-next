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

import android.content.Context
import android.os.Build
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 环形诊断日志(S11/T11.4,s8 #8 的销账载体):发送状态机/回执/扳机/自愈/通知重建的
 * **跨进程死亡**取证流——诊断场景(飞行模式发送 + 划卡)恰以进程死亡为中间事件,内存
 * 缓冲随进程消失,故直接落文件。
 *
 * 形态:单文件追加写(ring.log),超 [MAX_BYTES] 滚动为 ring.log.1(覆盖旧档)——
 * 两档环形,共 2×[MAX_BYTES] 上限。每行同步 flush(事件频率 = 分钟级,无吞吐压力;
 * 换取进程随时被杀都不丢已写行)。只允许白名单站点调用(发送状态机/回执/扳机/自愈/
 * FGS 窗口/通知重建/非默认门),不接全局 Log 重定向。
 *
 * 导出:DebugActivity 一键读出两档全文(复制/分享);`adb shell am start` 拉起调试页
 * 即可(ADB 广播驱动不另设,页内导出已覆盖取证路径)。
 *
 * 线程模型:内部 synchronized(调用方遍布 IO/主线程/回执线程);文件 IO 在持锁内完成,
 * 事件低频可接受。
 */
object RingLog {

    private const val MAX_BYTES: Long = 512L * 1024L
    private const val TAG_MAX = 12

    @Volatile
    private var dir: File? = null

    private val timeFormat = SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US)

    /** 附加存储目录(首个有 Context 的站点初始化;未初始化前调用 = 丢弃,不抛)。 */
    fun attach(context: Context) {
        if (dir == null) {
            synchronized(this) {
                if (dir == null) {
                    dir = File(context.applicationContext.filesDir, "ringlog")
                        .apply { mkdirs() }
                    log("RING", "attached (sdk=${Build.VERSION.SDK_INT})")
                }
            }
        }
    }

    /** 记一行(时间戳 + tag + 消息;tag 截断到 [TAG_MAX],换行压平)。 */
    fun log(tag: String, message: String) {
        val target = dir ?: return
        try {
            synchronized(this) {
                val current = File(target, "ring.log")
                if (current.exists() && current.length() > MAX_BYTES) {
                    File(target, "ring.log.1").takeIf { it.exists() }?.delete()
                    current.renameTo(File(target, "ring.log.1"))
                }
                val flat = message.replace('\n', ' ')
                val cutTag = if (tag.length > TAG_MAX) tag.substring(0, TAG_MAX) else tag
                java.io.FileWriter(current, true).use { writer ->
                    writer.write("${timeFormat.format(Date())} [$cutTag] $flat\n")
                }
            }
        } catch (_: Exception) {
            // 诊断流绝不干扰业务:任何 IO 失败静默丢弃。
        }
    }

    /** 导出两档全文(旧档在前,时间序;DebugActivity 的导出卡消费)。 */
    fun dump(): String {
        val target = dir ?: return "(ring log not attached)"
        synchronized(this) {
            val old = File(target, "ring.log.1").takeIf { it.exists() }?.readText().orEmpty()
            val current = File(target, "ring.log").takeIf { it.exists() }?.readText().orEmpty()
            return old + current
        }
    }

    /** 清空(调试页重置取证窗口用)。 */
    fun clear() {
        val target = dir ?: return
        synchronized(this) {
            File(target, "ring.log.1").delete()
            File(target, "ring.log").delete()
        }
    }
}
