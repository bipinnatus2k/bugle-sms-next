package dev.bipinnatus.messaging.core.data.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Update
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
 * **0 与负数同视为无界**——旧判定是严格 `>`,null 由调用方 [dev.bipinnatus.messaging.core.data.RoomSyncService] 按此映射)。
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

    // ---- C4 接收链落库面(旧 BugleDatabaseOperations 的行级动作;ReceiveSmsUseCase /
    // MmsReceiveFinalizer 消费)------------------------------------------------------

    /**
     * 行存在性(旧 BugleDatabaseOperations.readMessageData/readMessage 的判空用途,
     * BugleDatabaseOperations.java:1058-1065 updateMessageInTransaction 的 "message still
     * exists" 守卫;MMS finalize :486-495 同款)。1 = 存在。
     */
    @Query("SELECT COUNT(*) FROM messages WHERE _id = :id")
    suspend fun countMessageRow(id: Long): Int

    /**
     * 占位行失败收尾的 toast 载荷投影(S12 MmsPlaceholderWriter.settleDownloadFailure;
     * 旧 readMessageData 的 _id 形态,BugleDatabaseOperations.java:992-1006 的最小面:
     * 会话 + 发件人)。行缺失 = null(旧码同跳过 toast)。
     */
    @Query(
        "SELECT conversation_id AS conversationId, sender_id AS senderId " +
            "FROM messages WHERE _id = :messageId",
    )
    suspend fun messageToastRow(messageId: Long): MessageToastRow?

    /** toast 文本的部件读面(文本/地址两列;旧 MessageData 的 parts 绑定等价面)。 */
    @Query("SELECT text, uri FROM parts WHERE message_id = :messageId")
    suspend fun partTextUriRows(messageId: Long): List<PartTextUriRow>

    /**
     * 全列覆写既有行(旧 updateMessageInTransaction 的 `populate(values)` +
     * updateMessageRowIfExists,BugleDatabaseOperations.java:1076-1078;MMS finalize 以此
     * 覆写占位行,ProcessDownloadedMmsAction.java:492-494)。@Update 按主键写全部列
     * (含 NULL 化),与旧 populate 全列绑定同型。@return 影响行数(0 = 行已不在)。
     */
    @Update
    suspend fun updateSyncMessage(message: MessageEntity): Int

    /**
     * 删除一条消息的全部部件(旧 deletePartsForMessage,BugleDatabaseOperations.java:
     * 1101-1107;updateMessageInTransaction 重插部件前的清理)。
     */
    @Query("DELETE FROM parts WHERE message_id = :messageId")
    suspend fun deletePartsForMessage(messageId: Long): Int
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

/**
 * 纯文本部件行(SMS 接收/同步链共用的落库形态):旧
 * `MessagePartData.createTextMessagePart`(MessagePartData.java:127-130)的列语义 ——
 * contentType 恒 text/plain、uri 空、宽高未指定哨兵 -1
 * (MessagingContentProvider.UNSPECIFIED_SIZE);C4 起接收链(ReceiveSmsUseCase)与
 * C2 同步链(RoomSyncService.insertTextPart)共用。
 */
internal fun messageTextPart(messageId: Long, conversationId: Long, text: String): PartEntity =
    PartEntity(
        messageId = messageId,
        text = text,
        contentType = "text/plain",
        uri = null,
        width = UNSPECIFIED_SIZE,
        height = UNSPECIFIED_SIZE,
        conversationId = conversationId,
    )

/** 旧 MessagePartData.createEmptyMessagePart(MessagePartData.java:199-201):空文本 part。 */
internal fun emptyTextPart(messageId: Long, conversationId: Long): PartEntity =
    messageTextPart(messageId, conversationId, "")

/** parts 宽/高未指定哨兵(MessagingContentProvider.UNSPECIFIED_SIZE = -1)。 */
internal const val UNSPECIFIED_SIZE: Int = -1

/** [SyncDao.messageToastRow] 的行载体(S12 失败收尾 toast 面)。 */
data class MessageToastRow(
    val conversationId: Long,
    val senderId: Long,
)

/** [SyncDao.partTextUriRows] 的行载体(文本/地址两列;文本判定同 buildMmsPartRows)。 */
data class PartTextUriRow(
    val text: String?,
    val uri: String?,
)
