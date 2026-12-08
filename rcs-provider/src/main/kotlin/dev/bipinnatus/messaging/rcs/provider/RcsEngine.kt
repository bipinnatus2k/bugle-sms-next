package dev.bipinnatus.messaging.rcs.provider

import dev.bipinnatus.messaging.core.rcs.contract.RcsIncomingMessage
import dev.bipinnatus.messaging.core.rcs.contract.RcsOutgoingMessage
import dev.bipinnatus.messaging.core.rcs.contract.RcsSendResult
import dev.bipinnatus.messaging.core.rcs.contract.RcsSubInfo

/**
 * The Provider's protocol seam. [RcsProviderService] does AIDL adaptation, caller trust and
 * token management only; this interface is where the Rust stack (ticket 07/08) plugs in.
 * Wire-int states use the `RcsContract` constants directly — this module is Provider-only,
 * so no second vocabulary is needed.
 */
interface RcsEngine {

    var callback: RcsEngineCallback?

    fun startForSub(subscription: RcsSubInfo)

    fun stopForSub(subId: Int)

    /** Line eligibility: one of `RcsContract.LINE_*`. */
    fun canServe(subscription: RcsSubInfo): Int

    fun sendText(message: RcsOutgoingMessage): RcsSendResult

    fun ackInbound(messageIds: List<String>)

    /** v2: user-entered one-time code; rejection is retryable (REASON_INVALID_OTP). */
    fun submitOtp(subId: Int, otp: String): RcsSendResult

    /** v2: ToS consent; declining leaves the subscription unprovisioned and retryable. */
    fun submitTosConsent(subId: Int, tosId: String, accepted: Boolean): RcsSendResult

    fun shutdown()
}

/** Provider → app events, forwarded to every attached client callback. */
interface RcsEngineCallback {
    fun onRegistrationStateChanged(subId: Int, state: Int, reason: String?)

    fun onProvisioningStateChanged(subId: Int, state: Int)

    fun onIncomingMessage(message: RcsIncomingMessage)

    fun onMessageStatus(messageId: String, status: Int, reason: String?)

    fun onOtpRequired(subId: Int)

    fun onTosRequired(subId: Int, tosId: String)
}
