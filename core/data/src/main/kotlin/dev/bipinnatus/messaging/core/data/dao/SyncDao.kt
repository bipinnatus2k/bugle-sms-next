package dev.bipinnatus.messaging.core.data.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import dev.bipinnatus.messaging.core.data.entity.MessageEntity
import dev.bipinnatus.messaging.core.data.entity.PartEntity

/**
 * 同步扫描 DAO(phase-2 X4):bugle 侧(本地 messages 表)在同步窗口内的行读/计数/落库/
 * 删除。语义权威 = SyncCursorPair 的本地光标与 SyncMessageBatch 的落库
 * (src/com/android/messaging/datamodel/action/,行号随方法标注;X4 只做 SMS 侧——
 * 本地侧过滤 `sms_message_uri NOTNULL`(SyncCursorPair.java:328-331)天然只命中
 * SMS 行,彩信行无此列值,与旧过滤等价)。
 *
 * 窗口过滤以可空参数表达旧 `getTimeConstrainedQuery` 的哨兵判定
 * (SyncCursorPair.java:579-594:`from > 0` 才加 `>=`、`to > 0` 才加 `<`;
 * **0 与负数同视为无界**——旧判定是严格 `>`,null 由调用方 [RoomSyncService] 按此映射)。
 */
@Dao
interface SyncDao {

    /**
     * 同步窗口内的本地行(SyncCursorPair 本地查询等价物):投影 = 旧 LocalMessageQuery
     * (SyncCursorPair.java:337-350)减 protocol/conversation_id 之外的列不取;
     * 排序照旧 `received_timestamp DESC`(SyncCursorPair.java:333-334)。
     * 时间列 = 本地 received_timestamp(旧 :87-91)。
     */
    @Query(
        "SELECT _id AS id, sms_message_uri AS smsMessageUri, " +
            "received_timestamp AS receivedTimestamp, conversation_id AS conversationId " +
            "FROM messages " +
            "WHERE sms_message_uri IS NOT NULL " +
            "AND (:fromMillis IS NULL OR received_timestamp >= :fromMillis) " +
            "AND (:toMillis IS NULL OR received_timestamp < :toMillis) " +
            "ORDER BY received_timestamp DESC",
    )
    suspend fun querySyncRows(fromMillis: Long?, toMillis: Long?): List<SyncMessageRow>

    /**
     * 同步窗口内的本地行计数(SyncCursorPair.isSynchronized 的本地 COUNT,
     * SyncCursorPair.java:651-659:COUNT 投影 + 同一选择子;失败视为已同步的容错在
     * [RoomSyncService] 侧复刻)。
     */
    @Query(
        "SELECT COUNT(*) FROM messages " +
            "WHERE sms_message_uri IS NOT NULL " +
            "AND (:fromMillis IS NULL OR received_timestamp >= :fromMillis) " +
            "AND (:toMillis IS NULL OR received_timestamp < :toMillis)",
    )
    suspend fun countSyncRows(fromMillis: Long?, toMillis: Long?): Int

    /**
     * 新增一条同步来的消息行(旧 SyncMessageBatch.storeSms →
     * BugleDatabaseOperations.insertNewMessageInTransaction 的落库动作;C2 起为全列行,
     * 会话/参与者编排见 [dev.bipinnatus.messaging.core.data.sync.SyncConversationOrchestrator])。
     *
     * @return 新行 _id。
     */
    @Insert
    suspend fun insertSyncMessage(message: MessageEntity): Long

    /**
     * 新增一条部件行(C2;旧 SyncMessageBatch → insertNewMessagePartInTransaction,
     * BugleDatabaseOperations.java:1013-1029 的落库动作;timestamp 列由 parts_TRIGGER
     * 反填,与旧同机制)。
     *
     * @return 新行 _id。
     */
    @Insert
    suspend fun insertSyncPart(part: PartEntity): Long

    /**
     * 按主键批量删除本地行(旧 SyncMessageBatch.batchDelete,SyncMessageBatch.java:344-364;
     * 旧按 MmsUtils.MAX_IDS_PER_QUERY = 128 分批拼 IN——Room 的 `IN (:ids)` 同受 SQLite
     * 变量上限约束,分批由调用方以同款 128 一组执行)。parts 侧级联由 X1 的
     * messages_TRIGGER 原样承担(与旧库同机制)。
     *
     * @return 实际删除行数。
     */
    @Query("DELETE FROM messages WHERE _id IN (:ids)")
    suspend fun deleteMessagesByIds(ids: List<Long>): Int
}

/**
 * [SyncDao.querySyncRows] 的行载体 = 旧 LocalDatabaseMessage 的同步所需子集
 * (SyncCursorPair.getLocalDatabaseMessage,SyncCursorPair.java:355-365)。
 *
 * @property id                messages._id(删除的键)。
 * @property smsMessageUri     行对应的 telephony 地址(与远端 [dev.bipinnatus.messaging.core.domain.TelephonySmsGateway.TelephonySmsRecord.uri]
 *                             按 uri 判等——旧 DatabaseMessage.equals 仅比 uri,
 *                             DatabaseMessages.java:66-81);非空(查询已过滤)。
 * @property receivedTimestamp 本地时刻(同步窗口/比对基准)。
 * @property conversationId    所属会话(删除后旧码需刷新会话元数据,SyncMessageBatch.java:93-95;
 *                             X4 不做会话编排,先随行承载)。
 */
data class SyncMessageRow(
    val id: Long,
    val smsMessageUri: String,
    val receivedTimestamp: Long,
    val conversationId: Long?,
)
