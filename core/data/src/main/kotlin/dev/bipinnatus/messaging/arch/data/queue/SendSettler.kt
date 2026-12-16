package dev.bipinnatus.messaging.arch.data.queue

import dev.bipinnatus.messaging.arch.data.db.MessageEntity
import dev.bipinnatus.messaging.arch.data.db.ValidationDatabase
import dev.bipinnatus.messaging.arch.model.EngineClock
import dev.bipinnatus.messaging.arch.model.FailureReason
import dev.bipinnatus.messaging.arch.model.MessageState
import dev.bipinnatus.messaging.arch.model.RetryLimits
import dev.bipinnatus.messaging.arch.model.SendOutcome
import dev.bipinnatus.messaging.arch.model.SmsAttemptOutcome

/** Settles one attempt outcome into the DB and telephony mirror; idempotent via status guards. */
class SendSettler(
    private val db: ValidationDatabase,
    @Suppress("unused") private val clock: EngineClock,
    private val gateway: TelephonyGateway,
    private val trigger: QueueTrigger,
    private val config: QueueConfig,
) {
    private val outbox = db.outboxDao()

    /** Telephony-first success: mirror complete, then conditionally complete the row. */
    suspend fun settleSuccess(row: MessageEntity, now: Long): Boolean {
        row.smsMessageUri?.let { gateway.updateSmsStatus(it, MessageState.OUTGOING_COMPLETE, now) }
        return outbox.markComplete(row.id, now) > 0
    }

    /**
     * Settles a failed attempt. Returns true when the row reached a terminal state,
     * false when it was left awaiting retry or a prerequisite wait (or already settled).
     */
    suspend fun settleFailure(
        row: MessageEntity,
        subId: Int,
        outcome: SmsAttemptOutcome,
        windowBase: Long,
        now: Long,
    ): Boolean {
        if (outcome.outcome == SendOutcome.SENT) return settleSuccess(row, now)
        val uri = row.smsMessageUri
        if (config.isEmergencyNumber(row.recipient)) {
            val changed = outbox.markFailed(
                row.id,
                now,
                MessageState.OUTGOING_FAILED_EMERGENCY_NUMBER.code,
                FailureReason.EMERGENCY_NUMBER.name,
            )
            if (changed == 0) return false
            uri?.let {
                gateway.updateSmsStatus(it, MessageState.OUTGOING_FAILED_EMERGENCY_NUMBER, now)
            }
            return true
        }
        return when (outcome.outcome) {
            SendOutcome.WAIT_RADIO, SendOutcome.WAIT_NETWORK -> {
                val reason = if (outcome.outcome == SendOutcome.WAIT_RADIO) {
                    FailureReason.RADIO_OFF
                } else {
                    FailureReason.NO_NETWORK
                }
                val changed = outbox.markAwaitingRetry(row.id, now, now, row.budgetUsed, reason.name)
                if (changed > 0) {
                    uri?.let { gateway.updateSmsStatus(it, MessageState.OUTGOING_AWAITING_RETRY, now) }
                }
                false
            }
            SendOutcome.RETRYABLE -> {
                val budget = row.budgetUsed + 1
                val reason = outcome.reason.takeIf { it != FailureReason.NONE }
                    ?: FailureReason.GENERIC_FAILURE
                val expired = now - windowBase >= config.resendWindowMs
                if (expired || budget > config.maxSendRetries) {
                    val changed = outbox.markFailed(
                        row.id,
                        now,
                        MessageState.OUTGOING_FAILED.code,
                        reason.name,
                    )
                    if (changed == 0) return false
                    uri?.let { gateway.updateSmsStatus(it, MessageState.OUTGOING_FAILED, now) }
                    return true
                }
                val delay = RetryLimits.backoffDelayMs(budget)
                val changed = outbox.markAwaitingRetry(
                    row.id,
                    now,
                    now + delay,
                    budget,
                    reason.name,
                )
                if (changed > 0) {
                    uri?.let {
                        gateway.updateSmsStatus(it, MessageState.OUTGOING_AWAITING_RETRY, now)
                    }
                    trigger.pokeAfter(delay, subId)
                }
                false
            }
            SendOutcome.TERMINAL -> {
                val reason = outcome.reason.takeIf { it != FailureReason.NONE }
                    ?: FailureReason.GENERIC_FAILURE
                val changed = outbox.markFailed(
                    row.id,
                    now,
                    MessageState.OUTGOING_FAILED.code,
                    reason.name,
                )
                if (changed == 0) return false
                uri?.let { gateway.updateSmsStatus(it, MessageState.OUTGOING_FAILED, now) }
                true
            }
            SendOutcome.SENT -> settleSuccess(row, now)
        }
    }
}
