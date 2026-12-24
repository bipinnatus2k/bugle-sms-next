package dev.bipinnatus.messaging.arch.model

/** Why an outbox item is waiting or failed. WAIT_* values are prerequisites, not failures. */
enum class FailureReason {
    NONE,
    NO_SERVICE,
    RADIO_OFF,
    GENERIC_FAILURE,
    TIMEOUT,
    NULL_PDU,
    EMPTY_ADDRESS,
    EMERGENCY_NUMBER,
    TELEPHONY_LOST,
    WINDOW_EXPIRED,
    MMS_EXPIRED,
    MMS_TRANSIENT,
    MMS_PERMANENT,
    INVALID_PDU,
    NOT_DEFAULT_APP,
    NO_SUBSCRIPTION,
    SIM_CHANGED,
    NO_NETWORK,
    NO_CAPABILITY,
    PERMISSION_DENIED,
    DEVICE_LOCKED,
    INTERRUPTED,
}

/** Normalized outcome of one send attempt (see OutcomeClassifier). */
enum class SendOutcome { SENT, RETRYABLE, WAIT_RADIO, WAIT_NETWORK, TERMINAL }

data class SmsAttemptOutcome(
    val outcome: SendOutcome,
    val reason: FailureReason,
)

/** SmsManager result codes mirrored as ints so this module stays pure JVM. */
object SmsResultCodes {
    const val RESULT_OK: Int = -1
    const val RESULT_ERROR_GENERIC_FAILURE: Int = 1
    const val RESULT_ERROR_RADIO_OFF: Int = 2
    const val RESULT_ERROR_NULL_PDU: Int = 3
    const val RESULT_ERROR_NO_SERVICE: Int = 4
}

/**
 * Pure SMS result classification.
 *
 * LegacyPolicy keeps the 1:1 AOSP mapping (GENERIC/RADIO_OFF/unknown are permanent,
 * only NO_SERVICE retries) so the behaviour change is explicit and test-locked.
 */
object SmsResultPolicy {

    /**
     * Multi-part aggregation: worst part decides.
     * Legacy failure levels: OK(0) < NO_SERVICE(temp=1) < everything else(permanent=2).
     */
    fun classifyAggregate(
        resultCodes: List<Int>,
        emergency: Boolean = false,
        legacy: Boolean = false,
    ): SmsAttemptOutcome {
        require(resultCodes.isNotEmpty()) { "at least one part result is required" }
        val allOk = resultCodes.all { it == SmsResultCodes.RESULT_OK }
        if (allOk) return SmsAttemptOutcome(SendOutcome.SENT, FailureReason.NONE)
        if (emergency) return SmsAttemptOutcome(SendOutcome.TERMINAL, FailureReason.EMERGENCY_NUMBER)

        if (legacy) {
            val hasTemporary = resultCodes.any { it == SmsResultCodes.RESULT_ERROR_NO_SERVICE }
            val hasPermanent = resultCodes.any {
                it != SmsResultCodes.RESULT_OK && it != SmsResultCodes.RESULT_ERROR_NO_SERVICE
            }
            return when {
                hasPermanent -> SmsAttemptOutcome(SendOutcome.TERMINAL, legacyReasonFor(resultCodes))
                hasTemporary -> SmsAttemptOutcome(SendOutcome.RETRYABLE, FailureReason.NO_SERVICE)
                else -> SmsAttemptOutcome(SendOutcome.TERMINAL, FailureReason.GENERIC_FAILURE)
            }
        }

        // New policy: prerequisites are waits (do not consume budget), ambiguous errors retry
        // within budget (the settler turns them terminal once maxRetries is reached).
        if (resultCodes.any { it == SmsResultCodes.RESULT_ERROR_NULL_PDU }) {
            return SmsAttemptOutcome(SendOutcome.TERMINAL, FailureReason.NULL_PDU)
        }
        if (resultCodes.any { it == SmsResultCodes.RESULT_ERROR_RADIO_OFF }) {
            return SmsAttemptOutcome(SendOutcome.WAIT_RADIO, FailureReason.RADIO_OFF)
        }
        if (resultCodes.any {
                it != SmsResultCodes.RESULT_OK &&
                    it != SmsResultCodes.RESULT_ERROR_NO_SERVICE
            }
        ) {
            return SmsAttemptOutcome(SendOutcome.RETRYABLE, FailureReason.GENERIC_FAILURE)
        }
        return SmsAttemptOutcome(SendOutcome.RETRYABLE, FailureReason.NO_SERVICE)
    }

    private fun legacyReasonFor(codes: List<Int>): FailureReason = when {
        codes.any { it == SmsResultCodes.RESULT_ERROR_NULL_PDU } -> FailureReason.NULL_PDU
        codes.any { it == SmsResultCodes.RESULT_ERROR_RADIO_OFF } -> FailureReason.RADIO_OFF
        codes.any { it == SmsResultCodes.RESULT_ERROR_GENERIC_FAILURE } -> FailureReason.GENERIC_FAILURE
        else -> FailureReason.GENERIC_FAILURE
    }

    /** Transport threw / hard timeout: retryable with an explicit reason. */
    fun timeout(): SmsAttemptOutcome = SmsAttemptOutcome(SendOutcome.RETRYABLE, FailureReason.TIMEOUT)

    /** Invalid/empty address or segmentation failure: terminal. */
    fun invalid(): SmsAttemptOutcome = SmsAttemptOutcome(SendOutcome.TERMINAL, FailureReason.EMPTY_ADDRESS)
}

/** MMS failure taxonomy (ranges mirrored from PduHeaders legacy constants). */
enum class MmsErrorKind { NONE, AUTO_RETRY, MANUAL_RETRY, NO_RETRY }

object MmsFailurePolicy {
    private const val RETRIEVE_STATUS_OK = 0x80
    private const val RETRIEVE_STATUS_ERROR_TRANSIENT_FAILURE = 0xC0
    private const val RETRIEVE_STATUS_ERROR_PERMANENT_FAILURE = 0xE0
    private const val RESPONSE_STATUS_OK = 0x80
    private const val RESPONSE_STATUS_ERROR_TRANSIENT_FAILURE = 0xC0
    private const val RESPONSE_STATUS_ERROR_PERMANENT_FAILURE = 0xE0

    fun classifyRetrieveStatus(status: Int): MmsErrorKind = when {
        status == RETRIEVE_STATUS_OK -> MmsErrorKind.NONE
        status in RETRIEVE_STATUS_ERROR_TRANSIENT_FAILURE until RETRIEVE_STATUS_ERROR_PERMANENT_FAILURE ->
            MmsErrorKind.AUTO_RETRY
        status >= RETRIEVE_STATUS_ERROR_PERMANENT_FAILURE -> MmsErrorKind.NO_RETRY
        else -> MmsErrorKind.NO_RETRY
    }

    fun classifySendResponseStatus(status: Int): MmsErrorKind = when {
        status == RESPONSE_STATUS_OK -> MmsErrorKind.NONE
        status in RESPONSE_STATUS_ERROR_TRANSIENT_FAILURE until RESPONSE_STATUS_ERROR_PERMANENT_FAILURE ->
            MmsErrorKind.AUTO_RETRY
        status >= RESPONSE_STATUS_ERROR_PERMANENT_FAILURE -> MmsErrorKind.MANUAL_RETRY
        else -> MmsErrorKind.NO_RETRY
    }

    /** HTTP status for the fallback transport: 408/429/5xx transient, other 4xx permanent. */
    fun classifyHttpStatus(http: Int): MmsErrorKind = when {
        http in 200..299 -> MmsErrorKind.NONE
        http == 408 || http == 429 || http in 500..599 -> MmsErrorKind.AUTO_RETRY
        http in 400..499 -> MmsErrorKind.NO_RETRY
        else -> MmsErrorKind.AUTO_RETRY
    }

    fun classifyIoFailure(): MmsErrorKind = MmsErrorKind.AUTO_RETRY

    /** Transport-level failures may degrade once to the HTTP fallback; carrier rejections must not. */
    fun shouldFallback(isTransportFailure: Boolean): Boolean = isTransportFailure
}

/** Retry/window constants kept identical to the legacy values unless noted. */
object RetryLimits {
    const val RESEND_WINDOW_MS: Long = 20L * 60L * 1000L
    const val DOWNLOAD_WINDOW_MS: Long = 20L * 60L * 1000L
    const val INITIAL_BACKOFF_MS: Long = 5_000L
    const val MAX_BACKOFF_MS: Long = 2L * 60L * 60L * 1000L
    const val MAX_SEND_RETRIES: Int = 3
    const val SEND_HARD_TIMEOUT_MS: Long = 5L * 60L * 1000L

    /** Time granted after an interrupted dispatch for a late receipt to settle the row. */
    const val RECEIPT_GRACE_MS: Long = 10_000L

    fun backoffDelayMs(attempt: Int): Long {
        var delay = INITIAL_BACKOFF_MS
        var n = attempt - 1
        while (n > 0 && delay < MAX_BACKOFF_MS) {
            delay = minOf(delay * 2, MAX_BACKOFF_MS)
            n--
        }
        return delay
    }
}

/** Snapshot of one outbox row needed by the pure gate. */
data class OutboxItem(
    val messageId: Long,
    val status: MessageState,
    val protocol: MessageProtocol,
    val retryStartTimestamp: Long,
    val nextAttemptAt: Long,
    val routeSubId: Int,
    val routeSimId: String,
    val epoch: Int = 0,
    val attemptId: Int = 0,
    val budgetUsed: Int = 0,
    val mmsExpiryMillis: Long? = null,
    val smsMessageUri: String? = null,
)

sealed interface GateDecision {
    data object Ready : GateDecision
    data class Wait(val reason: FailureReason) : GateDecision
    data class Expire(val reason: FailureReason) : GateDecision
}

/**
 * Prerequisite evaluation: WAIT never consumes attempt budget, EXPIRE is terminal.
 * Role/user capability is checked before window expiry: a non-default app pauses forever
 * instead of expiring work the user may still want.
 */
object SendGate {
    fun evaluate(
        item: OutboxItem,
        snapshot: PlatformSnapshot,
        now: Long,
        resendWindowMs: Long = RetryLimits.RESEND_WINDOW_MS,
        downloadWindowMs: Long = RetryLimits.DOWNLOAD_WINDOW_MS,
        permissionGranted: Boolean = snapshot.permissions.smsSend,
    ): GateDecision {
        if (snapshot.userRole != UserRole.PRIMARY) return GateDecision.Wait(FailureReason.NO_CAPABILITY)
        if (!snapshot.isDefaultSmsApp) return GateDecision.Wait(FailureReason.NOT_DEFAULT_APP)
        if (!permissionGranted) return GateDecision.Wait(FailureReason.PERMISSION_DENIED)
        // Direct Boot / before first unlock: user-locked may not send; WAIT consumes no budget.
        if (!snapshot.isUnlocked) return GateDecision.Wait(FailureReason.DEVICE_LOCKED)

        val expiry = item.mmsExpiryMillis ?: 0L
        if (item.protocol == MessageProtocol.MMS && expiry > 0L && now >= expiry) {
            return GateDecision.Expire(FailureReason.MMS_EXPIRED)
        }
        val window = if (item.protocol == MessageProtocol.MMS) downloadWindowMs else resendWindowMs
        if (now - item.retryStartTimestamp >= window) {
            return GateDecision.Expire(FailureReason.WINDOW_EXPIRED)
        }

        val sim = snapshot.simFor(item.routeSubId)
            ?: return GateDecision.Wait(FailureReason.NO_SUBSCRIPTION)
        if (item.routeSimId.isNotEmpty() && sim.simId != item.routeSimId) {
            return GateDecision.Wait(FailureReason.SIM_CHANGED)
        }
        if (snapshot.radioState == RadioState.OFF) {
            return GateDecision.Wait(FailureReason.RADIO_OFF)
        }
        if (item.protocol == MessageProtocol.MMS && snapshot.networkState == NetworkState.DISCONNECTED) {
            return GateDecision.Wait(FailureReason.NO_NETWORK)
        }
        return GateDecision.Ready
    }
}
