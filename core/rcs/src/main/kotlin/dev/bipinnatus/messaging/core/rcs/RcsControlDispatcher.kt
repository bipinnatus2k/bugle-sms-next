package dev.bipinnatus.messaging.core.rcs

import android.os.DeadObjectException
import dev.bipinnatus.messaging.core.domain.RcsControl
import dev.bipinnatus.messaging.core.domain.RcsControlResult
import dev.bipinnatus.messaging.core.domain.RcsSendFailure
import dev.bipinnatus.messaging.core.rcs.contract.IRcsProvider
import dev.bipinnatus.messaging.core.rcs.contract.RcsSendResult
import dev.bipinnatus.messaging.core.rcs.contract.RcsSubInfo

/**
 * Executes [RcsControl] commands over the attached Provider (u12/06). Appended-method
 * capability is checked against the negotiated layout, so an old v1 Provider degrades to
 * [RcsControlResult.Unsupported] instead of a bind failure.
 */
internal class RcsControlDispatcher(private val transport: ProviderTransport) {

    fun execute(command: RcsControl): RcsControlResult = when (command) {
        is RcsControl.StartSubscription -> runCommand { provider, token ->
            provider.startForSub(token, command.toContract())
        }

        is RcsControl.StopSubscription -> runCommand { provider, token ->
            provider.stopForSub(token, command.subId)
        }

        is RcsControl.SubmitOtp -> if (transport.supportsProviderMethod("submitOtp")) {
            runResult { provider, token ->
                provider.submitOtp(token, command.subId, command.otp)
            }
        } else {
            RcsControlResult.Unsupported
        }

        is RcsControl.SubmitTosConsent ->
            if (transport.supportsProviderMethod("submitTosConsent")) {
                runResult { provider, token ->
                    provider.submitTosConsent(
                        token,
                        command.subId,
                        command.tosId,
                        command.accepted,
                    )
                }
            } else {
                RcsControlResult.Unsupported
            }
    }

    private fun runCommand(block: (IRcsProvider, String) -> Unit): RcsControlResult {
        val result = transport.call(block)
        return if (result.isSuccess) {
            RcsControlResult.Success
        } else {
            RcsControlResult.Rejected(
                reason = if (result.exceptionOrNull() is DeadObjectException) {
                    RcsSendFailure.PROVIDER_UNAVAILABLE
                } else {
                    RcsSendFailure.INTERNAL
                },
                detail = result.exceptionOrNull()?.message,
            )
        }
    }

    private fun runResult(block: (IRcsProvider, String) -> RcsSendResult): RcsControlResult {
        val result = transport.call(block)
        val wire = result.getOrNull() ?: return RcsControlResult.Rejected(
            reason = if (result.exceptionOrNull() is DeadObjectException) {
                RcsSendFailure.PROVIDER_UNAVAILABLE
            } else {
                RcsSendFailure.INTERNAL
            },
            detail = result.exceptionOrNull()?.message,
        )
        val failure = RcsContractMapper.sendFailure(wire.accepted, wire.reasonCode)
        return if (failure == null) {
            RcsControlResult.Success
        } else {
            RcsControlResult.Rejected(failure, wire.reason)
        }
    }

    private fun RcsControl.StartSubscription.toContract() = RcsSubInfo(
        subId = subId,
        // The Provider resolves slot/IMSI itself from its privileged telephony access; the
        // app never reads IMSI (ticket 08's main-app grep gate).
        slotIndex = subId,
        msisdn = msisdn,
        imsi = null,
        mccMnc = null,
    )
}
