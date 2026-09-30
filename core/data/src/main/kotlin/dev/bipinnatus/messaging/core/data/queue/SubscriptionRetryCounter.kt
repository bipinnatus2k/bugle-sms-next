package dev.bipinnatus.messaging.core.data.queue

import android.content.Context
import dev.bipinnatus.messaging.core.data.datastore.SubscriptionDataStore
import dev.bipinnatus.messaging.core.domain.QueueRetryCounter

/**
 * [QueueRetryCounter] 的 DataStore 实现(phase-3 Y2):per-subId 落
 * [SubscriptionDataStore](文件 `buglesub_<subId>`,键
 * KEY_PROCESS_PENDING_RETRY_COUNT = "buglesub_process_pending_retry")——
 * **键名/文件名对齐 X3**(SubscriptionDataStore.kt 的骨架键;语义对齐旧
 * BugleSubscriptionPrefs 的 getNextRetry/setRetry,ProcessPendingMessagesAction.java:180-191)。
 *
 * 生产装配(Y3 Hilt)以 context 单例构造;测试注入内存假实现(引擎测试不落盘)。
 */
class SubscriptionRetryCounter(context: Context) : QueueRetryCounter {

    private val appContext: Context = context.applicationContext

    override suspend fun get(subId: Int): Int =
        store(subId).getProcessPendingRetryCount()

    override suspend fun increment(subId: Int): Int {
        val store = store(subId)
        val next = store.getProcessPendingRetryCount() + 1
        store.setProcessPendingRetryCount(next)
        return next
    }

    override suspend fun reset(subId: Int) {
        store(subId).setProcessPendingRetryCount(SubscriptionDataStore.RETRY_COUNT_DEFAULT)
    }

    private fun store(subId: Int): SubscriptionDataStore =
        SubscriptionDataStore.create(appContext, subId)
}
