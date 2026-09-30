package dev.bipinnatus.messaging.core.data

import android.content.Context
import android.database.sqlite.SQLiteException
import android.provider.Telephony.Sms
import dev.bipinnatus.messaging.core.domain.MessageState
import dev.bipinnatus.messaging.core.domain.TelephonySmsGateway
import dev.bipinnatus.messaging.core.domain.TelephonySmsGateway.IncomingSms
import dev.bipinnatus.messaging.core.domain.TelephonySmsGateway.SentSmsInsert
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * [TelephonySmsGateway] 的 ContentResolver 实现(phase-2 X3)。
 *
 * 每个方法的列组/容错/返回值语义都在 domain 接口 KDoc 里对照旧码行号锁定,本实现只做
 * ContentValues 组装(组装清单 = 接口 KDoc 的旧操作点)与 IO 调度;测试以
 * ShadowContentResolver 的语句记录做断言(TelephonySmsGatewayImplTest)。
 *
 * 无状态、可共享:ContentResolver 本身线程安全,Context 取 applicationContext。
 */
class TelephonySmsGatewayImpl(
    context: Context,
    private val ioDispatcher: CoroutineContext = Dispatchers.IO,
) : TelephonySmsGateway {

    private val appContext: Context = context.applicationContext

    override suspend fun insertInbox(message: IncomingSms): String? = withContext(ioDispatcher) {
        val values = android.content.ContentValues().apply {
            put(Sms.ADDRESS, message.address)
            put(Sms.BODY, message.body)
            message.dateSentMillis?.let { put(Sms.DATE_SENT, it) }
            message.protocol?.let { put(Sms.PROTOCOL, it) }
            message.subject?.let { put(Sms.SUBJECT, it) }
            message.replyPathPresent?.let { put(Sms.REPLY_PATH_PRESENT, if (it) 1 else 0) }
            message.serviceCenter?.let { put(Sms.SERVICE_CENTER, it) }
            message.errorCode?.let { put(Sms.ERROR_CODE, it) }
            put(Sms.READ, if (message.read) 1 else 0)
            put(Sms.SEEN, if (message.seen) 1 else 0)
            put(Sms.SUBSCRIPTION_ID, message.subId)
        }
        // 旧组包(SmsReceiver.java:120-135 + parseReceivedSmsMessage)不写 THREAD_ID /
        // DATE 之外的消息框语义;DATE 恒写(旧 deliverSmsMessages 恒置 Inbox.DATE)。
        values.put(Sms.DATE, message.dateMillis)

        try {
            appContext.contentResolver
                .insert(Sms.Inbox.CONTENT_URI, values)
                ?.toString()
        } catch (_: SQLiteException) {
            // 容错对照 MmsUtils.insertSmsMessage(MmsUtils.java:859-862)。
            null
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    override suspend fun insertSentMessage(message: SentSmsInsert): String? = withContext(ioDispatcher) {
        // 列组照 addMessageToUri(MmsUtils.java:827-852),含其"条件写列"规则:
        // STATUS 仅非 NONE 才写(:842-844)、TYPE 仅非 ALL 才写(:845-847;本方法恒
        // MESSAGE_TYPE_SENT)、THREAD_ID 仅非 -1 才写(:848-850,domain null 对应 -1)。
        val values = android.content.ContentValues().apply {
            put(Sms.ADDRESS, message.destination)
            put(Sms.DATE, message.dateMillis)
            // 发送路径硬编码 read=seen=1(MmsUtils.java:837-838)。
            put(Sms.READ, 1)
            put(Sms.SEEN, 1)
            // 旧码无条件 put SUBJECT(null → NULL 列,MmsUtils.java:839)。
            put(Sms.SUBJECT, message.subject)
            put(Sms.BODY, message.text)
            put(Sms.SUBSCRIPTION_ID, message.subId)
            if (message.telephonyStatus != TelephonySmsGateway.STATUS_NONE) {
                put(Sms.STATUS, message.telephonyStatus)
            }
            put(Sms.TYPE, Sms.MESSAGE_TYPE_SENT)
            message.threadId?.let { put(Sms.THREAD_ID, it) }
        }
        // 旧码插基础表 + TYPE 列(InsertNewMessageAction.java:308-314),不用 Sms.Sent URI。
        try {
            appContext.contentResolver
                .insert(Sms.CONTENT_URI, values)
                ?.toString()
        } catch (_: SQLiteException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    override suspend fun updateSmsSendingStatus(
        smsMessageUri: String,
        state: MessageState,
        dateSentMillis: Long,
    ): Boolean = withContext(ioDispatcher) {
        // state → TYPE 照 SendMessageAction.java:330-358;default 分支(草稿/入向)映射为
        // ALL 且跳过更新、视作成功(:355-362)。
        val type = when (state) {
            MessageState.OUTGOING_COMPLETE,
            MessageState.OUTGOING_DELIVERED,
            MessageState.OUTGOING_YET_TO_SEND,
            MessageState.OUTGOING_AWAITING_RETRY,
            MessageState.OUTGOING_SENDING,
            MessageState.OUTGOING_RESENDING,
            -> Sms.MESSAGE_TYPE_SENT

            MessageState.OUTGOING_FAILED,
            MessageState.OUTGOING_FAILED_EMERGENCY_NUMBER,
            -> Sms.MESSAGE_TYPE_FAILED

            else -> Sms.MESSAGE_TYPE_ALL
        }
        if (type == Sms.MESSAGE_TYPE_ALL) {
            return@withContext true
        }

        val values = android.content.ContentValues().apply {
            put(Sms.TYPE, type)
            put(Sms.DATE, dateSentMillis)
        }
        try {
            // 成功判定 = 影响行数 == 1(MmsUtils.updateSmsMessageSendingStatus,
            // MmsUtils.java:880-887)。
            appContext.contentResolver.update(smsUri(smsMessageUri), values, null, null) == 1
        } catch (_: SQLiteException) {
            false
        } catch (_: IllegalArgumentException) {
            false
        }
    }

    override suspend fun updateSmsDeliveryStatus(
        smsMessageUri: String?,
        telephonyStatus: Int,
        dateSentMillis: Long,
    ): Unit = withContext(ioDispatcher) {
        // null 地址 no-op(MmsUtils.java:1124-1126)。
        if (smsMessageUri != null) {
            val values = android.content.ContentValues().apply {
                put(Sms.STATUS, telephonyStatus)
                // minSdk 26 的 provider 恒有 date_sent 列(旧探针 hasSmsDateSentColumn
                // 恒真),直接写(旧无条件追加,MmsUtils.java:1128-1131)。
                put(Sms.DATE_SENT, dateSentMillis)
            }
            // 旧码不吞异常(ProcessDeliveryReportAction 路径),保持一致。
            appContext.contentResolver.update(smsUri(smsMessageUri), values, null, null)
        }
        Unit
    }

    override suspend fun markThreadRead(threadId: Long, beforeTimestampMillis: Long): Int =
        withContext(ioDispatcher) {
            val values = android.content.ContentValues().apply {
                put("read", 1)
                put("seen", 1) /* If you read it you saw it */
            }
            // 选择子照旧 String.format 拼接(MmsUtils.java:1312-1320):thread_id=? AND
            // date<=? AND read=0(已读行不重写)。
            val selection = THREAD_ID + "=" + threadId +
                " AND " + Sms.DATE + "<=" + beforeTimestampMillis +
                " AND " + Sms.READ + "=0"
            appContext.contentResolver.update(Sms.CONTENT_URI, values, selection, null)
        }

    /** smsMessageUri 以 String 承载;统一按 `content://sms` 解析(domain 无 Uri 类型)。 */
    private fun smsUri(smsMessageUri: String): android.net.Uri = android.net.Uri.parse(smsMessageUri)

    private companion object {
        /** 旧选择子里的 thread_id 列名(Sms.THREAD_ID,与旧 String.format 拼接一致)。 */
        const val THREAD_ID: String = "thread_id"
    }
}
