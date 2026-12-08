package dev.bipinnatus.messaging.core.rcs

import dev.bipinnatus.messaging.core.domain.RcsMessageStatus
import dev.bipinnatus.messaging.core.domain.RcsProvisioningState
import dev.bipinnatus.messaging.core.domain.RcsRegistrationState
import dev.bipinnatus.messaging.core.domain.RcsSendFailure
import dev.bipinnatus.messaging.core.rcs.contract.RcsContract

/**
 * Wire-int ↔ domain-enum mapping for the AIDL callback/result surfaces. Unknown integers
 * map to the safe value on every axis: unknown status → FAILED (ticket 04: never interpret
 * an unknown reason as a soft network rejection), unknown registration → FAILED,
 * unknown provisioning → NOT_PROVISIONED.
 */
internal object RcsContractMapper {

    fun registrationState(wire: Int): RcsRegistrationState = when (wire) {
        RcsContract.REG_UNREGISTERED -> RcsRegistrationState.UNREGISTERED
        RcsContract.REG_REGISTERING -> RcsRegistrationState.REGISTERING
        RcsContract.REG_REGISTERED -> RcsRegistrationState.REGISTERED
        else -> RcsRegistrationState.FAILED
    }

    fun provisioningState(wire: Int): RcsProvisioningState = when (wire) {
        RcsContract.PROV_NOT_PROVISIONED -> RcsProvisioningState.NOT_PROVISIONED
        RcsContract.PROV_IN_PROGRESS -> RcsProvisioningState.IN_PROGRESS
        RcsContract.PROV_WAITING_FOR_OTP -> RcsProvisioningState.WAITING_FOR_OTP
        RcsContract.PROV_CONFIGURED -> RcsProvisioningState.CONFIGURED
        RcsContract.PROV_DISABLED_BY_CARRIER -> RcsProvisioningState.DISABLED_BY_CARRIER
        else -> RcsProvisioningState.NOT_PROVISIONED
    }

    fun messageStatus(wire: Int): RcsMessageStatus = when (wire) {
        RcsContract.STATUS_SENT -> RcsMessageStatus.SENT
        RcsContract.STATUS_DELIVERED -> RcsMessageStatus.DELIVERED
        RcsContract.STATUS_DISPLAYED -> RcsMessageStatus.DISPLAYED
        else -> RcsMessageStatus.FAILED
    }

    /** A null [RcsSendResult] or a null result object is always a failure (ticket 04). */
    fun sendFailure(accepted: Boolean, reasonCode: Int): RcsSendFailure? = when {
        accepted -> null
        reasonCode == RcsContract.REASON_NOT_ATTACHED -> RcsSendFailure.NOT_ATTACHED
        reasonCode == RcsContract.REASON_NOT_REGISTERED -> RcsSendFailure.NOT_REGISTERED
        reasonCode == RcsContract.REASON_UNSUPPORTED -> RcsSendFailure.UNSUPPORTED
        reasonCode == RcsContract.REASON_INVALID_OTP -> RcsSendFailure.INVALID_OTP
        else -> RcsSendFailure.INTERNAL
    }
}
