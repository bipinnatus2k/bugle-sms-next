package dev.bipinnatus.messaging.arch.data.store

import dev.bipinnatus.messaging.arch.data.db.ValidationDatabase

data class OutboxDiagRow(
    val id: Long,
    val status: Int,
    val epoch: Int,
    val attemptId: Int,
    val budgetUsed: Int,
    val nextAttemptAt: Long,
    val reason: String?,
    val route: String,
    val body: String?,
)

data class LedgerDiagRow(
    val messageId: Long,
    val alertedAt: Long?,
    val dismissedAt: Long?,
    val failureAlertedEpoch: Int,
)

/** Diagnostic projections for the validation app; raw SQL stays inside :core:data. */
class DiagnosticsQueries(private val db: ValidationDatabase) {

    fun outboxRows(): List<OutboxDiagRow> {
        val sql = "SELECT m.id, m.status, m.epoch, m.attempt_id, m.budget_used, m.next_attempt_at, " +
            "m.reason, m.route_sub_id, m.route_sim_id, " +
            "(SELECT text FROM parts WHERE message_id = m.id LIMIT 1) AS body " +
            "FROM messages m WHERE m.status IN (4,5,6,7,8,9,102,103,104,105,106) ORDER BY m.id"
        val result = ArrayList<OutboxDiagRow>()
        db.openHelper.readableDatabase.query(sql).use { c ->
            while (c.moveToNext()) {
                result.add(
                    OutboxDiagRow(
                        id = c.getLong(0),
                        status = c.getInt(1),
                        epoch = c.getInt(2),
                        attemptId = c.getInt(3),
                        budgetUsed = c.getInt(4),
                        nextAttemptAt = c.getLong(5),
                        reason = if (c.isNull(6)) null else c.getString(6),
                        route = "${c.getInt(7)}:${if (c.isNull(8)) "" else c.getString(8)}",
                        body = if (c.isNull(9)) null else c.getString(9),
                    ),
                )
            }
        }
        return result
    }

    fun ledgerRows(): List<LedgerDiagRow> {
        val sql = "SELECT message_id, alerted_at, dismissed_at, failure_alerted_epoch " +
            "FROM notification_ledger ORDER BY message_id"
        val result = ArrayList<LedgerDiagRow>()
        db.openHelper.readableDatabase.query(sql).use { c ->
            while (c.moveToNext()) {
                result.add(
                    LedgerDiagRow(
                        messageId = c.getLong(0),
                        alertedAt = if (c.isNull(1)) null else c.getLong(1),
                        dismissedAt = if (c.isNull(2)) null else c.getLong(2),
                        failureAlertedEpoch = c.getInt(3),
                    ),
                )
            }
        }
        return result
    }
}
