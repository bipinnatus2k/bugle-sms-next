package dev.bipinnatus.messaging.arch.data.queue

import dev.bipinnatus.messaging.arch.model.MessageState
import dev.bipinnatus.messaging.arch.model.RetryLimits

/** One transport send attempt for an outbox row. */
data class SmsSendRequest(
    val messageId: Long,
    val messageUri: String,
    val recipient: String?,
    val text: String,
    val subId: Int,
    val epoch: Int,
    val attemptId: Int,
    val partsTotal: Int = 1,
)

/** Result of one transport send attempt; null `resultCodes` means no receipt data. */
data class TransportResult(
    val resultCodes: List<Int>? = null,
    val timedOut: Boolean = false,
)

fun interface SmsTransport {
    suspend fun send(request: SmsSendRequest): TransportResult
}

/** Telephony provider mirror boundary; false means the mirror write was lost. */
interface TelephonyGateway {
    suspend fun updateSmsStatus(messageUri: String, state: MessageState, now: Long): Boolean
}

/** Durable wake-up seam (foreground service / WorkManager in the app layer). */
interface QueueTrigger {
    fun pokeNow(subId: Int)
    fun pokeAfter(delayMillis: Long, subId: Int)
}

/** Tunable policy for the send queue; defaults mirror [RetryLimits]. */
data class QueueConfig(
    val sendTimeoutMs: Long = RetryLimits.SEND_HARD_TIMEOUT_MS,
    val resendWindowMs: Long = RetryLimits.RESEND_WINDOW_MS,
    val downloadWindowMs: Long = RetryLimits.DOWNLOAD_WINDOW_MS,
    val maxSendRetries: Int = RetryLimits.MAX_SEND_RETRIES,
    val receiptGraceMs: Long = RetryLimits.RECEIPT_GRACE_MS,
    val isEmergencyNumber: (String?) -> Boolean = { false },
)
