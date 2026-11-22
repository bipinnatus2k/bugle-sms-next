package dev.bipinnatus.messaging.core.data.dao

import androidx.room.Dao
import androidx.room.Query

/**
 * 通知查询(S4):[dev.bipinnatus.messaging.core.domain.MessagingNotifier] 的数据面。
 * WHERE 语义照旧(锚点见域契约 KDoc);文本聚合同消息流(parts 引号编码),
 * 发送者名经 sender_id JOIN participants。
 */
@Dao
interface NotificationDao {

    /**
     * 未读入站消息(通知正文行)。status ∈ {100, 101} AND **read = 0**(S11/T11.5:
     * 通知存活锚从 seen 改 read——用户规格"进 conversation 或手动已读才清,列表进入
     * 不清")AND **received_timestamp ≥ [cutoffMillis]**(S11 复审补遗裁决 ②,用户
     * 规格"接收超 3 天的短信不再弹"——陈年未读根本不进通知行集,而非静默显示;调用方
     * 传 now − [NOTIFICATION_MAX_AGE_MS]),新→旧。
     *
     * **u9 垃圾排除**:[MESSAGE_ANALYSIS_EXCLUSION_JOIN] + [SPAM_EXCLUSION_PREDICATE]
     * ——`intercepted = 1`(门禁实际拦截)的行不进通知行集(全量重建路径的持久
     * 拦截,票面 §3.4:仅接收时 gate 不够,任何 updateMessages(null) 重建都会把
     * 垃圾行捞回);无分析行 = 未分析 = 不排除。行集带
     * [UnreadNotificationRow.verificationCode](「复制验证码」通知动作数据源;
     * 无分析行/未检出 = null)。
     *
     * `seen` = 是否已在列表/已读链路示过——提醒门输入:全部已示的会话走静默渠道
     * 重发(不重复响铃/横幅),未读状态不受影响。
     * [isManualDownloadNeeded] = status = 101(旧 getIsMmsNotification:点按下载)。
     */
    @Query(
        "SELECT messages._id AS messageId, messages.conversation_id AS conversationId, " +
            "group_concat(quote(ifnull(parts.text, '')), '|') AS textParts, " +
            "participants.full_name AS senderFullName, participants.first_name AS senderFirstName, " +
            "messages.received_timestamp AS receivedTimestamp, " +
            "(messages.message_status = 101) AS isManualDownloadNeeded, " +
            "messages.seen AS seen, " +
            "ma.verification_code AS verificationCode " +
            "FROM messages LEFT JOIN parts ON parts.message_id = messages._id " +
            "LEFT JOIN participants ON participants._id = messages.sender_id " +
            MESSAGE_ANALYSIS_EXCLUSION_JOIN + " " +
            "WHERE messages.message_status IN (100, 101) AND messages.read = 0 " +
            "AND messages.received_timestamp >= :cutoffMillis" +
            SPAM_EXCLUSION_PREDICATE + " " +
            "GROUP BY messages._id ORDER BY messages.received_timestamp DESC",
    )
    suspend fun unreadMessages(cutoffMillis: Long): List<UnreadNotificationRow>

    /** 失败消息(错误通知)。status ∈ {8, 106},旧序 = 会话 + sent_timestamp 升序。 */
    @Query(
        "SELECT messages._id AS messageId, messages.conversation_id AS conversationId, " +
            "group_concat(quote(ifnull(parts.text, '')), '|') AS textParts, " +
            "messages.received_timestamp AS receivedTimestamp, " +
            "(messages.message_status = 8) AS isSendFailure " +
            "FROM messages LEFT JOIN parts ON parts.message_id = messages._id " +
            "WHERE messages.message_status IN (8, 106) " +
            "GROUP BY messages._id ORDER BY messages.conversation_id, messages.sent_timestamp ASC",
    )
    suspend fun failedMessages(): List<FailedNotificationRow>

    /** 会话显示名(1:1 由 upsert 算好落库的 name 列;通知标题来源)+ icon(通知
     * largeIcon 来源;2026-10-08 头像修复——旧 BugleNotifications 的头像位)。 */
    @Query("SELECT _id AS id, name, icon FROM conversations WHERE _id IN (:conversationIds)")
    suspend fun conversationNames(conversationIds: List<Long>): List<ConversationNameRow>
}

/** 未读行(messageId/conversationId 为 Long 字面;文本为引号编码聚合)。 */

/** 通知面年龄上限(S11 复审补遗,用户裁定):接收超 3 天的未读不进通知行集。 */
const val NOTIFICATION_MAX_AGE_MS: Long = 3L * 24L * 60L * 60L * 1000L

data class UnreadNotificationRow(
    val messageId: Long,
    val conversationId: Long,
    val textParts: String?,
    val senderFullName: String?,
    val senderFirstName: String?,
    val receivedTimestamp: Long,
    val isManualDownloadNeeded: Boolean,
    /** 是否已示过(列表可见/已读链路置 seen=1;S11/T11.5 复审裁决 ① 的提醒门输入)。 */
    val seen: Boolean = false,
    /**
     * 该行消息的验证码(u9:消息分析侧表 verification_code 列;null = 未检出/
     * 无分析行)。通知面最新行非空时挂「复制验证码」动作。
     */
    val verificationCode: String? = null,
)

/** 失败行(isSendFailure = 发送失败 8;false = 下载失败 106)。 */
data class FailedNotificationRow(
    val messageId: Long,
    val conversationId: Long,
    val textParts: String?,
    val receivedTimestamp: Long,
    val isSendFailure: Boolean,
)

data class ConversationNameRow(
    val id: Long,
    val name: String?,
    /** 会话头像 URI(content:// 照片或 legacy tile 协议串;渲染回退由 NotificationImages 承载)。 */
    val icon: String? = null,
)
