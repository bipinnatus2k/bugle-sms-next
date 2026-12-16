package dev.bipinnatus.messaging.arch.data.db

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Query

data class NotificationDbRow(
    val messageId: Long,
    val conversationId: Long,
    val conversationTitle: String,
    val sender: String?,
    val receivedTimestamp: Long,
    @ColumnInfo(name = "readInt") val readInt: Int,
    @ColumnInfo(name = "seenInt") val seenInt: Int,
    @ColumnInfo(name = "suppressAlertInt") val suppressAlertInt: Int,
    @ColumnInfo(name = "interceptedInt") val interceptedInt: Int,
    val alertedAt: Long?,
    val dismissedAt: Long?,
)

data class FailedDbRow(
    val messageId: Long,
    val conversationId: Long,
    val conversationTitle: String,
    val receivedTimestamp: Long,
    val failureEpoch: Int,
    val reason: String?,
    val failureAlertedEpoch: Int?,
)

@Dao
interface NotificationDao {
    @Query(
        "SELECT m.id AS messageId, m.conversation_id AS conversationId, c.title AS conversationTitle, " +
            "m.sender AS sender, m.received_timestamp AS receivedTimestamp, " +
            "m.read AS readInt, m.seen AS seenInt, m.suppress_alert AS suppressAlertInt, " +
            "m.intercepted AS interceptedInt, l.alerted_at AS alertedAt, l.dismissed_at AS dismissedAt " +
            "FROM messages m INNER JOIN conversations c ON c.id = m.conversation_id " +
            "LEFT JOIN notification_ledger l ON l.message_id = m.id " +
            "WHERE m.status IN (100, 101) AND m.read = 0 AND m.received_timestamp >= :cutoff " +
            "ORDER BY m.received_timestamp ASC, m.id ASC",
    )
    suspend fun unreadRows(cutoff: Long): List<NotificationDbRow>

    @Query("SELECT * FROM parts WHERE message_id IN (:ids) ORDER BY id ASC")
    suspend fun partsFor(ids: List<Long>): List<PartEntity>

    @Query(
        "SELECT m.id AS messageId, m.conversation_id AS conversationId, c.title AS conversationTitle, " +
            "m.received_timestamp AS receivedTimestamp, m.failure_epoch AS failureEpoch, " +
            "m.reason AS reason, l.failure_alerted_epoch AS failureAlertedEpoch " +
            "FROM messages m INNER JOIN conversations c ON c.id = m.conversation_id " +
            "LEFT JOIN notification_ledger l ON l.message_id = m.id " +
            "WHERE m.status IN (8, 106) ORDER BY m.conversation_id ASC, m.received_timestamp ASC",
    )
    suspend fun failedRows(): List<FailedDbRow>

    @Query(
        "SELECT id FROM messages WHERE conversation_id = :conversationId " +
            "AND status IN (100, 101) AND read = 0 AND intercepted = 0",
    )
    suspend fun unreadIncomingIds(conversationId: Long): List<Long>

    @Query("INSERT OR IGNORE INTO notification_ledger(message_id, failure_alerted_epoch) VALUES (:messageId, 0)")
    suspend fun ensureLedger(messageId: Long)

    @Query("UPDATE notification_ledger SET alerted_at = :now WHERE message_id = :messageId")
    suspend fun markAlerted(messageId: Long, now: Long)

    @Query("UPDATE notification_ledger SET dismissed_at = :now WHERE message_id = :messageId")
    suspend fun markDismissed(messageId: Long, now: Long)

    @Query("UPDATE notification_ledger SET failure_alerted_epoch = :epoch WHERE message_id = :messageId")
    suspend fun markFailureAlerted(messageId: Long, epoch: Int)

    @Query("SELECT failure_alerted_epoch FROM notification_ledger WHERE message_id = :messageId")
    suspend fun failureAlertedEpoch(messageId: Long): Int?
}
