package dev.bipinnatus.messaging.arch.data.db

import androidx.room.Dao
import androidx.room.Query

/**
 * Outbox state transitions + receipt ledger. All transitions are conditional UPDATEs so
 * concurrent actors (engine, receipt receiver, heal) cannot double-settle a row.
 */
@Dao
interface OutboxDao {
    @Query("SELECT * FROM messages WHERE id = :id LIMIT 1")
    suspend fun findById(id: Long): MessageEntity?

    @Query("SELECT * FROM messages WHERE sms_message_uri = :uri LIMIT 1")
    suspend fun findByUri(uri: String): MessageEntity?

    @Query("SELECT * FROM messages WHERE status IN (5, 6)")
    suspend fun inFlightRows(): List<MessageEntity>

    @Query("SELECT DISTINCT route_sub_id FROM messages WHERE status IN (4, 5, 6, 7)")
    suspend fun pendingSendSubIds(): List<Int>

    @Query("SELECT * FROM messages WHERE status IN (4, 5, 6, 7)")
    suspend fun pendingRows(): List<MessageEntity>

    @Query(
        "UPDATE messages SET status = 5, attempt_id = attempt_id + 1, " +
            "in_flight_owner = :owner, in_flight_boot = :bootId, last_attempt_at = :now, " +
            "sent_timestamp = :now, reason = NULL WHERE id = :id AND status = 4",
    )
    suspend fun markSending(id: Long, now: Long, owner: String, bootId: Long): Int

    @Query(
        "UPDATE messages SET status = 6, attempt_id = attempt_id + 1, " +
            "in_flight_owner = :owner, in_flight_boot = :bootId, last_attempt_at = :now, " +
            "sent_timestamp = :now, reason = NULL WHERE id = :id AND status = 7 " +
            "AND next_attempt_at <= :now",
    )
    suspend fun markResending(id: Long, now: Long, owner: String, bootId: Long): Int

    @Query(
        "UPDATE messages SET status = 1, sent_timestamp = :now, in_flight_owner = NULL, " +
            "in_flight_boot = NULL, next_attempt_at = :now, reason = NULL " +
            "WHERE id = :id AND status IN (5, 6)",
    )
    suspend fun markComplete(id: Long, now: Long): Int

    @Query(
        "UPDATE messages SET status = 7, next_attempt_at = :nextAt, budget_used = :budgetUsed, " +
            "sent_timestamp = :now, reason = :reason, in_flight_owner = NULL, in_flight_boot = NULL " +
            "WHERE id = :id AND status IN (5, 6)",
    )
    suspend fun markAwaitingRetry(
        id: Long,
        now: Long,
        nextAt: Long,
        budgetUsed: Int,
        reason: String,
    ): Int

    @Query(
        "UPDATE messages SET status = :state, sent_timestamp = :now, seen = 0, reason = :reason, " +
            "in_flight_owner = NULL, in_flight_boot = NULL, failure_epoch = failure_epoch + 1 " +
            "WHERE id = :id AND status IN (4, 5, 6, 7)",
    )
    suspend fun markFailed(id: Long, now: Long, state: Int, reason: String): Int

    @Query(
        "UPDATE messages SET status = 7, next_attempt_at = :nextAt, reason = 'INTERRUPTED', " +
            "in_flight_owner = NULL, in_flight_boot = NULL WHERE id = :id AND status IN (5, 6)",
    )
    suspend fun markInterrupted(id: Long, nextAt: Long): Int

    @Query(
        "UPDATE messages SET status = 4, epoch = epoch + 1, attempt_id = 0, budget_used = 0, " +
            "retry_start_timestamp = :now, next_attempt_at = :now, reason = NULL, " +
            "in_flight_owner = NULL, in_flight_boot = NULL, sent_timestamp = :now " +
            "WHERE id = :id AND status = 8",
    )
    suspend fun resetForResend(id: Long, now: Long): Int

    @Query(
        "UPDATE messages SET status = 2, sent_timestamp = :now, reason = NULL " +
            "WHERE id = :id AND status IN (1, 8)",
    )
    suspend fun markDelivered(id: Long, now: Long): Int

    @Query(
        "UPDATE messages SET status = 8, sent_timestamp = :now, reason = :reason, " +
            "failure_epoch = failure_epoch + 1 WHERE id = :id AND status = 1",
    )
    suspend fun markDeliveryFailed(id: Long, now: Long, reason: String): Int

    // ---- receipt ledger ----------------------------------------------------

    @Query(
        "INSERT OR REPLACE INTO send_receipt_expectations" +
            "(message_uri, epoch, attempt_id, parts_total, armed_at) " +
            "VALUES (:uri, :epoch, :attemptId, :partsTotal, :now)",
    )
    suspend fun armExpectation(
        uri: String,
        epoch: Int,
        attemptId: Int,
        partsTotal: Int,
        now: Long,
    )

    @Query(
        "INSERT OR IGNORE INTO send_receipts" +
            "(message_uri, epoch, attempt_id, part_id, code, at) " +
            "VALUES (:uri, :epoch, :attemptId, :partId, :code, :now)",
    )
    suspend fun insertReceipt(
        uri: String,
        epoch: Int,
        attemptId: Int,
        partId: Int,
        code: Int,
        now: Long,
    )

    @Query(
        "SELECT parts_total FROM send_receipt_expectations " +
            "WHERE message_uri = :uri AND epoch = :epoch AND attempt_id = :attemptId",
    )
    suspend fun partsTotal(uri: String, epoch: Int, attemptId: Int): Int?

    @Query(
        "SELECT code FROM send_receipts WHERE message_uri = :uri AND epoch = :epoch " +
            "AND attempt_id = :attemptId ORDER BY part_id ASC",
    )
    suspend fun receiptCodes(uri: String, epoch: Int, attemptId: Int): List<Int>

    @Query(
        "SELECT COUNT(*) FROM send_receipts WHERE message_uri = :uri AND epoch = :epoch " +
            "AND attempt_id = :attemptId",
    )
    suspend fun receiptCount(uri: String, epoch: Int, attemptId: Int): Int

    @Query(
        "DELETE FROM send_receipts WHERE message_uri = :uri AND epoch = :epoch " +
            "AND attempt_id = :attemptId",
    )
    suspend fun clearReceipts(uri: String, epoch: Int, attemptId: Int)

    @Query(
        "DELETE FROM send_receipt_expectations WHERE message_uri = :uri AND epoch = :epoch " +
            "AND attempt_id = :attemptId",
    )
    suspend fun clearExpectation(uri: String, epoch: Int, attemptId: Int)

    // ---- MMS download state transitions -----------------------------------

    @Query(
        "SELECT * FROM messages WHERE status IN (102, 104) AND route_sub_id = :subId " +
            "ORDER BY received_timestamp ASC, id ASC LIMIT 1",
    )
    suspend fun peekDownloadForSub(subId: Int): MessageEntity?

    @Query("SELECT DISTINCT route_sub_id FROM messages WHERE status IN (102, 104)")
    suspend fun pendingDownloadSubIds(): List<Int>

    @Query("SELECT * FROM messages WHERE status IN (103, 105)")
    suspend fun inFlightDownloadRows(): List<MessageEntity>

    @Query(
        "UPDATE messages SET status = :status, in_flight_owner = :owner, in_flight_boot = :bootId, " +
            "attempt_id = attempt_id + 1, last_attempt_at = :now, reason = NULL " +
            "WHERE id = :id AND status IN (102, 104) AND next_attempt_at <= :now",
    )
    suspend fun markDownloading(id: Long, status: Int, owner: String, bootId: Long, now: Long): Int

    @Query(
        "UPDATE messages SET status = 100, next_attempt_at = :now, in_flight_owner = NULL, " +
            "in_flight_boot = NULL, reason = NULL WHERE id = :id AND status IN (103, 105)",
    )
    suspend fun markDownloadComplete(id: Long, now: Long): Int

    @Query(
        "UPDATE messages SET status = :status, next_attempt_at = :nextAt, budget_used = :budgetUsed, " +
            "reason = :reason, in_flight_owner = NULL, in_flight_boot = NULL " +
            "WHERE id = :id AND status IN (103, 105)",
    )
    suspend fun markDownloadRetry(
        id: Long,
        status: Int,
        nextAt: Long,
        budgetUsed: Int,
        reason: String,
    ): Int

    @Query(
        "UPDATE messages SET status = :status, reason = :reason, in_flight_owner = NULL, " +
            "in_flight_boot = NULL WHERE id = :id AND status IN (102, 103, 104, 105)",
    )
    suspend fun markDownloadTerminal(id: Long, status: Int, reason: String): Int

    @Query(
        "UPDATE messages SET status = 101, next_attempt_at = :now, in_flight_owner = NULL, " +
            "in_flight_boot = NULL WHERE id = :id AND status = 103",
    )
    suspend fun markManualWaiting(id: Long, now: Long): Int

    @Query(
        "UPDATE messages SET status = 102, next_attempt_at = :now, retry_start_timestamp = :now, " +
            "budget_used = 0, reason = NULL, in_flight_owner = NULL, in_flight_boot = NULL " +
            "WHERE id = :id AND status IN (101, 106)",
    )
    suspend fun requestManualDownload(id: Long, now: Long): Int
}
