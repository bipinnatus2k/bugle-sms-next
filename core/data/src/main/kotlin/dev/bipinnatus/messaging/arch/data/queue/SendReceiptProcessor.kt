package dev.bipinnatus.messaging.arch.data.queue

import dev.bipinnatus.messaging.arch.data.db.ValidationDatabase
import dev.bipinnatus.messaging.arch.model.EngineClock
import dev.bipinnatus.messaging.arch.model.MessageState
import dev.bipinnatus.messaging.arch.model.SendOutcome
import dev.bipinnatus.messaging.arch.model.SmsResultPolicy

/**
 * Attempt-scoped receipt ledger: partial part receipts accumulate under
 * (uri, epoch, attempt, part), and the attempt settles once all expected parts arrive.
 */
class SendReceiptProcessor(
    private val db: ValidationDatabase,
    @Suppress("unused") private val clock: EngineClock,
    private val settler: SendSettler,
    private val config: QueueConfig,
) {
    private val outbox = db.outboxDao()

    suspend fun arm(messageUri: String, epoch: Int, attemptId: Int, partsTotal: Int, now: Long) {
        outbox.armExpectation(messageUri, epoch, attemptId, partsTotal, now)
    }

    /**
     * Records one part receipt (idempotent on the part key) and settles when the
     * expectation is complete. Returns true only when this call triggered settlement.
     */
    suspend fun onSentReceipt(
        messageUri: String,
        epoch: Int,
        attemptId: Int,
        partId: Int,
        code: Int,
        now: Long,
    ): Boolean {
        outbox.insertReceipt(messageUri, epoch, attemptId, partId, code, now)
        val partsTotal = outbox.partsTotal(messageUri, epoch, attemptId)
        if (partsTotal == null) {
            outbox.clearReceipts(messageUri, epoch, attemptId)
            return false
        }
        if (outbox.receiptCount(messageUri, epoch, attemptId) < partsTotal) return false
        return settleIfComplete(messageUri, epoch, attemptId, now)
    }

    /** Settles the row if the ledger is complete and still matches the in-flight attempt. */
    suspend fun settleIfComplete(
        messageUri: String,
        epoch: Int,
        attemptId: Int,
        now: Long,
    ): Boolean {
        val partsTotal = outbox.partsTotal(messageUri, epoch, attemptId) ?: return false
        val codes = outbox.receiptCodes(messageUri, epoch, attemptId)
        if (partsTotal <= 0 || codes.size < partsTotal) return false
        val row = outbox.findByUri(messageUri)
        if (row == null ||
            (row.status != MessageState.OUTGOING_SENDING.code &&
                row.status != MessageState.OUTGOING_RESENDING.code) ||
            row.epoch != epoch ||
            row.attemptId != attemptId
        ) {
            clearLedger(messageUri, epoch, attemptId)
            return false
        }
        val outcome = SmsResultPolicy.classifyAggregate(
            codes,
            emergency = config.isEmergencyNumber(row.recipient),
        )
        if (outcome.outcome == SendOutcome.SENT) {
            settler.settleSuccess(row, now)
        } else {
            settler.settleFailure(row, row.routeSubId, outcome, row.retryStartTimestamp, now)
        }
        clearLedger(messageUri, epoch, attemptId)
        return true
    }

    private suspend fun clearLedger(messageUri: String, epoch: Int, attemptId: Int) {
        outbox.clearReceipts(messageUri, epoch, attemptId)
        outbox.clearExpectation(messageUri, epoch, attemptId)
    }
}
