package dev.bipinnatus.messaging.core.data

import android.content.Context
import android.content.ContentUris
import android.database.sqlite.SQLiteException
import android.net.Uri
import android.provider.Telephony.Mms
import android.provider.Telephony.Sms
import dev.bipinnatus.messaging.core.data.sync.SyncMmsText
import dev.bipinnatus.messaging.core.data.sync.SyncPhoneCodec
import dev.bipinnatus.messaging.core.domain.MessageState
import dev.bipinnatus.messaging.core.domain.TelephonySmsGateway
import dev.bipinnatus.messaging.core.domain.TelephonySmsGateway.IncomingSms
import dev.bipinnatus.messaging.core.domain.TelephonySmsGateway.MmsPartRecord
import dev.bipinnatus.messaging.core.domain.TelephonySmsGateway.MmsRecord
import dev.bipinnatus.messaging.core.domain.TelephonySmsGateway.SentSmsInsert
import dev.bipinnatus.messaging.core.domain.TelephonySmsGateway.TelephonySmsRecord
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
            // Y4(接收链翻转):旧 action 解析线程 id 后随同一 ContentValues 落库
            // (ReceiveSmsMessageAction.java:88-89,W1c 特征测试锁定该列)。
            message.threadId?.let { put(Sms.THREAD_ID, it) }
        }
        // 旧组包(SmsReceiver.java:120-135 + parseReceivedSmsMessage)除 DATE 外的消息框
        // 语义全部在上方按"键存在才写"落列;DATE 恒写(旧 deliverSmsMessages 恒置
        // Inbox.DATE)。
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
            val smsCount = appContext.contentResolver.update(Sms.CONTENT_URI, values, selection, null)
            // MMS 同型腿(MmsUtils.java:1322-1327;date 列为秒):S12 会话级标已读消费,
            // 旧 updateSmsReadStatus 本就双表——X3 按票面只做 SMS 侧,此处补齐收口。
            val mmsSelection = Mms.THREAD_ID + "=" + threadId +
                " AND " + Mms.DATE + "<=" + (beforeTimestampMillis / 1000L) +
                " AND " + Mms.READ + "=0"
            appContext.contentResolver.update(Mms.CONTENT_URI, values, mmsSelection, null)
            smsCount
        }

    override suspend fun deleteTelephonyThread(threadId: Long, cutoffTimestampMillis: Long): Int =
        withContext(ioDispatcher) {
            val threadUri = ContentUris.withAppendedId(android.provider.Telephony.Threads.CONTENT_URI, threadId)
            if (cutoffTimestampMillis < Long.MAX_VALUE) {
                // 照旧 Sms.DATE 列名 + 占位符选择子(MmsUtils.java:759-762;Threads 删行走
                // mms-sms 联合级联)。
                appContext.contentResolver.delete(
                    threadUri,
                    Sms.DATE + "<=?",
                    arrayOf(cutoffTimestampMillis.toString()),
                )
            } else {
                appContext.contentResolver.delete(threadUri, null, null) // :763-765
            }
        }

    // ---------------------------------------------------------------------------
    // 读面(phase-2 X4;语义与哨兵规则的锁定在 domain 接口 KDoc,实现只拼查询)
    // ---------------------------------------------------------------------------

    override suspend fun querySmsInWindow(fromMillis: Long, toMillis: Long): List<TelephonySmsRecord> =
        withContext(ioDispatcher) {
            val cursor = appContext.contentResolver.query(
                Sms.CONTENT_URI,
                SYNC_PROJECTION,
                syncSelection(fromMillis, toMillis),
                null,
                ORDER_BY_DATE_DESC,
            ) ?: return@withContext emptyList()
            // 旧远端光标对 null cursor 直接抛 RuntimeException 取消同步
            // (SyncCursorPair.java:451-455);读失败(异常)向上传播由引擎按 SYNC_FAILED
            // 路径终局。null 返回值在 Robolectric/真实 provider 上均对应"无 provider",
            // 旧码视为需要取消的异常态——这里按空窗口处理并在 KDoc 登记(无行可同步,
            // 引擎的计数检查会得出与旧一致的判定;真实设备上 READ_SMS 已授权时不会发生)。
            cursor.use { c ->
                val records = ArrayList<TelephonySmsRecord>(c.count)
                while (c.moveToNext()) {
                    records.add(
                        TelephonySmsGateway.TelephonySmsRecord(
                            // 旧 mUri = content://sms/<_id>(DatabaseMessages.SmsMessage.get)。
                            uri = android.content.ContentUris
                                .withAppendedId(Sms.CONTENT_URI, c.getLong(0))
                                .toString(),
                            threadId = c.getLong(1),
                            address = c.getString(2),
                            body = c.getString(3),
                            dateMillis = c.getLong(4),
                            dateSentMillis = if (c.isNull(5)) null else c.getLong(5),
                            type = c.getInt(6),
                            status = c.getInt(7),
                            subId = c.getInt(8),
                            read = c.getInt(9) == 1,
                            seen = c.getInt(10) == 1,
                        ),
                    )
                }
                records
            }
        }

    override suspend fun countSmsInWindow(fromMillis: Long, toMillis: Long): Int =
        withContext(ioDispatcher) {
            val cursor = appContext.contentResolver.query(
                Sms.CONTENT_URI,
                COUNT_PROJECTION,
                syncSelection(fromMillis, toMillis),
                null,
                null,
            ) ?: return@withContext 0
            cursor.use { c -> if (c.moveToFirst()) c.getInt(0) else 0 }
        }

    // ---------------------------------------------------------------------------
    // MMS 读面(S6/C2;语义锁定在 domain 接口 KDoc,实现只拼查询/换算/解码)
    // ---------------------------------------------------------------------------

    override suspend fun queryMmsInWindow(fromMillis: Long, toMillis: Long): List<MmsRecord> =
        withContext(ioDispatcher) {
            val cursor = appContext.contentResolver.query(
                Mms.CONTENT_URI,
                MMS_PROJECTION,
                mmsSyncSelection(fromMillis, toMillis),
                null,
                ORDER_BY_DATE_DESC,
            ) ?: return@withContext emptyList()
            // null cursor 的处置与 querySmsInWindow 同注记(旧 :466-470 视 null 为需取消;
            // 这里按空窗口处理,计数检查会得出与旧一致的判定,登记见 X4 读面 KDoc)。
            cursor.use { c ->
                val records = ArrayList<MmsRecord>(c.count)
                while (c.moveToNext()) {
                    records.add(
                        MmsRecord(
                            // 旧 mUri = content://mms/<_id>(DatabaseMessages.MmsMessage.load :364)。
                            uri = ContentUris.withAppendedId(Mms.CONTENT_URI, c.getLong(0)).toString(),
                            id = c.getLong(0),
                            type = c.getInt(1),
                            // 主题取原始列值,解码留在落库侧(接口 KDoc 注记)。
                            subject = c.getString(2),
                            subjectCharset = c.getInt(3),
                            messageSize = c.getLong(4),
                            // MMS db 时刻为秒,旧 load :348-349 乘 1000。
                            dateMillis = c.getLong(5) * 1000L,
                            sentMillis = c.getLong(6) * 1000L,
                            threadId = c.getLong(7),
                            priority = c.getInt(8),
                            read = c.getInt(10) == 1,
                            seen = c.getInt(11) == 1,
                            contentLocation = c.getString(12),
                            transactionId = c.getString(13),
                            mType = c.getInt(14),
                            expirySeconds = c.getLong(15),
                            responseStatus = c.getInt(16),
                            retrieveStatus = c.getInt(17),
                            subId = c.getInt(18),
                        ),
                    )
                }
                records
            }
        }

    override suspend fun countMmsInWindow(fromMillis: Long, toMillis: Long): Int =
        withContext(ioDispatcher) {
            val cursor = appContext.contentResolver.query(
                Mms.CONTENT_URI,
                COUNT_PROJECTION,
                mmsSyncSelection(fromMillis, toMillis),
                null,
                null,
            ) ?: return@withContext 0
            cursor.use { c -> if (c.moveToFirst()) c.getInt(0) else 0 }
        }

    override suspend fun queryMmsParts(messageIds: List<Long>): List<MmsPartRecord> =
        withContext(ioDispatcher) {
            val out = ArrayList<MmsPartRecord>()
            // 分批照旧 MAX_IDS_PER_QUERY = 128(SyncMessagesAction.loadMmsParts :521-522,
            // MmsUtils.java:1163)。
            for (chunk in messageIds.chunked(MAX_IDS_PER_QUERY)) {
                // 排除 SMIL + mid IN (...)(旧 :524-530,占位符化同语义)。
                val selection = Mms.Part.CONTENT_TYPE + " != ? AND " + Mms.Part.MSG_ID +
                    " IN (" + chunk.joinToString(",") { "?" } + ")"
                // 占位符序:ct != ? 在前(SMIL 字面量),IN 列表随后(消息 id)。
                val args =
                    (listOf(APP_SMIL_CONTENT_TYPE) + chunk.map { it.toString() }).toTypedArray()
                val cursor = appContext.contentResolver.query(
                    MMS_PART_CONTENT_URI,
                    MMS_PART_PROJECTION,
                    selection,
                    args,
                    null,
                ) ?: continue
                cursor.use { c ->
                    while (c.moveToNext()) {
                        val partId = c.getLong(0)
                        out.add(
                            MmsPartRecord(
                                partId = partId,
                                messageId = c.getLong(1),
                                charset = c.getInt(2),
                                contentType = c.getString(3),
                                text = c.getString(4),
                                // 旧 getDataUri :758-760 = content://mms/part/<_id>。
                                dataUri = Uri.withAppendedPath(MMS_PART_CONTENT_URI, partId.toString())
                                    .toString(),
                            ),
                        )
                    }
                }
            }
            out
        }

    override suspend fun queryMmsSenderAddress(mmsId: Long): String? = withContext(ioDispatcher) {
        // 旧 MmsUtils.getMmsSender 的群发腿(MmsUtils.java:1468-1483):查
        // content://mms/<id>/addr,type = FROM(137),MmsAddr 语义解码。
        val uri = Uri.withAppendedPath(ContentUris.withAppendedId(Mms.CONTENT_URI, mmsId), "addr")
        val cursor = appContext.contentResolver.query(
            uri,
            arrayOf(Mms.Addr.ADDRESS, Mms.Addr.CHARSET),
            Mms.Addr.TYPE + "=" + TelephonySmsGateway.MMS_ADDR_TYPE_FROM,
            null,
            null,
        ) ?: return@withContext null
        cursor.use { c ->
            if (!c.moveToFirst()) return@withContext null
            // MmsAddr.get(DatabaseMessages.java:894-903):address 以 ISO_8859_1 存储,
            // 按行内 charset 列解码还原。
            val raw = c.getString(0) ?: return@withContext null
            SyncMmsText.decodeSubject(raw, c.getInt(1))
        }
    }

    override suspend fun getRecipientsByThread(threadId: Long): List<String> = withContext(ioDispatcher) {
        // 旧 getRawRecipientIdsForThread(MmsUtils.java:713-732):threadId <= 0 直接无收件人。
        if (threadId <= 0) return@withContext emptyList()
        val cursor = appContext.contentResolver.query(
            ALL_THREADS_URI,
            RECIPIENTS_PROJECTION,
            "_id=?",
            arrayOf(threadId.toString()),
            null,
        ) ?: return@withContext emptyList()
        val spaceSepIds = cursor.use { c ->
            if (c.moveToFirst()) c.getString(1) else null
        }
        if (spaceSepIds.isNullOrEmpty()) return@withContext emptyList()
        // 逐个 canonical-address 取地址;空地址跳过(旧 getAddresses,MmsUtils.java:737-772)。
        val numbers = ArrayList<String>()
        for (id in spaceSepIds.split(" ")) {
            val longId = id.toLongOrNull() ?: continue
            if (longId < 0) continue
            val address = runCatching {
                appContext.contentResolver.query(
                    ContentUris.withAppendedId(SINGLE_CANONICAL_ADDRESS_URI, longId),
                    null, null, null, null,
                )?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
            }.getOrNull()
            if (!address.isNullOrEmpty()) {
                numbers.add(address)
            }
        }
        numbers
    }

    override suspend fun getOrCreateThreadId(recipient: String): Long = withContext(ioDispatcher) {
        // 旧 MmsSmsUtils.Threads.getOrCreateThreadId(context, recipient),MmsSmsUtils.java:
        // 168-209:邮箱先剥 `Name <addr>` 外壳(:184-190),查 threadID Uri 取首行 _id;
        // null 游标/空结果 → IllegalArgumentException(:207-209)。
        val address = if (SyncPhoneCodec.isEmailAddress(recipient)) {
            SyncPhoneCodec.extractAddrSpec(recipient)
        } else {
            recipient
        }
        val uri = Uri.parse("content://mms-sms/threadID")
            .buildUpon()
            .appendQueryParameter("recipient", address)
            .build()
        val threadId = try {
            appContext.contentResolver.query(
                uri,
                arrayOf("_id"),
                null, null, null,
            )?.use { cursor -> if (cursor.moveToFirst()) cursor.getLong(0) else null }
        } catch (_: SQLiteException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }
        threadId ?: throw IllegalArgumentException("Unable to find or allocate a thread ID.")
    }

    override suspend fun getOrCreateThreadId(recipients: List<String>): Long =
        withContext(ioDispatcher) {
            // S9/T3.1:多收件人形态(旧 MmsUtils.getOrCreateThreadId(context, recipientList);
            // content://mms-sms/threadID 逐收件人 recipient 参数)。失败按旧返回 -1
            // (发送链的 threadId<0 腿;单收件人重载抛 IAE 是接收链语义,两形态各自保形)。
            if (recipients.isEmpty()) return@withContext -1L
            val uri = Uri.parse("content://mms-sms/threadID").buildUpon().apply {
                recipients.forEach { appendQueryParameter("recipient", it) }
            }.build()
            try {
                appContext.contentResolver.query(
                    uri,
                    arrayOf("_id"),
                    null, null, null,
                )?.use { cursor -> if (cursor.moveToFirst()) cursor.getLong(0) else -1L } ?: -1L
            } catch (_: SQLiteException) {
                -1L
            } catch (_: IllegalArgumentException) {
                -1L
            }
        }

    override suspend fun deleteTelephonyMessage(uri: String): Int = withContext(ioDispatcher) {
        // S9/T3.2:旧 MmsUtils.deleteMessage(MmsUtils.kt:771-774)。
        appContext.contentResolver.delete(Uri.parse(uri), null, null)
    }

    /**
     * 远端同步选择子(SyncCursorPair.java:92-97 的拼装规则):
     * 类型过滤(REMOTE_SMS_SELECTION,MmsUtils.java:146-154,排除草稿)+
     * 窗口(getTimeConstrainedQuery,SyncCursorPair.java:579-594:**from > 0** 才加
     * `date>=`、**to > 0** 才加 `date<`;数值字面量直拼,与旧同款)。
     */
    private fun syncSelection(fromMillis: Long, toMillis: Long): String {
        val sb = StringBuilder(SYNCABLE_TYPES_SELECTION)
        if (fromMillis > 0) {
            sb.append(" AND ").append(Sms.DATE).append(">=").append(fromMillis)
        }
        if (toMillis > 0) {
            sb.append(" AND ").append(Sms.DATE).append("<").append(toMillis)
        }
        return sb.toString()
    }

    /**
     * 远端 MMS 同步选择子(SyncCursorPair.java:98-103 的拼装规则):类型过滤
     * (REMOTE_MMS_SELECTION,MmsUtils.java:156-167)+ 窗口——**毫秒→秒换算**
     * ((bound < 0) ? bound : (bound + 999) / 1000,SyncCursorPair.java:101-102),
     * 再按 `> 0` 哨兵生成 `date >= / <`(MMS 的 date 列为秒)。
     */
    private fun mmsSyncSelection(fromMillis: Long, toMillis: Long): String {
        val fromSeconds = toMmsSecondsBound(fromMillis)
        val toSeconds = toMmsSecondsBound(toMillis)
        val sb = StringBuilder(MMS_SYNCABLE_TYPES_SELECTION)
        if (fromSeconds > 0) {
            sb.append(" AND ").append(Mms.DATE).append(">=").append(fromSeconds)
        }
        if (toSeconds > 0) {
            sb.append(" AND ").append(Mms.DATE).append("<").append(toSeconds)
        }
        return sb.toString()
    }

    /** 毫秒界 → 秒界(SyncCursorPair.java:101-102:负哨兵直通,其余上取整)。 */
    private fun toMmsSecondsBound(bound: Long): Long =
        if (bound < 0) bound else (bound + 999) / 1000


    /** smsMessageUri 以 String 承载;统一按 `content://sms` 解析(domain 无 Uri 类型)。 */
    private fun smsUri(smsMessageUri: String): android.net.Uri = android.net.Uri.parse(smsMessageUri)

    private companion object {
        /** 旧选择子里的 thread_id 列名(Sms.THREAD_ID,与旧 String.format 拼接一致)。 */
        const val THREAD_ID: String = "thread_id"

        /** 远端排序照旧 `date DESC`(SyncCursorPair.java:325 ORDER_BY_DATE_DESC)。 */
        const val ORDER_BY_DATE_DESC: String = "date DESC"

        /**
         * 可同步 SMS 类型过滤,数值 = REMOTE_SMS_SELECTION 的展开
         * (MmsUtils.java:146-154:INBOX=1, OUTBOX=4, QUEUED=6, FAILED=5, SENT=2;
         * "Sync all remote messages apart from drafts")。
         */
        const val SYNCABLE_TYPES_SELECTION: String = "(" + Sms.TYPE + " IN (1, 4, 6, 5, 2))"

        /**
         * 读面投影(X4;列序对应 querySmsInWindow 的取列下标):
         * _id/thread_id/address/body/date/date_sent/type/status/sub_id/read/seen。
         */
        val SYNC_PROJECTION: Array<String> = arrayOf(
            Sms._ID,
            Sms.THREAD_ID,
            Sms.ADDRESS,
            Sms.BODY,
            Sms.DATE,
            Sms.DATE_SENT,
            Sms.TYPE,
            Sms.STATUS,
            Sms.SUBSCRIPTION_ID,
            Sms.READ,
            Sms.SEEN,
        )

        /** 计数投影照旧 `count()`(SyncCursorPair.java:596 COUNT_PROJECTION)。 */
        val COUNT_PROJECTION: Array<String> = arrayOf("count()")

        // ---- MMS 读面常量(S6/C2)----

        /**
         * 可同步 MMS 类型过滤,数值 = REMOTE_MMS_SELECTION 的展开(MmsUtils.java:156-167):
         * msg_box IN (INBOX=1, OUTBOX=4, SENT=2, FAILED=5) 且
         * m_type IN (SEND_REQ=128, NOTIFICATION_IND=130, RETRIEVE_CONF=132)。
         */
        const val MMS_SYNCABLE_TYPES_SELECTION: String =
            "((" + Mms.MESSAGE_BOX + " IN (1, 4, 2, 5)) AND (" + Mms.MESSAGE_TYPE + " IN (128, 130, 132)))"

        /**
         * MMS 读面投影(列序对应 queryMmsInWindow 的取列下标)= DatabaseMessages.MmsMessage
         * 投影(DatabaseMessages.java:272-300):_id/msg_box/sub/sub_cs/m_size/date/
         * date_sent/thread_id/pri/st/read/seen/ct_l/tr_id/m_type/exp/resp_st/retr_st/sub_id。
         */
        val MMS_PROJECTION: Array<String> = arrayOf(
            Mms._ID,
            Mms.MESSAGE_BOX,
            Mms.SUBJECT,
            Mms.SUBJECT_CHARSET, // = "sub_cs"(C2 勘记 4:缩写陷阱)。
            Mms.MESSAGE_SIZE,
            Mms.DATE,
            Mms.DATE_SENT,
            Mms.THREAD_ID,
            Mms.PRIORITY,
            Mms.STATUS,
            Mms.READ,
            Mms.SEEN,
            Mms.CONTENT_LOCATION,
            Mms.TRANSACTION_ID,
            Mms.MESSAGE_TYPE,
            Mms.EXPIRY,
            Mms.RESPONSE_STATUS,
            Mms.RETRIEVE_STATUS,
            Mms.SUBSCRIPTION_ID,
        )

        /** `content://mms/part`(旧 MmsUtils.MMS_PART_CONTENT_URI,MmsUtils.java:1388)。 */
        val MMS_PART_CONTENT_URI: Uri = Uri.parse("content://mms/part")

        /**
         * 部件投影 = DatabaseMessages.MmsPart.PROJECTION 五列(DatabaseMessages.java:533-539);
         * 注意 charset 列名是缩写 "chset"(Mms.Part.CHARSET)。
         */
        val MMS_PART_PROJECTION: Array<String> = arrayOf(
            Mms.Part._ID,
            Mms.Part.MSG_ID,
            Mms.Part.CHARSET,
            Mms.Part.CONTENT_TYPE,
            Mms.Part.TEXT,
        )

        /** `content://mms-sms/conversations?simple=true`(旧 ALL_THREADS_URI,MmsUtils.java:692-693)。 */
        val ALL_THREADS_URI: Uri = Uri.parse("content://mms-sms/conversations")
            .buildUpon()
            .appendQueryParameter("simple", "true")
            .build()

        /** `content://mms-sms/canonical-address`(旧 SINGLE_CANONICAL_ADDRESS_URI,MmsUtils.java:734-735)。 */
        val SINGLE_CANONICAL_ADDRESS_URI: Uri = Uri.parse("content://mms-sms/canonical-address")

        /** threads 投影(旧 RECIPIENTS_PROJECTION,MmsUtils.java:695-698;取列 1 = recipient_ids)。 */
        val RECIPIENTS_PROJECTION: Array<String> = arrayOf("_id", "recipient_ids")

        /** 部件/查询分批上限(MmsUtils.MAX_IDS_PER_QUERY,MmsUtils.java:1163)。 */
        const val MAX_IDS_PER_QUERY: Int = 128

        /** SMIL 部件类型字面量(旧 ContentType.APP_SMIL,排除子句用;MmsUtils.java:1425-1428)。 */
        const val APP_SMIL_CONTENT_TYPE: String = "application/smil"
    }
}
