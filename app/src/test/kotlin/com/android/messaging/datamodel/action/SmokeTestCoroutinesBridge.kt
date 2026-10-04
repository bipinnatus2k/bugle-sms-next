package com.android.messaging.datamodel.action

import dev.bipinnatus.messaging.core.domain.LegacyConversationOperations
import kotlinx.coroutines.runBlocking

/**
 * S7b L2.3b harness bridge: Java 特征测试(SmokeCharacterizationTest)无法直接以 lambda
 * 构造 runBlocking 的 suspend 块,故以 Kotlin 桥函数承载"在规则工作线程上阻塞执行直连
 * 缝方法"的最小形态(实现内部 withContext(IO) 复现旧 action 的工作线程执行)。
 */
fun runBlockingMarkConversationRead(
    ops: LegacyConversationOperations,
    conversationId: String,
) {
    runBlocking { ops.markConversationRead(conversationId) }
}
