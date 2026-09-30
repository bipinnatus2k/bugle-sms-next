package dev.bipinnatus.messaging.core.data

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
internal class FakeTelephonyGateway : TelephonySmsGateway {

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

    private fun syncable(record: TelephonySmsGateway.TelephonySmsRecord): Boolean =
        record.type in SYNCABLE_TYPES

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

    private companion object {
        /** REMOTE_SMS_SELECTION 的类型集(MmsUtils.java:146-154)。 */
        val SYNCABLE_TYPES = setOf(1, 4, 6, 5, 2)

        const val TYPE_INBOX: Int = 1
    }
}
