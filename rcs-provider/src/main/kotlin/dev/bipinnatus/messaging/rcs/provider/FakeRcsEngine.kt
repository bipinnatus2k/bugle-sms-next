package dev.bipinnatus.messaging.rcs.provider

import dev.bipinnatus.messaging.core.rcs.contract.RcsContract
import dev.bipinnatus.messaging.core.rcs.contract.RcsIncomingMessage
import dev.bipinnatus.messaging.core.rcs.contract.RcsOutgoingMessage
import dev.bipinnatus.messaging.core.rcs.contract.RcsSendResult
import dev.bipinnatus.messaging.core.rcs.contract.RcsSubInfo

/**
 * Scriptable engine used until the Rust stack lands (ticket 07). No network, no native
 * code: it exists so the whole IPC chain can be exercised on any device/CI.
 *
 * Script knobs:
 * - [requireOtp]: `startForSub` stops at WAITING_FOR_OTP and fires `onOtpRequired`;
 * - [registrationOnStart]: state reported after a successful start;
 * - [lineStatus]: what `canServe` returns for started subscriptions;
 * - [nextSendResult]: what `sendText` returns (accepted/rejected scriptable);
 * - [injectIncoming] / [emitStatus] / [completeOtp]: drive callbacks from a test.
 */
class FakeRcsEngine(
    var requireOtp: Boolean = false,
    var requireTos: Boolean = false,
    /** null = any non-blank OTP is accepted; otherwise an exact match is required. */
    var expectedOtp: String? = null,
) : RcsEngine {

    override var callback: RcsEngineCallback? = null

    var registrationOnStart: Int = RcsContract.REG_REGISTERED
    var lineStatus: Int = RcsContract.LINE_ELIGIBLE
    var nextSendResult: RcsSendResult = RcsSendResult(true, RcsContract.REASON_OK, null)

    /** ToS id announced via `onTosRequired`; consent is accepted/declined by the client. */
    var tosId: String = "tos-v1"

    val sentMessages: MutableList<RcsOutgoingMessage> = mutableListOf()
    val ackedMessageIds: MutableList<String> = mutableListOf()
    val submittedOtps: MutableList<String> = mutableListOf()
    var lastTosConsent: Pair<String, Boolean>? = null
    private val startedSubIds = mutableSetOf<Int>()

    override fun startForSub(subscription: RcsSubInfo) {
        startedSubIds += subscription.subId
        when {
            requireTos -> {
                callback?.onProvisioningStateChanged(subscription.subId, RcsContract.PROV_IN_PROGRESS)
                callback?.onTosRequired(subscription.subId, tosId)
            }

            requireOtp -> {
                callback?.onProvisioningStateChanged(
                    subscription.subId,
                    RcsContract.PROV_WAITING_FOR_OTP,
                )
                callback?.onOtpRequired(subscription.subId)
            }

            else -> completeProvisioning(subscription.subId)
        }
    }

    override fun stopForSub(subId: Int) {
        startedSubIds -= subId
        callback?.onRegistrationStateChanged(subId, RcsContract.REG_UNREGISTERED, "stopped")
    }

    override fun canServe(subscription: RcsSubInfo): Int =
        if (subscription.subId in startedSubIds) lineStatus else RcsContract.LINE_UNKNOWN

    override fun sendText(message: RcsOutgoingMessage): RcsSendResult {
        sentMessages += message
        return nextSendResult
    }

    override fun ackInbound(messageIds: List<String>) {
        ackedMessageIds += messageIds
    }

    override fun submitOtp(subId: Int, otp: String): RcsSendResult {
        submittedOtps += otp
        val accepted = expectedOtp == null || otp == expectedOtp
        if (accepted) completeProvisioning(subId)
        return if (accepted) {
            RcsSendResult(true, RcsContract.REASON_OK, null)
        } else {
            RcsSendResult(false, RcsContract.REASON_INVALID_OTP, "invalid code")
        }
    }

    override fun submitTosConsent(subId: Int, tosId: String, accepted: Boolean): RcsSendResult {
        lastTosConsent = tosId to accepted
        if (accepted) {
            requireTos = false
            completeProvisioning(subId)
        } else {
            callback?.onProvisioningStateChanged(subId, RcsContract.PROV_NOT_PROVISIONED)
        }
        // The submission itself was delivered; declining leaves provisioning retryable.
        return RcsSendResult(true, RcsContract.REASON_OK, null)
    }

    override fun shutdown() {
        startedSubIds.clear()
    }

    private fun completeProvisioning(subId: Int) {
        callback?.onProvisioningStateChanged(subId, RcsContract.PROV_CONFIGURED)
        // Registration goes through REGISTERING so the UI's intermediate state is real.
        callback?.onRegistrationStateChanged(subId, RcsContract.REG_REGISTERING, null)
        callback?.onRegistrationStateChanged(subId, registrationOnStart, null)
    }

    fun injectIncoming(message: RcsIncomingMessage) {
        callback?.onIncomingMessage(message)
    }

    fun emitStatus(messageId: String, status: Int, reason: String? = null) {
        callback?.onMessageStatus(messageId, status, reason)
    }
}
