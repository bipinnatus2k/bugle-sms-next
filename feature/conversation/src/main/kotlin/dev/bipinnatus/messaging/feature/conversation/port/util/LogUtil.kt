package dev.bipinnatus.messaging.feature.conversation.port.util

import android.util.Log

/**
 * 移植兼容:上游 `LogUtil` 的最小子集(仅 `e`),直通 `android.util.Log`。
 */
internal object LogUtil {
    fun e(tag: String, msg: String) {
        Log.e(tag, msg)
    }

    fun e(tag: String, msg: String, tr: Throwable) {
        Log.e(tag, msg, tr)
    }

    fun w(tag: String, msg: String) {
        Log.w(tag, msg)
    }

    fun w(tag: String, msg: String, tr: Throwable) {
        Log.w(tag, msg, tr)
    }

    fun d(tag: String, msg: String) {
        Log.d(tag, msg)
    }
}
