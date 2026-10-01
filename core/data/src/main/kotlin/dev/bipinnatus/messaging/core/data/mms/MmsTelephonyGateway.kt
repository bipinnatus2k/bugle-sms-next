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
     * **资产 quirk 忠实保留**:旧码的 DUP_NOTIFICATION_QUERY_SELECTION 括号不平衡
     * (:1850-1851 逐字符:`((m_type=?) OR (m_type=?) AND (exp>?) AND (t_id=?)`),
     * SQLite 编译必败 → 旧码 catch SQLiteException 返回 null = "不重复"。本实现
     * 原样照抄该串,行为面逐字节等价(去重查询恒不命中,异常被吞);z2-report 登记
     * 此 quirk,不在翻转票内"顺手修复"(等价翻转纪律)。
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
        // DUP_NOTIFICATION_QUERY_SELECTION(MmsUtils.java:1849-1851)逐字符照抄
        // (含括号不平衡 quirk,见接口 KDoc)。
        val selection =
            "((" + Mms.MESSAGE_TYPE + "=?) OR (" + Mms.MESSAGE_TYPE + "=?) AND (" +
                Mms.EXPIRY + ">?) AND (" + Mms.TRANSACTION_ID + "=?)"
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

    private companion object {
        const val TAG = "MmsTelephonyGateway"
    }
}
