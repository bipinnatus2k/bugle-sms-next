package dev.bipinnatus.messaging.rcs.provider

import android.content.ComponentName
import android.content.Intent
import android.content.pm.ResolveInfo
import android.content.pm.ServiceInfo
import dev.bipinnatus.messaging.core.domain.RcsAvailability
import dev.bipinnatus.messaging.core.domain.RcsControl
import dev.bipinnatus.messaging.core.domain.RcsRegistrationState
import dev.bipinnatus.messaging.core.domain.RcsUnavailableReason
import dev.bipinnatus.messaging.core.rcs.ProviderRegistry
import dev.bipinnatus.messaging.core.rcs.ProviderTransport
import dev.bipinnatus.messaging.core.rcs.RcsAvailabilityStore
import dev.bipinnatus.messaging.core.rcs.RcsCallbackRouter
import dev.bipinnatus.messaging.core.rcs.RcsClientImpl
import dev.bipinnatus.messaging.core.rcs.contract.RcsCallerCheck
import dev.bipinnatus.messaging.core.rcs.contract.RcsCallerVerdict
import dev.bipinnatus.messaging.core.rcs.contract.RcsContract
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Ticket 02's end-to-end demo, in one JVM: both sides of the seam are real (the Provider
 * service binder and the app-side registry/transport/client); only the process boundary is
 * Robolectric. Install → AVAILABLE with the Provider label; "uninstall" → UNAVAILABLE with
 * no crash on the app side.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RcsProviderE2ETest {

    @Test
    fun installConnectStartSubscription_thenUninstallDegrades() = runTest {
        val application = RuntimeEnvironment.getApplication()
        val packageManager = application.packageManager
        val shadowPackages = shadowOf(packageManager)
        val shadowApplication = shadowOf(application)
        val engine = FakeRcsEngine()

        val controller = Robolectric.buildService(RcsProviderService::class.java)
        val service = controller.get()
        service.engineFactory = { engine }
        service.callerCheckFactory = {
            RcsCallerCheck { RcsCallerVerdict.Allowed(RcsContract.MAIN_APP_PACKAGE) }
        }
        controller.create()
        val binder = service.onBind(Intent(RcsContract.ACTION_BIND_RCS_PROVIDER))

        val component = ComponentName(application.packageName, RcsProviderService::class.java.name)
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
        val router = RcsCallbackRouter(backgroundScope)
        val transport = ProviderTransport(
            context = application,
            registry = ProviderRegistry(packageManager),
            availability = availability,
            callbackRouter = router,
        )
        val client = RcsClientImpl(transport, availability, router, backgroundScope, autoConnect = false)

        // --- Provider installed: connect + label ---
        assertTrue(client.connectFirstAvailable())
        assertEquals(RcsAvailability.AVAILABLE, availability.state.value.availability)
        assertEquals("RCS Provider", availability.state.value.providerLabel)

        // --- Per-sub start reaches the engine and registers ---
        client.control(RcsControl.StartSubscription(subId = 0))
        runCurrent()
        assertEquals(
            RcsRegistrationState.REGISTERED,
            client.observeState(0).first().registration,
        )

        // --- "adb uninstall": discovery goes empty, app-side state degrades, no crash ---
        transport.disconnect()
        // The manifest itself carries the DEFAULT-categorised filter, so drop the service
        // (not just the injected ResolveInfo) to simulate the package being gone.
        shadowPackages.removeResolveInfosForIntent(
            Intent(RcsContract.ACTION_BIND_RCS_PROVIDER),
            application.packageName,
        )
        shadowPackages.removeService(component)

        assertFalse(client.connectFirstAvailable())
        assertEquals(RcsAvailability.UNAVAILABLE, availability.state.value.availability)
        assertEquals(RcsUnavailableReason.NOT_INSTALLED, availability.state.value.reason)
    }
}
