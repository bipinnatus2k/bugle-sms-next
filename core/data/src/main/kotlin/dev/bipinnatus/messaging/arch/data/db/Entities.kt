package dev.bipinnatus.messaging.arch.data.db

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * Validation schema. Deliberately normalized + indexed; participant normalization is
 * reduced to the sender string on messages (not part of the validated claims).
 */
@Entity(
    tableName = "conversations",
    indices = [Index(value = ["archive_status", "sort_timestamp", "id"])],
)
data class ConversationEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    @ColumnInfo(name = "thread_id") val threadId: Long,
    val title: String,
    val snippet: String? = null,
    @ColumnInfo(name = "sort_timestamp") val sortTimestamp: Long,
    @ColumnInfo(name = "archive_status") val archiveStatus: Int = 0,
    @ColumnInfo(name = "unread_count") val unreadCount: Int = 0,
)

@Entity(
    tableName = "messages",
    indices = [
        Index(value = ["conversation_id", "received_timestamp", "id"]),
        Index(value = ["status", "next_attempt_at"]),
        Index(value = ["read", "received_timestamp"]),
        Index(value = ["sms_message_uri"], unique = true),
        Index(value = ["route_sub_id", "status", "received_timestamp"]),
    ],
)
data class MessageEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    @ColumnInfo(name = "conversation_id") val conversationId: Long,
    val protocol: Int,
    val status: Int,
    val read: Int = 0,
    val seen: Int = 0,
    @ColumnInfo(name = "received_timestamp") val receivedTimestamp: Long,
    @ColumnInfo(name = "sent_timestamp") val sentTimestamp: Long = 0L,
    @ColumnInfo(name = "sms_message_uri") val smsMessageUri: String? = null,
    @ColumnInfo(name = "raw_status") val rawStatus: Int = 0,
    @ColumnInfo(name = "retry_start_timestamp") val retryStartTimestamp: Long = 0L,
    @ColumnInfo(name = "attempt_id") val attemptId: Int = 0,
    @ColumnInfo(name = "budget_used") val budgetUsed: Int = 0,
    val epoch: Int = 0,
    @ColumnInfo(name = "next_attempt_at") val nextAttemptAt: Long = 0L,
    @ColumnInfo(name = "route_sub_id") val routeSubId: Int = -1,
    @ColumnInfo(name = "route_sim_id") val routeSimId: String = "",
    val reason: String? = null,
    @ColumnInfo(name = "mms_expiry") val mmsExpiry: Long? = null,
    @ColumnInfo(name = "in_flight_owner") val inFlightOwner: String? = null,
    @ColumnInfo(name = "in_flight_boot") val inFlightBoot: Long? = null,
    @ColumnInfo(name = "last_attempt_at") val lastAttemptAt: Long = 0L,
    val intercepted: Int = 0,
    @ColumnInfo(name = "suppress_alert") val suppressAlert: Int = 0,
    @ColumnInfo(name = "failure_epoch") val failureEpoch: Int = 0,
    val sender: String? = null,
    val recipient: String? = null,
    @ColumnInfo(name = "self_sub_id") val selfSubId: Int = -1,
    @ColumnInfo(name = "thread_id") val threadId: Long = 0L,
)

@Entity(
    tableName = "parts",
    indices = [Index(value = ["message_id"])],
)
data class PartEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    @ColumnInfo(name = "message_id") val messageId: Long,
    val text: String? = null,
    @ColumnInfo(name = "content_type") val contentType: String = "text/plain",
    val uri: String? = null,
    val width: Int? = null,
    val height: Int? = null,
)

@Entity(
    tableName = "message_bigrams",
    primaryKeys = ["message_id", "gram"],
    indices = [Index(value = ["gram", "message_id"])],
)
data class MessageBigramEntity(
    @ColumnInfo(name = "message_id") val messageId: Long,
    val gram: String,
)

@Entity(tableName = "send_receipt_expectations", primaryKeys = ["message_uri", "epoch", "attempt_id"])
data class SendReceiptExpectationEntity(
    @ColumnInfo(name = "message_uri") val messageUri: String,
    val epoch: Int,
    @ColumnInfo(name = "attempt_id") val attemptId: Int,
    @ColumnInfo(name = "parts_total") val partsTotal: Int,
    @ColumnInfo(name = "armed_at") val armedAt: Long,
)

@Entity(tableName = "send_receipts", primaryKeys = ["message_uri", "epoch", "attempt_id", "part_id"])
data class SendReceiptEntity(
    @ColumnInfo(name = "message_uri") val messageUri: String,
    val epoch: Int,
    @ColumnInfo(name = "attempt_id") val attemptId: Int,
    @ColumnInfo(name = "part_id") val partId: Int,
    val code: Int,
    val at: Long,
)

@Entity(tableName = "notification_ledger")
data class NotificationLedgerEntity(
    @PrimaryKey @ColumnInfo(name = "message_id") val messageId: Long,
    @ColumnInfo(name = "alerted_at") val alertedAt: Long? = null,
    @ColumnInfo(name = "dismissed_at") val dismissedAt: Long? = null,
    @ColumnInfo(name = "failure_alerted_epoch", defaultValue = "0")
    val failureAlertedEpoch: Int = 0,
)

@Entity(tableName = "sync_state")
data class SyncStateEntity(
    @PrimaryKey @ColumnInfo(name = "state_key") val stateKey: String,
    @ColumnInfo(name = "state_value") val stateValue: String,
)
