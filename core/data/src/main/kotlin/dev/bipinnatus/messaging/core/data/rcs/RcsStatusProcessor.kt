package dev.bipinnatus.messaging.core.data.rcs

import dev.bipinnatus.messaging.core.data.BugleDatabase
import dev.bipinnatus.messaging.core.domain.MessageState
import dev.bipinnatus.messaging.core.domain.RcsEvent
import dev.bipinnatus.messaging.core.domain.RcsMessageStatus

/** Delivery/display receipts from the Provider (u12/04), routed by the event pump. */
fun interface RcsStatusHandler {
    /** @return true when a local message row was updated. */
    suspend fun onStatus(event: RcsEvent.Status): Boolean
}

/**
 * Maps Provider status callbacks onto the existing `MessageState` machine:
 *
 * - SENT → OUTGOING_COMPLETE
 * - DELIVERED / DISPLAYED → OUTGOING_DELIVERED
 * - FAILED → OUTGOING_FAILED (manual resend stays available through the existing
 *   `resendMessage` path, which is protocol-agnostic)
 *
 * Unknown provider ids and rows that already fell back to SMS are ignored (the update is
 * guarded by `message_protocol = 3`), so a late RCS receipt cannot overwrite the SMS lane.
 */
class RoomRcsStatusProcessor(private val database: BugleDatabase) : RcsStatusHandler {

    override suspend fun onStatus(event: RcsEvent.Status): Boolean {
        val mapping = database.rcsMessageMapDao().find(event.messageId) ?: return false
        val state = when (event.status) {
            RcsMessageStatus.SENT -> MessageState.OUTGOING_COMPLETE

            RcsMessageStatus.DELIVERED,
            RcsMessageStatus.DISPLAYED,
            -> MessageState.OUTGOING_DELIVERED

            RcsMessageStatus.FAILED -> MessageState.OUTGOING_FAILED
        }
        return database.rcsMessageMapDao()
            .updateStatusForRcsMessage(mapping.messageId, state.toLegacyValue()) > 0
    }
}
