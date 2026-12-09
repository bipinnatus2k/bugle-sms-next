package dev.bipinnatus.messaging.core.rcs

import dev.bipinnatus.messaging.core.domain.RcsEvent
import dev.bipinnatus.messaging.core.domain.RcsIncoming
import dev.bipinnatus.messaging.core.domain.RcsMessageStatus
import dev.bipinnatus.messaging.core.domain.RcsProvisioningState
import dev.bipinnatus.messaging.core.domain.RcsRegistrationState
import dev.bipinnatus.messaging.core.rcs.contract.RcsContract
import dev.bipinnatus.messaging.core.rcs.contract.RcsIncomingMessage
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RcsCallbackRouterTest {

    @Test
    fun incomingMessage_mapsToDomainEvent() = runTest {
        val router = RcsCallbackRouter(backgroundScope)
        val received = mutableListOf<RcsEvent>()
        backgroundScope.launch { router.events.collect { received += it } }
        runCurrent()

        router.binder.onIncomingMessage(
            RcsIncomingMessage(
                messageId = "m1",
                subId = 0,
                fromUri = "+10086",
                contentType = "text/plain",
                body = "hi",
                serverTimestampMillis = 123L,
                groupId = null,
            ),
        )
        runCurrent()

        assertEquals(
            listOf(
                RcsEvent.Incoming(
                    RcsIncoming("m1", 0, "+10086", "text/plain", "hi", 123L, null),
                ),
            ),
            received,
        )
    }

    @Test
    fun statusAndStateCallbacks_mapKnownAndUnknownCodes() = runTest {
        val router = RcsCallbackRouter(backgroundScope)
        val received = mutableListOf<RcsEvent>()
        backgroundScope.launch { router.events.collect { received += it } }
        runCurrent()

        router.binder.onMessageStatus("m1", RcsContract.STATUS_DELIVERED, null)
        router.binder.onMessageStatus("m2", UNKNOWN_CODE, "unknown")
        router.binder.onRegistrationStateChanged(0, RcsContract.REG_REGISTERED, null)
        router.binder.onProvisioningStateChanged(0, RcsContract.PROV_WAITING_FOR_OTP)
        router.binder.onOtpRequired(0)
        runCurrent()

        assertEquals(
            listOf(
                RcsEvent.Status("m1", RcsMessageStatus.DELIVERED, null),
                // Unknown status is a failure, never a soft network rejection (ticket 04).
                RcsEvent.Status("m2", RcsMessageStatus.FAILED, "unknown"),
                RcsEvent.Registration(0, RcsRegistrationState.REGISTERED, null),
                RcsEvent.Provisioning(0, RcsProvisioningState.WAITING_FOR_OTP),
                RcsEvent.OtpRequired(0),
            ),
            received,
        )
    }

    @Test
    fun repeatedRegistrationAndStatus_withinWindow_areDropped() = runTest {
        var now = 0L
        val router = RcsCallbackRouter(
            scope = backgroundScope,
            clock = { now },
            debounceWindowMillis = 500,
        )
        val received = mutableListOf<RcsEvent>()
        backgroundScope.launch { router.events.collect { received += it } }
        runCurrent()

        router.binder.onRegistrationStateChanged(0, RcsContract.REG_REGISTERED, null)
        router.binder.onRegistrationStateChanged(0, RcsContract.REG_REGISTERED, null)
        router.binder.onMessageStatus("m1", RcsContract.STATUS_DELIVERED, null)
        router.binder.onMessageStatus("m1", RcsContract.STATUS_DELIVERED, null)
        runCurrent()

        assertEquals("identical repeats within the window are debounced", 2, received.size)

        now = 600
        router.binder.onMessageStatus("m1", RcsContract.STATUS_DELIVERED, null)
        runCurrent()

        assertEquals("a later repeat passes through", 3, received.size)
    }

    private companion object {
        const val UNKNOWN_CODE = 99
    }
}
