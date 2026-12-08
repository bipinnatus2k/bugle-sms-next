package dev.bipinnatus.messaging.core.rcs

import dev.bipinnatus.messaging.core.domain.RcsAvailability
import dev.bipinnatus.messaging.core.domain.RcsProvisioningState
import dev.bipinnatus.messaging.core.domain.RcsRegistrationState
import dev.bipinnatus.messaging.core.domain.RcsUnavailableReason
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class RcsAvailabilityStoreTest {

    @Test
    fun startsUnavailable() {
        assertEquals(RcsAvailability.UNAVAILABLE, RcsAvailabilityStore().state.value.availability)
    }

    @Test
    fun markConnected_sameVersion_isAvailable() {
        val store = RcsAvailabilityStore(localContractVersion = 1)

        store.markConnected(label = "Test", contractVersion = 1)

        assertEquals(RcsAvailability.AVAILABLE, store.state.value.availability)
        assertEquals("Test", store.state.value.providerLabel)
        assertEquals(1, store.state.value.contractVersion)
        assertEquals(null, store.state.value.reason)
    }

    @Test
    fun markConnected_olderProvider_isDegraded() {
        val store = RcsAvailabilityStore(localContractVersion = 2)

        store.markConnected(label = "Old", contractVersion = 1)

        assertEquals(RcsAvailability.DEGRADED, store.state.value.availability)
        assertEquals("contract v1", store.state.value.detail)
    }

    @Test
    fun markUnavailable_clearsPerSubscriptionState() = runTest {
        val store = RcsAvailabilityStore()
        store.markConnected(label = "Test", contractVersion = 1)
        store.registrationChanged(0, RcsRegistrationState.REGISTERED)
        store.provisioningChanged(0, RcsProvisioningState.CONFIGURED)

        store.markUnavailable(RcsUnavailableReason.DEAD_OBJECT)

        assertEquals(RcsAvailability.UNAVAILABLE, store.state.value.availability)
        assertEquals(RcsUnavailableReason.DEAD_OBJECT, store.state.value.reason)
        val perSub = store.observeState(0).first()
        assertEquals(RcsRegistrationState.UNREGISTERED, perSub.registration)
        assertEquals(RcsProvisioningState.NOT_PROVISIONED, perSub.provisioning)
    }

    @Test
    fun observeState_mergesRegistrationAndProvisioningPerSub() = runTest {
        val store = RcsAvailabilityStore()
        store.markConnected(label = "Test", contractVersion = 1)
        store.registrationChanged(0, RcsRegistrationState.REGISTERING)
        store.registrationChanged(1, RcsRegistrationState.REGISTERED)
        store.provisioningChanged(1, RcsProvisioningState.WAITING_FOR_OTP)

        val subZero = store.observeState(0).first()
        val subOne = store.observeState(1).first()

        assertEquals(RcsRegistrationState.REGISTERING, subZero.registration)
        assertEquals(RcsProvisioningState.NOT_PROVISIONED, subZero.provisioning)
        assertEquals(RcsRegistrationState.REGISTERED, subOne.registration)
        assertEquals(RcsProvisioningState.WAITING_FOR_OTP, subOne.provisioning)
    }
}
