package dev.bipinnatus.messaging.core.data.mms

import android.content.Context
import android.net.Uri
import android.provider.Telephony.Mms
import android.support.v7.mms.pdu.PduHeaders
import android.util.Log

/**
 * telephony `mms` 表镜像操作面(Z2,MMS 引擎通道的 telephony-first 不变式载体)。
 * 与 SMS 侧的 [dev.bipinnatus.messaging.core.domain.TelephonySmsGateway] 同型:实现
 * 即 ContentResolver 薄封装,语义逐条锚定旧 MmsUtils/ProcessDownloadedMmsAction 的
 * 调用点(行号见各方法 KDoc);SQLiteException/IllegalArgumentException 容错面照抄
 * SqliteWrapper/MmsUtils 的 catch-and-log(不炸调用方)。
 *
 * PDU 落库(PduPersister.persist)不在本面——经 Z1 的 PduPersisterBridge 接缝。
 */
interface MmsTelephonyGateway {

    /**
     * 清通知行的 STATUS 列(下载分派时;旧 MmsUtils.clearMmsStatus,MmsUtils.java:1835-1843
     * ——"Messaging application can leave invalid values in STATUS field"的清理)。
     */
    fun clearMmsStatus(uri: String?)

    /**
     * 更新发送中 MMS 的 box/date(旧 MmsUtils.updateMmsMessageSendingStatus,
     * MmsUtils.java:956-977;box 映射 = SendMessageAction.updateMessageAndStatus
     * :359-384,见 SendQueueEngine)。@return 影响行数 == 1(旧码同判定)。
     */
    fun updateMmsSendingStatus(uri: String, box: Int, timestampMillis: Long): Boolean

    /**
     * M-Send.conf 回写:RESPONSE_STATUS + MESSAGE_ID(Iso 串)(旧 MmsUtils
     * .updateSentMmsMessageStatus,MmsUtils.java:1804-1833 的 update 段)。
     */
    fun updateSentMmsStatus(uri: String, responseStatus: Int, messageIdIso: String?)

    /**
     * M-Retrieve.conf 回写通知行的 RETRIEVE_STATUS(旧 insertDownloadedMessageAndSendResponse
     * 的 update 段,MmsUtils.java:1669-1672)。
     */
    fun updateRetrieveStatus(notificationUri: String, retrieveStatus: Int)

    /**
     * 收到消息落库后的 DATE/TRANSACTION_ID/EXPIRY 回写(旧 MmsUtils
     * .insertReceivedMmsMessage 的 update 段,MmsUtils.java:934-941——DATE 用本地时刻
     * 而非 PDU 时刻,TID/EXPIRY 取自通知以支撑 wap push 去重)。
     */
    fun updateReceivedMmsMeta(
        uri: String,
        dateSeconds: Long,
        transactionId: String?,
        expirySeconds: Long,
    )

    /** 发送 persist 后的 READ/SEEN=1(旧 MmsUtils.insertSendReq 的 update 段,MmsUtils.java:910-913)。 */
    fun markSentRowReadSeen(uri: String)

    /** telephony 行删除(下载成功后删通知行;旧 SqliteWrapper.delete,ProcessDownloadedMmsAction.java:427-429)。 */
    fun delete(uri: String?)

    /**
     * wap push 去重查询(旧 MmsUtils.getDupNotifications,MmsUtils.java:1849-1885 的
     * 等价物)。null transactionId → 0(旧码直接返回 null = 不重复)。
     *
     * selection = [MmsTelephonyGatewayImpl.DUP_NOTIFICATION_QUERY_SELECTION],与旧资产
     * MmsUtils.java:1850-1851 的真实原句逐字符一致(括号平衡)。**V 评审回归修复**:
     * Z2 移植时误抄为少右括号的病态串(解析形如 `((m_type=?) OR (m_type=?) AND (exp>?) AND
     * (tr_id=?`,缺 `m_type=?))` 的右括号;误把 MmsUtils.java:1846 注释行的失衡括号当成了
     * 常量本体),SQLite 编译必败 → catch 归 0 → 去重静默禁用;现按真实原句对齐,防漂移
     * 测试钉死两串(MmsTelephonyGatewayDedupSqlTest;解析后列名 = m_type/exp/tr_id,
     * 1846 注释里的 `t_id` 是注释者简写,实际常量 TRANSACTION_ID = "tr_id")。
     */
    fun queryDupNotificationCount(transactionId: String?, nowSeconds: Long): Int
}

/** [MmsTelephonyGateway] 的 ContentResolver 实现(X3 TelephonySmsGatewayImpl 同款纪律)。 */
class MmsTelephonyGatewayImpl(private val context: Context) : MmsTelephonyGateway {

    private val resolver get() = context.applicationContext.contentResolver

    override fun clearMmsStatus(uri: String?) {
        if (uri == null) return
        try {
            val values = android.content.ContentValues(1)
            values.putNull(Mms.STATUS)
            resolver.update(Uri.parse(uri), values, null, null)
        } catch (e: Exception) {
            Log.w(TAG, "clearMmsStatus failed for $uri", e)
        }
    }

    override fun updateMmsSendingStatus(uri: String, box: Int, timestampMillis: Long): Boolean {
        return try {
            val values = android.content.ContentValues(2)
            values.put(Mms.MESSAGE_BOX, box)
            values.put(Mms.DATE, timestampMillis / 1000L) // MmsUtils.java:962(秒精度)
            resolver.update(Uri.parse(uri), values, null, null) == 1
        } catch (e: Exception) {
            Log.w(TAG, "updateMmsSendingStatus failed for $uri", e)
            false
        }
    }

    override fun updateSentMmsStatus(uri: String, responseStatus: Int, messageIdIso: String?) {
        try {
            val values = android.content.ContentValues(2)
            values.put(Mms.RESPONSE_STATUS, responseStatus)
            if (!messageIdIso.isNullOrEmpty()) {
                values.put(Mms.MESSAGE_ID, messageIdIso)
            }
            resolver.update(Uri.parse(uri), values, null, null)
        } catch (e: Exception) {
            Log.w(TAG, "updateSentMmsStatus failed for $uri", e)
        }
    }

    override fun updateRetrieveStatus(notificationUri: String, retrieveStatus: Int) {
        try {
            val values = android.content.ContentValues(1)
            values.put(Mms.RETRIEVE_STATUS, retrieveStatus)
            resolver.update(Uri.parse(notificationUri), values, null, null)
        } catch (e: Exception) {
            Log.w(TAG, "updateRetrieveStatus failed for $notificationUri", e)
        }
    }

    override fun updateReceivedMmsMeta(
        uri: String,
        dateSeconds: Long,
        transactionId: String?,
        expirySeconds: Long,
    ) {
        try {
            val values = android.content.ContentValues(3)
            values.put(Mms.DATE, dateSeconds)
            values.put(Mms.TRANSACTION_ID, transactionId)
            values.put(Mms.EXPIRY, expirySeconds)
            resolver.update(Uri.parse(uri), values, null, null)
        } catch (e: Exception) {
            // 时间更新失败忽略(旧 insertReceivedMmsMessage 的 SQLiteException 分支,MmsUtils.java:948-950)
            Log.w(TAG, "updateReceivedMmsMeta failed for $uri", e)
        }
    }

    override fun markSentRowReadSeen(uri: String) {
        try {
            val values = android.content.ContentValues(1)
            values.put(Mms.READ, 1)
            values.put(Mms.SEEN, 1)
            resolver.update(Uri.parse(uri), values, null, null)
        } catch (e: Exception) {
            Log.w(TAG, "markSentRowReadSeen failed for $uri", e)
        }
    }

    override fun delete(uri: String?) {
        if (uri == null) return
        try {
            resolver.delete(Uri.parse(uri), null, null)
        } catch (e: Exception) {
            Log.w(TAG, "delete failed for $uri", e)
        }
    }

    override fun queryDupNotificationCount(transactionId: String?, nowSeconds: Long): Int {
        if (transactionId == null) return 0 // 旧码 rawTransactionId == null 直接返回(null)
        // DUP_NOTIFICATION_QUERY_SELECTION(MmsUtils.java:1849-1851)的真实原句,逐字符
        // 对齐(括号平衡;V 评审修复的误抄回归见接口 KDoc)。
        val selection = DUP_NOTIFICATION_QUERY_SELECTION
        return try {
            resolver.query(
                Mms.CONTENT_URI,
                arrayOf(Mms._ID),
                selection,
                arrayOf(
                    PduHeaders.MESSAGE_TYPE_NOTIFICATION_IND.toString(),
                    PduHeaders.MESSAGE_TYPE_RETRIEVE_CONF.toString(),
                    nowSeconds.toString(),
                    transactionId,
                ),
                null,
            )?.use { it.count } ?: 0
        } catch (e: Exception) {
            // 旧码 catch SQLiteException → null(视为不重复);此处含 Robolectric 对
            // 病态 SQL 的同型异常,语义一致。
            Log.w(TAG, "queryDupNotifications failed", e)
            0
        }
    }

    companion object {
        private const val TAG = "MmsTelephonyGateway"

        /**
         * wap push 去重 selection = 旧 MmsUtils.DUP_NOTIFICATION_QUERY_SELECTION 的
         * **真实原句**(MmsUtils.java:1850-1851 逐字符,与旧码同引用 Mms.* 常量;
         * 解析后 `((m_type=?) OR (m_type=?)) AND (exp>?) AND (tr_id=?)`,括号平衡)。
         * internal 供防漂移测试(MmsTelephonyGatewayDedupSqlTest)与摘录常量直验。
         */
        internal val DUP_NOTIFICATION_QUERY_SELECTION: String =
            "((" + Mms.MESSAGE_TYPE + "=?) OR (" + Mms.MESSAGE_TYPE + "=?)) AND (" +
                Mms.EXPIRY + ">?) AND (" + Mms.TRANSACTION_ID + "=?)"
    }
}
