package dev.bipinnatus.messaging.arch.model

/** Key that correlates a receipt with one attempt of one message. */
data class ReceiptKey(
    val messageUri: String,
    val epoch: Int,
    val attemptId: Int,
    val partId: Int,
)

/** Delivery-report normalization (mirrored from the legacy SendStatusReceiver table). */
object DeliveryReportPolicy {
    const val STATUS_COMPLETE: Int = 0
    const val STATUS_PENDING: Int = 32
    const val STATUS_FAILED: Int = 64

    /**
     * CDMA ("3gpp2") status bytes are normalized to telephony STATUS; GSM ("3gpp") bytes
     * pass through unchanged.
     */
    fun normalizeTelephonyStatus(resultCode: Int, format: String?): Int {
        if (format != "3gpp2") return resultCode
        val errorClass = (resultCode shr 24) and 0x03
        val statusCode = (resultCode shr 16) and 0x3f
        return when (errorClass) {
            0 -> if (statusCode == 0x02) STATUS_COMPLETE else STATUS_PENDING
            2 -> STATUS_PENDING
            3 -> STATUS_FAILED
            else -> STATUS_PENDING
        }
    }

    /**
     * Mapping of a normalised delivery report to the new message state.
     * PENDING means "no definitive delivery result yet" -> keep the current state.
     */
    fun messageStateFor(status: Int, current: MessageState): MessageState = when (status) {
        STATUS_COMPLETE -> MessageState.OUTGOING_DELIVERED
        STATUS_FAILED -> MessageState.OUTGOING_FAILED
        else -> current
    }
}
