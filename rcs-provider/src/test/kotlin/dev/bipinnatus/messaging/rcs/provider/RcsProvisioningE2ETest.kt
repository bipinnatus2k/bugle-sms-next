package dev.bipinnatus.messaging.rcs.provider

import android.content.ComponentName
import android.content.Intent
import android.content.pm.ResolveInfo
import android.content.pm.ServiceInfo
import dev.bipinnatus.messaging.core.domain.RcsControl
import dev.bipinnatus.messaging.core.domain.RcsControlResult
import dev.bipinnatus.messaging.core.domain.RcsEvent
import dev.bipinnatus.messaging.core.domain.RcsProvisioningState
import dev.bipinnatus.messaging.core.domain.RcsRegistrationState
import dev.bipinnatus.messaging.core.domain.RcsSendFailure
import dev.bipinnatus.messaging.core.rcs.ProviderRegistry
import dev.bipinnatus.messaging.core.rcs.ProviderTransport
import dev.bipinnatus.messaging.core.rcs.RcsAvailabilityStore
import dev.bipinnatus.messaging.core.rcs.RcsCallbackRouter
import dev.bipinnatus.messaging.core.rcs.RcsClientImpl
import dev.bipinnatus.messaging.core.rcs.contract.RcsCallerCheck
import dev.bipinnatus.messaging.core.rcs.contract.RcsCallerVerdict
import dev.bipinnatus.messaging.core.rcs.contract.RcsContract
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Ticket 06's full provisioning chain through the real seam: Provider service + FakeRcsEngine
 * on one side, app-side client on the other. OTP: unconfigured → required → wrong (retryable)
 * → correct → configured → registered. ToS: declined stays unprovisioned, accepted registers.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RcsProvisioningE2ETest {

    @Test
    fun otpChain_unconfiguredToRegistered_withRetryOnWrongCode() = runTest {
        val engine = FakeRcsEngine(requireOtp = true, expectedOtp = "123456")
        val fixture = Fixture(engine, backgroundScope)
        val events = mutableListOf<RcsEvent>()
        backgroundScope.launch { fixture.client.events.collect { events += it } }
        runCurrent()

        assertTrue(fixture.client.connectFirstAvailable())
        assertEquals(
            RcsControlResult.Success,
            fixture.client.control(RcsControl.StartSubscription(0)),
        )
        runCurrent()

        assertTrue(
            "OTP requirement must reach the app",
            events.any { it is RcsEvent.OtpRequired && it.subId == 0 },
        )
        assertEquals(
            RcsProvisioningState.WAITING_FOR_OTP,
            fixture.client.observeState(0).first().provisioning,
        )

        assertEquals(
            RcsControlResult.Rejected(RcsSendFailure.INVALID_OTP, "invalid code"),
            fixture.client.control(RcsControl.SubmitOtp(0, "000000")),
        )

        assertEquals(
            RcsControlResult.Success,
            fixture.client.control(RcsControl.SubmitOtp(0, "123456")),
        )
        runCurrent()

        val state = fixture.client.observeState(0).first()
        assertEquals(RcsProvisioningState.CONFIGURED, state.provisioning)
        assertEquals(RcsRegistrationState.REGISTERED, state.registration)
        assertEquals(listOf("000000", "123456"), engine.submittedOtps)
    }

    @Test
    fun tosChain_declineStaysUnprovisioned_acceptRegisters() = runTest {
        val engine = FakeRcsEngine(requireTos = true)
        val fixture = Fixture(engine, backgroundScope)
        val events = mutableListOf<RcsEvent>()
        backgroundScope.launch { fixture.client.events.collect { events += it } }
        runCurrent()

        assertTrue(fixture.client.connectFirstAvailable())
        fixture.client.control(RcsControl.StartSubscription(0))
        runCurrent()

        assertTrue(
            events.any { it is RcsEvent.TosRequired && it.tosId == "tos-v1" },
        )

        fixture.client.control(RcsControl.SubmitTosConsent(0, "tos-v1", accepted = false))
        runCurrent()
        assertEquals(
            RcsProvisioningState.NOT_PROVISIONED,
            fixture.client.observeState(0).first().provisioning,
        )
        assertEquals("tos-v1" to false, engine.lastTosConsent)

        fixture.client.control(RcsControl.SubmitTosConsent(0, "tos-v1", accepted = true))
        runCurrent()
        val state = fixture.client.observeState(0).first()
        assertEquals(RcsProvisioningState.CONFIGURED, state.provisioning)
        assertEquals(RcsRegistrationState.REGISTERED, state.registration)
        assertEquals("tos-v1" to true, engine.lastTosConsent)
    }

    private class Fixture(engine: FakeRcsEngine, scope: kotlinx.coroutines.CoroutineScope) {
        val client: RcsClientImpl

        init {
            val application = RuntimeEnvironment.getApplication()
            val packageManager = application.packageManager
            val shadowPackages = shadowOf(packageManager)
            val shadowApplication = shadowOf(application)

            val controller = Robolectric.buildService(RcsProviderService::class.java)
            val service = controller.get()
            service.engineFactory = { engine }
            service.callerCheckFactory = {
                RcsCallerCheck { RcsCallerVerdict.Allowed(RcsContract.MAIN_APP_PACKAGE) }
            }
            controller.create()
            val binder = service.onBind(Intent(RcsContract.ACTION_BIND_RCS_PROVIDER))

            val component = ComponentName(
                application.packageName,
                RcsProviderService::class.java.name,
            )
            shadowApplication.setBindServiceCallsOnServiceConnectedDirectly(true)
            shadowApplication.setComponentNameAndServiceForBindService(component, binder)
            shadowPackages.addServiceIfNotPresent(component)
            shadowPackages.addResolveInfoForIntent(
                Intent(RcsContract.ACTION_BIND_RCS_PROVIDER),
                ResolveInfo().apply {
                    serviceInfo = ServiceInfo().apply {
                        packageName = application.packageName
                        name = component.className
                    }
                },
            )

            val availability = RcsAvailabilityStore()
            val router = RcsCallbackRouter(scope)
            val transport = ProviderTransport(
                context = application,
                registry = ProviderRegistry(packageManager),
                availability = availability,
                callbackRouter = router,
            )
            client = RcsClientImpl(transport, availability, router, scope, autoConnect = false)
        }
    }
}
