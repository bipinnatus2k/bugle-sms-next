package dev.bipinnatus.messaging.core.data.queue

import android.content.Context
import dev.bipinnatus.messaging.core.data.datastore.SubscriptionDataStore
import dev.bipinnatus.messaging.core.domain.QueueRetryCounter

/**
 * [QueueRetryCounter] 的 **MMS 车道**实现(V 评审修复):per-subId 落
 * [SubscriptionDataStore] 的独立键 KEY_MMS_RETRY_COUNT = "buglesub_mms_retry"(文件
 * `buglesub_<subId>`;键名已登记 X3 键清单,migration-notes/phase2/x3-report.md §4)。
 *
 * 与 [SubscriptionRetryCounter](SMS 车道账本,键 "buglesub_process_pending_retry")
 * **分账**:旧码与 Z2 引擎此前发送/下载共享单账本(getNextRetry/setRetry,
 * ProcessPendingMessagesAction.java:180-191),任一车道成功 reset 即清掉对方退避档位
 * (跨车道互踩)。分账后 MMS 发送/下载的退避与预算独立于 SMS 的退避演进。
 * 键为新增(legacy 无对应),语义对齐旧 getNextRetry/setRetry 的读加写/清零。
 *
 * 生产装配(Y3 Hilt)以 context 单例构造;测试注入内存假实现(引擎测试不落盘)。
 */
class MmsRetryCounter(context: Context) : QueueRetryCounter {

    private val appContext: Context = context.applicationContext

    override suspend fun get(subId: Int): Int =
        store(subId).getMmsRetryCount()

    override suspend fun increment(subId: Int): Int {
        val store = store(subId)
        val next = store.getMmsRetryCount() + 1
        store.setMmsRetryCount(next)
        return next
    }

    override suspend fun reset(subId: Int) {
        store(subId).setMmsRetryCount(SubscriptionDataStore.RETRY_COUNT_DEFAULT)
    }

    private fun store(subId: Int): SubscriptionDataStore =
        SubscriptionDataStore.create(appContext, subId)
}
