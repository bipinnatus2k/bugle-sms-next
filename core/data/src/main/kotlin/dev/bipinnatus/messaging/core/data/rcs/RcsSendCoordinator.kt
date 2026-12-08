package dev.bipinnatus.messaging.core.data.rcs

import dev.bipinnatus.messaging.core.domain.DefaultSmsAppGate
import dev.bipinnatus.messaging.core.domain.OutgoingMessage
import dev.bipinnatus.messaging.core.domain.RcsAvailability
import dev.bipinnatus.messaging.core.domain.RcsClient
import dev.bipinnatus.messaging.core.domain.RcsRegistrationState
import dev.bipinnatus.messaging.core.domain.RcsSubscriptionSwitchStore
import kotlinx.coroutines.flow.first
import java.util.UUID

/**
 * Outbound eligibility gate (u12/04), called by `MessageRepository.sendMessage` before the
 * SMS path. RCS is used only when all of these hold:
 *
 * - the message shape is plain text (attachments/subject stay on the MMS/SMS path);
 * - the Provider is available and this subscription is registered;
 * - the destination is not known-unsupported (local policy + learned cache, ticket 04).
 *
 * Returning false simply lets the existing SMS path run — the fallback decision is made
 * before a row exists, so there is never a duplicate enqueue.
 */
class RcsSendCoordinator(
    private val store: RcsOutboundStore,
    private val rcsClient: RcsClient,
    /** Same non-default-SMS-app gate as the SMS path: not default = no row at all. */
    private val defaultSmsApp: DefaultSmsAppGate = DefaultSmsAppGate { true },
    /** Per-subscription switch (ticket 06): off = outbound never selects RCS. */
    private val switchStore: RcsSubscriptionSwitchStore? = null,
    private val newRcsMessageId: () -> String = { UUID.randomUUID().toString() },
    private val clock: () -> Long = { System.currentTimeMillis() },
) {

    suspend fun tryEnqueueAsRcs(message: OutgoingMessage): Boolean {
        val conversationId = message.conversationId.toLongOrNull()
        return conversationId != null &&
            isPlainText(message) &&
            enqueueWhenEligible(message, conversationId)
    }

    private fun isPlainText(message: OutgoingMessage): Boolean =
        message.attachments.isEmpty() &&
            message.subject == null &&
            message.subId >= 0 &&
            defaultSmsApp.isDefaultSmsApp()

    private suspend fun enqueueWhenEligible(
        message: OutgoingMessage,
        conversationId: Long,
    ): Boolean {
        val state = rcsClient.observeState(message.subId).first()
        val recipient = store.recipientOf(conversationId)
        val switchOn = switchStore?.isEnabled(message.subId) ?: true
        return switchOn &&
            state.availability != RcsAvailability.UNAVAILABLE &&
            state.registration == RcsRegistrationState.REGISTERED &&
            recipient != null &&
            rcsClient.queryCapability(recipient).text &&
            store.enqueue(message, newRcsMessageId(), clock())
    }
}
