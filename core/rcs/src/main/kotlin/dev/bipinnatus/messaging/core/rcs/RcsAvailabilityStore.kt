package dev.bipinnatus.messaging.core.rcs

import dev.bipinnatus.messaging.core.domain.RcsAvailability
import dev.bipinnatus.messaging.core.domain.RcsProvisioningState
import dev.bipinnatus.messaging.core.domain.RcsRegistrationState
import dev.bipinnatus.messaging.core.domain.RcsState
import dev.bipinnatus.messaging.core.domain.RcsUnavailableReason
import dev.bipinnatus.messaging.core.rcs.contract.RcsContract
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update

/**
 * Provider-wide availability plus per-subscription registration/provisioning. The three
 * sources are merged into one [RcsState] per subscription so the settings UI and the send
 * path read a single snapshot.
 *
 * Availability starts [RcsAvailability.UNAVAILABLE] and a Provider rejection / contract
 * mismatch keeps it there; [markConnected] emits `DEGRADED` when the negotiated contract
 * version is older than ours (the Provider simply lacks appended capabilities).
 */
class RcsAvailabilityStore(
    private val localContractVersion: Int = RcsContract.VERSION,
) {

    private val availability = MutableStateFlow(RcsState(RcsAvailability.UNAVAILABLE))
    private val registrations = MutableStateFlow<Map<Int, RcsRegistrationState>>(emptyMap())
    private val provisionings = MutableStateFlow<Map<Int, RcsProvisioningState>>(emptyMap())

    val state: StateFlow<RcsState> = availability.asStateFlow()

    fun markConnected(
        label: String,
        contractVersion: Int,
        provisioningSupported: Boolean = false,
    ) {
        val degraded = contractVersion < localContractVersion
        availability.value = RcsState(
            availability = if (degraded) RcsAvailability.DEGRADED else RcsAvailability.AVAILABLE,
            providerLabel = label,
            contractVersion = contractVersion,
            detail = if (degraded) "contract v$contractVersion" else null,
            provisioningSupported = provisioningSupported,
        )
    }

    fun markUnavailable(reason: RcsUnavailableReason, detail: String? = null) {
        availability.value = RcsState(
            availability = RcsAvailability.UNAVAILABLE,
            reason = reason,
            detail = detail,
        )
        registrations.value = emptyMap()
        provisionings.value = emptyMap()
    }

    fun registrationChanged(subId: Int, state: RcsRegistrationState) {
        registrations.update { it + (subId to state) }
    }

    fun provisioningChanged(subId: Int, state: RcsProvisioningState) {
        provisionings.update { it + (subId to state) }
    }

    fun observeState(subId: Int): Flow<RcsState> =
        combine(availability, registrations, provisionings) { base, registered, provisioned ->
            base.copy(
                subId = subId,
                registration = registered[subId] ?: RcsRegistrationState.UNREGISTERED,
                provisioning = provisioned[subId] ?: RcsProvisioningState.NOT_PROVISIONED,
            )
        }
}
