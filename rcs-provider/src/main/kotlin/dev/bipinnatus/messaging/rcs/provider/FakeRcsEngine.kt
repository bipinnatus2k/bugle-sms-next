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
) : RcsEngine {

    override var callback: RcsEngineCallback? = null

    var registrationOnStart: Int = RcsContract.REG_REGISTERED
    var lineStatus: Int = RcsContract.LINE_ELIGIBLE
    var nextSendResult: RcsSendResult = RcsSendResult(true, RcsContract.REASON_OK, null)

    val sentMessages: MutableList<RcsOutgoingMessage> = mutableListOf()
    val ackedMessageIds: MutableList<String> = mutableListOf()
    private val startedSubIds = mutableSetOf<Int>()

    override fun startForSub(subscription: RcsSubInfo) {
        startedSubIds += subscription.subId
        if (requireOtp) {
            callback?.onProvisioningStateChanged(subscription.subId, RcsContract.PROV_WAITING_FOR_OTP)
            callback?.onOtpRequired(subscription.subId)
        } else {
            callback?.onProvisioningStateChanged(subscription.subId, RcsContract.PROV_CONFIGURED)
            callback?.onRegistrationStateChanged(
                subscription.subId,
                registrationOnStart,
                null,
            )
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

    override fun shutdown() {
        startedSubIds.clear()
    }

    /** Ticket 06's OTP success path: provisioning completes and the subscription registers. */
    fun completeOtp(subId: Int) {
        callback?.onProvisioningStateChanged(subId, RcsContract.PROV_CONFIGURED)
        callback?.onRegistrationStateChanged(subId, RcsContract.REG_REGISTERED, null)
    }

    fun injectIncoming(message: RcsIncomingMessage) {
        callback?.onIncomingMessage(message)
    }

    fun emitStatus(messageId: String, status: Int, reason: String? = null) {
        callback?.onMessageStatus(messageId, status, reason)
    }
}
