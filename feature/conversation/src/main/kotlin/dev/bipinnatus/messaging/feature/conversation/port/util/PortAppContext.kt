package dev.bipinnatus.messaging.feature.conversation.port.util

import android.content.Context

/**
 * 移植兼容:为从 legacy `Factory.get().getApplicationContext()` 取上下文的工具提供
 * 一个可注入的应用上下文入口。:app 在进程启动时调用 [initialize]。
 */
internal object PortAppContext {
    @Volatile
    private var applicationContext: Context? = null

    fun initialize(context: Context) {
        applicationContext = context.applicationContext
    }

    fun require(): Context {
        return requireNotNull(applicationContext) { "PortAppContext is not initialized" }
    }
}
