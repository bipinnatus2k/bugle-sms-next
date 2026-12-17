package dev.bipinnatus.messaging.arch.data.queue

import dev.bipinnatus.messaging.arch.data.db.ValidationDatabase
import dev.bipinnatus.messaging.arch.model.DeliveryReportPolicy
import dev.bipinnatus.messaging.arch.model.EngineClock
import dev.bipinnatus.messaging.arch.model.MessageState

enum class DeliveryReportOutcome { IGNORED, UPDATED, NO_CHANGE }

/** Normalizes telephony delivery reports and projects them onto the local row + mirror. */
class DeliveryReportProcessor(
    private val db: ValidationDatabase,
    @Suppress("unused") private val clock: EngineClock,
    private val gateway: TelephonyGateway,
) {
    private val outbox = db.outboxDao()

    suspend fun process(
        messageUri: String,
        resultCode: Int,
        format: String?,
        now: Long,
    ): DeliveryReportOutcome {
        val normalized = DeliveryReportPolicy.normalizeTelephonyStatus(resultCode, format)
        val row = outbox.findByUri(messageUri) ?: return DeliveryReportOutcome.IGNORED
        val current = MessageState.fromCode(row.status) ?: return DeliveryReportOutcome.IGNORED
        val next = DeliveryReportPolicy.messageStateFor(normalized, current)
        if (next == current) return DeliveryReportOutcome.NO_CHANGE
        return when (next) {
            MessageState.OUTGOING_DELIVERED -> {
                // Late delivery reports may only settle an established outcome
                // (COMPLETE/FAILED) — never a queued/awaiting/sending row from an
                // older send/epoch.
                if (current != MessageState.OUTGOING_COMPLETE &&
                    current != MessageState.OUTGOING_FAILED
                ) {
                    return DeliveryReportOutcome.NO_CHANGE
                }
                val changed = outbox.markDelivered(row.id, now)
                if (changed == 0) return DeliveryReportOutcome.NO_CHANGE
                gateway.updateSmsStatus(messageUri, MessageState.OUTGOING_DELIVERED, now)
                DeliveryReportOutcome.UPDATED
            }
            MessageState.OUTGOING_FAILED -> {
                // Only a COMPLETE row may be downgraded by a failure report; DELIVERED
                // and already-FAILED rows are terminal.
                if (current != MessageState.OUTGOING_COMPLETE) {
                    return DeliveryReportOutcome.NO_CHANGE
                }
                val changed = outbox.markDeliveryFailed(row.id, now, "DELIVERY_FAILED")
                if (changed == 0) return DeliveryReportOutcome.NO_CHANGE
                gateway.updateSmsStatus(messageUri, MessageState.OUTGOING_FAILED, now)
                DeliveryReportOutcome.UPDATED
            }
            else -> DeliveryReportOutcome.NO_CHANGE
        }
    }
}
