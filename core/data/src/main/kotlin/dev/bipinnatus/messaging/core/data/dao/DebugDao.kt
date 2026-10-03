package dev.bipinnatus.messaging.core.data.dao

import androidx.room.Dao
import androidx.room.Query

/**
 * 调试检查器 DAO(D1):真机上的内部状态直读 + 场景注入辅助(强制状态)。
 * 只服务调试工具(DebugActivity),不进生产读路径。
 */
@Dao
interface DebugDao {

    @Query(
        "SELECT _id AS id, name, sort_timestamp AS sortTimestamp, " +
        "archive_status AS archiveStatus, snippet_text AS snippetText " +
        "FROM conversations ORDER BY sort_timestamp DESC LIMIT :limit"
    )
    suspend fun conversations(limit: Int = 50): List<DebugConversationRow>

    @Query(
        "SELECT _id AS id, conversation_id AS conversationId, message_status AS status, " +
        "message_protocol AS protocol, received_timestamp AS receivedTimestamp, " +
        "seen, read, sms_message_uri AS smsUri, retry_start_timestamp AS retryStart " +
        "FROM messages ORDER BY received_timestamp DESC LIMIT :limit"
    )
    suspend fun recentMessages(limit: Int = 100): List<DebugMessageRow>

    @Query(
        "SELECT _id AS id, sub_id AS subId, normalized_destination AS normalized, " +
        "display_destination AS display, full_name AS fullName, " +
        "send_destination AS send, contact_id AS contactId, blocked " +
        "FROM participants ORDER BY _id DESC LIMIT 40"
    )
    suspend fun participants(): List<DebugParticipantRow>

    /** 参与者总行数(面板标题用;显示列表按 _id DESC 截最近 40)。 */
    @Query("SELECT COUNT(*) FROM participants")
    suspend fun participantsCount(): Int

    /** 引擎在途队列(发送方向待处理态 4/5/6/7)。 */
    @Query(
        "SELECT _id AS id, conversation_id AS conversationId, message_status AS status, " +
        "received_timestamp AS receivedTimestamp, retry_start_timestamp AS retryStart " +
        "FROM messages WHERE message_status IN (4, 5, 6, 7) " +
        "ORDER BY received_timestamp ASC"
    )
    suspend fun pendingMessages(): List<DebugPendingRow>

    /** 场景注入:强制消息状态(触发引擎重试/自愈路径的验证)。 */
    @Query("UPDATE messages SET message_status = :status WHERE _id = :messageId")
    suspend fun forceMessageStatus(messageId: Long, status: Int)
}

data class DebugConversationRow(
    val id: Long,
    val name: String?,
    val sortTimestamp: Long?,
    val archiveStatus: Int?,
    val snippetText: String?,
)

data class DebugMessageRow(
    val id: Long,
    val conversationId: Long,
    val status: Int?,
    val protocol: Int?,
    val receivedTimestamp: Long?,
    val seen: Int?,
    val read: Int?,
    val smsUri: String?,
    val retryStart: Long?,
)

data class DebugParticipantRow(
    val id: Long,
    val subId: Int?,
    val normalized: String?,
    val display: String?,
    val fullName: String?,
    val send: String?,
    val contactId: Long?,
    val blocked: Int?,
)

data class DebugPendingRow(
    val id: Long,
    val conversationId: Long,
    val status: Int?,
    val receivedTimestamp: Long?,
    val retryStart: Long?,
)
