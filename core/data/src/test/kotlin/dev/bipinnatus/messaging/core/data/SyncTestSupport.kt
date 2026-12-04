package dev.bipinnatus.messaging.core.data

import dev.bipinnatus.messaging.core.domain.SyncService
import dev.bipinnatus.messaging.core.domain.TelephonySmsGateway
import dev.bipinnatus.messaging.core.domain.TelephonySmsGateway.IncomingSms
import dev.bipinnatus.messaging.core.domain.TelephonySmsGateway.SentSmsInsert
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.CompletableDeferred

/**
 * 可拨动的测试时钟(X4:注入时钟的时间推进断言抓手)。
 */
internal class MutableClock(var nowMillis: Long) : Clock() {
    override fun getZone(): ZoneId = java.time.ZoneOffset.UTC
    override fun withZone(zone: ZoneId?): Clock = this
    override fun millis(): Long = nowMillis
    override fun instant(): Instant = Instant.ofEpochMilli(nowMillis)
}

/**
 * 引擎测试的 telephony 替身:内存行集 + 同款窗口/类型过滤语义(与
 * TelephonySmsGatewayImpl 的锁定契约一致,方法 KDoc 同源),写面方法不参与本票测试。
 *
 * [beforeQuery] 为每次 querySmsInWindow 前的挂起钩子(模拟"扫描期间外部插入/时钟推进"
 * 的真实竞态:旧栈里 ReceiveSmsMessageAction 与同步扫描并发),以及单飞测试的闸门。
 */
internal open class FakeTelephonyGateway : TelephonySmsGateway {

    val sms = mutableListOf<TelephonySmsGateway.TelephonySmsRecord>()

    /** 每次 querySmsInWindow 之前等待/执行(测试闸门或扫描期干扰)。 */
    var beforeQuery: (suspend () -> Unit)? = null

    /** 以 INBOX 行预置一条可同步消息(默认类型 = 收件,旧 REMOTE_SMS_SELECTION 命中)。 */
    fun seedInbox(uri: String, dateMillis: Long, body: String = "body-$uri") {
        sms += TelephonySmsGateway.TelephonySmsRecord(
            uri = uri,
            threadId = 1,
            address = "555-0100",
            body = body,
            dateMillis = dateMillis,
            dateSentMillis = null,
            type = TYPE_INBOX,
            status = -1,
            subId = 1,
            read = false,
            seen = false,
        )
    }

    override suspend fun querySmsInWindow(fromMillis: Long, toMillis: Long): List<TelephonySmsGateway.TelephonySmsRecord> {
        beforeQuery?.invoke()
        return sms
            .filter { syncable(it) && inWindow(it.dateMillis, fromMillis, toMillis) }
            .sortedByDescending { it.dateMillis }
    }

    override suspend fun countSmsInWindow(fromMillis: Long, toMillis: Long): Int =
        sms.count { syncable(it) && inWindow(it.dateMillis, fromMillis, toMillis) }

    // ---- MMS 读面(C2;X4 引擎测试的 SMS-only 替身恒返回空集 = 无 MMS 可同步)----

    /** C2:可拨动的 MMS 行集(X4 场景恒空;S6/C2 的 loop 测试用真实网关 + FakeTelephonyProvider)。 */
    val mms = mutableListOf<TelephonySmsGateway.MmsRecord>()

    override suspend fun queryMmsInWindow(fromMillis: Long, toMillis: Long): List<TelephonySmsGateway.MmsRecord> {
        beforeQuery?.invoke()
        return mms
            .filter { mmsSyncable(it) && inWindow(it.dateMillis, fromMillis, toMillis) }
            .sortedByDescending { it.dateMillis }
    }

    override suspend fun countMmsInWindow(fromMillis: Long, toMillis: Long): Int =
        mms.count { mmsSyncable(it) && inWindow(it.dateMillis, fromMillis, toMillis) }

    private fun syncable(record: TelephonySmsGateway.TelephonySmsRecord): Boolean =
        record.type in SYNCABLE_TYPES

    private fun mmsSyncable(record: TelephonySmsGateway.MmsRecord): Boolean =
        record.type in MMS_SYNCABLE_MSG_BOXES && record.mType in MMS_SYNCABLE_M_TYPES

    override suspend fun queryMmsParts(messageIds: List<Long>): List<TelephonySmsGateway.MmsPartRecord> =
        emptyList()

    override suspend fun queryMmsSenderAddress(mmsId: Long): String? = null

    /** C2:线程收件人(storeSms 会话编排的输入);X4 场景返回空 = unknown sender 兜底。 */
    override suspend fun getRecipientsByThread(threadId: Long): List<String> = emptyList()

    override suspend fun getOrCreateThreadId(recipient: String): Long =
        throw UnsupportedOperationException()

    /** S9/T3.1 多收件人形态:路由到单收件人(fake 面不产群发线程语义)。 */
    override suspend fun getOrCreateThreadId(recipients: List<String>): Long =
        recipients.firstOrNull()?.let { getOrCreateThreadId(it) } ?: -1L

    /** S9/T3.2 telephony 删行(fake 面无行可删)。 */
    override suspend fun deleteTelephonyMessage(uri: String): Int = 0

    private fun inWindow(dateMillis: Long, fromMillis: Long, toMillis: Long): Boolean =
        (fromMillis <= 0 || dateMillis >= fromMillis) && (toMillis <= 0 || dateMillis < toMillis)

    // ---- 写面:本票引擎测试不触达 ----
    override suspend fun insertInbox(message: IncomingSms): String =
        throw UnsupportedOperationException("X4 engine tests do not write telephony")

    override suspend fun insertSentMessage(message: SentSmsInsert): String =
        throw UnsupportedOperationException("X4 engine tests do not write telephony")

    override suspend fun updateSmsSendingStatus(
        smsMessageUri: String,
        state: dev.bipinnatus.messaging.core.domain.MessageState,
        dateSentMillis: Long,
    ): Boolean = throw UnsupportedOperationException("X4 engine tests do not write telephony")

    override suspend fun updateSmsDeliveryStatus(smsMessageUri: String?, telephonyStatus: Int, dateSentMillis: Long) =
        throw UnsupportedOperationException("X4 engine tests do not write telephony")

    override suspend fun markThreadRead(threadId: Long, beforeTimestampMillis: Long): Int =
        throw UnsupportedOperationException("X4 engine tests do not write telephony")

    override suspend fun deleteTelephonyThread(threadId: Long, cutoffTimestampMillis: Long): Int =
        throw UnsupportedOperationException("X4 engine tests do not write telephony")

    private companion object {
        /** REMOTE_SMS_SELECTION 的类型集(MmsUtils.java:146-154)。 */
        val SYNCABLE_TYPES = setOf(1, 4, 6, 5, 2)

        /** REMOTE_MMS_SELECTION 的 msg_box / m_type 集(MmsUtils.java:156-167)。 */
        val MMS_SYNCABLE_MSG_BOXES = setOf(1, 4, 2, 5)
        val MMS_SYNCABLE_M_TYPES = setOf(128, 130, 132)

        const val TYPE_INBOX: Int = 1
    }
}

/**
 * SyncAccess 打桩用记录替身(S12 起 MMS 接收/通道/占位测试共用;无 Hilt 图环境必须
 * testOverride,纪律同 [SyncAccess] KDoc)。需要时间戳断言的用例读 [insertedTimestamps]。
 */
internal class RecordingSyncService : SyncService {
    val insertedTimestamps = mutableListOf<Long>()
    override fun startSyncBatch(upperBoundTimestamp: Long) = Unit
    override fun onNewMessageInserted(timestamp: Long) {
        insertedTimestamps.add(timestamp)
    }
    override fun isBatchDirty(lowerBoundTimestamp: Long): Boolean = false
    override suspend fun shouldSync(full: Boolean, startTimestamp: Long): Boolean = false
    override fun complete() = Unit
    override fun isSyncing(): Boolean = false
    override fun isSyncing(upperBoundTimestamp: Long): Boolean = false
    override suspend fun delayUntilFullSync(startTimestamp: Long): Long = 0L
    override suspend fun hasFirstSyncCompleted(): Boolean = true
    override suspend fun resetLastSyncTimestamps() = Unit
    override fun observeInitialSyncPending(): kotlinx.coroutines.flow.Flow<Boolean> =
        kotlinx.coroutines.flow.flowOf(false)
    override suspend fun sync(full: Boolean, startTimestamp: Long) =
        dev.bipinnatus.messaging.core.domain.SyncResult(started = false)
}
