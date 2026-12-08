package dev.bipinnatus.messaging.core.data.rcs

import dev.bipinnatus.messaging.core.data.BugleDatabase
import dev.bipinnatus.messaging.core.domain.RcsClient
import dev.bipinnatus.messaging.core.domain.RcsSendOutcome
import dev.bipinnatus.messaging.core.domain.RcsSendRequest
import dev.bipinnatus.messaging.core.domain.TelephonySmsGateway

/** Result of one RCS dispatch attempt from the queue engine. */
enum class RcsDeliveryOutcome {
    /** Provider accepted the message; the row is final (status COMPLETE). */
    SENT,

    /** Provider unavailable / rejected; the row must be converted to the SMS lane. */
    FALLBACK,
}

/**
 * Dispatch seam between the queue engine's RCS branch and the Provider (u12/04).
 * [fallbackToSms] is the **only** conversion point: it flips `message_protocol` back to SMS
 * and attaches a telephony row, guarded by `message_protocol = 3` so a second call is a
 * no-op (fallback happens exactly once, then the normal SMS lane owns the row).
 */
interface RcsOutboundDelivery {
    suspend fun deliver(messageId: Long): RcsDeliveryOutcome

    suspend fun fallbackToSms(messageId: Long): Boolean
}

class RoomRcsOutboundDelivery(
    private val database: BugleDatabase,
    private val rcsClient: RcsClient,
    private val gateway: TelephonySmsGateway,
    private val clock: () -> Long = { System.currentTimeMillis() },
) : RcsOutboundDelivery {

    override suspend fun deliver(messageId: Long): RcsDeliveryOutcome {
        val outbound = readOutbound(messageId) ?: return RcsDeliveryOutcome.FALLBACK
        val outcome = rcsClient.send(
            RcsSendRequest(
                messageId = outbound.rcsMessageId,
                subId = outbound.subId,
                to = outbound.recipient,
                body = outbound.body,
            ),
        )
        return if (outcome is RcsSendOutcome.Accepted) {
            RcsDeliveryOutcome.SENT
        } else {
            RcsDeliveryOutcome.FALLBACK
        }
    }

    override suspend fun fallbackToSms(messageId: Long): Boolean {
        val outbound = readOutbound(messageId) ?: return false
        return insertTelephonyAndFlip(outbound, messageId)
    }

    private suspend fun insertTelephonyAndFlip(outbound: Outbound, messageId: Long): Boolean {
        // Check before the side effect: a second fallback must not leave a second telephony
        // row behind (the guarded UPDATE would reject it only after the insert).
        if (database.rcsMessageMapDao().messageProtocol(messageId) != RCS_PROTOCOL) return false
        val threadId = runCatching { gateway.getOrCreateThreadId(outbound.recipient) }.getOrNull()
        val uri = gateway.insertSentMessage(
            TelephonySmsGateway.SentSmsInsert(
                subId = outbound.subId,
                destination = outbound.recipient,
                text = outbound.body,
                dateMillis = clock(),
                threadId = threadId?.takeIf { it >= 0 },
            ),
        )
        return uri != null &&
            database.rcsMessageMapDao().markFallbackToSms(messageId, uri, clock()) > 0
    }

    private suspend fun readOutbound(messageId: Long): Outbound? {
        val map = database.rcsMessageMapDao().findByMessageId(messageId)
        val recipient = database.rcsMessageMapDao().conversationForMessage(messageId)
            ?.let { conversationId ->
                database.queueDao().findRecipientsForConversation(conversationId)
                    .firstOrNull { !it.isNullOrBlank() }
            }
        return if (map != null && recipient != null) {
            Outbound(
                rcsMessageId = map.rcsMessageId,
                subId = map.subId,
                recipient = recipient,
                body = database.queueDao().findMessageText(messageId).orEmpty(),
            )
        } else {
            null
        }
    }

    private data class Outbound(
        val rcsMessageId: String,
        val subId: Int,
        val recipient: String,
        val body: String,
    )

    private companion object {
        /** Protocol.RCS 的旧码值(回落前的唯一合法协议)。 */
        const val RCS_PROTOCOL = 3
    }
}
