package dev.bipinnatus.messaging.core.rcs

import android.content.ComponentName
import dev.bipinnatus.messaging.core.domain.RcsUnavailableReason
import dev.bipinnatus.messaging.core.rcs.contract.RcsContract
import dev.bipinnatus.messaging.core.rcs.contract.RcsContractLayout
import dev.bipinnatus.messaging.core.rcs.contract.RcsProviderCaps
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ProviderTransportTest {

    private val env = TestProviderEnvironment()

    private fun transport(
        availability: RcsAvailabilityStore,
        router: RcsCallbackRouter,
    ) = ProviderTransport(
        context = env.application,
        registry = ProviderRegistry(env.packageManager),
        availability = availability,
        callbackRouter = router,
    )

    @Test
    fun connect_withoutProvider_reportsNotInstalled() = runTest {
        val availability = RcsAvailabilityStore()
        val result = transport(availability, RcsCallbackRouter(backgroundScope)).connect()

        assertEquals(
            ProviderTransport.ConnectResult.Unavailable(RcsUnavailableReason.NOT_INSTALLED),
            result,
        )
        assertEquals(RcsUnavailableReason.NOT_INSTALLED, availability.state.value.reason)
    }

    @Test
    fun connect_attachesAndMarksAvailable() = runTest {
        val provider = FakeRcsProvider()
        env.install(provider)
        val availability = RcsAvailabilityStore()
        val router = RcsCallbackRouter(backgroundScope)
        val transport = transport(availability, router)

        val result = transport.connect()

        val connected = result as ProviderTransport.ConnectResult.Connected
        assertEquals("token-1", connected.token)
        assertEquals("Fake Provider", availability.state.value.providerLabel)
        assertEquals(RcsContract.VERSION, availability.state.value.contractVersion)
        assertTrue(provider.calls.contains("attach:${RcsContract.VERSION}"))
        assertTrue(transport.isAttached())

        transport.disconnect()
        assertEquals("detach:token-1", provider.calls.last())
    }

    @Test
    fun connect_whenAttachReturnsNull_reportsProviderRejected() = runTest {
        env.install(FakeRcsProvider(attachToken = null))
        val availability = RcsAvailabilityStore()

        val result = transport(availability, RcsCallbackRouter(backgroundScope)).connect()

        assertEquals(
            ProviderTransport.ConnectResult.Unavailable(
                RcsUnavailableReason.PROVIDER_REJECTED,
                "attach refused by ${TestProviderEnvironment.PROVIDER_PACKAGE}",
            ),
            result,
        )
        assertEquals(RcsUnavailableReason.PROVIDER_REJECTED, availability.state.value.reason)
    }

    @Test
    fun connect_withInsertedContractMethod_reportsIncompatible() = runTest {
        val incompatible = RcsContractLayout.encode(
            RcsContractLayout.Layout(
                providerMethods = listOf("getContractVersion", "injected") +
                    RcsContractLayout.PROVIDER_LAYOUT.drop(1),
                callbackMethods = RcsContractLayout.CALLBACK_LAYOUT,
            ),
        )
        env.install(FakeRcsProvider(contractLayoutValue = incompatible))
        val availability = RcsAvailabilityStore()

        val result = transport(availability, RcsCallbackRouter(backgroundScope)).connect()

        assertTrue(result is ProviderTransport.ConnectResult.Unavailable)
        assertEquals(
            RcsUnavailableReason.CONTRACT_INCOMPATIBLE,
            (result as ProviderTransport.ConnectResult.Unavailable).reason,
        )
    }

    @Test
    fun connect_withOlderProviderContract_reportsDegraded() = runTest {
        env.install(
            FakeRcsProvider(
                capsValue = RcsProviderCaps("Old Provider", 0, 0, 0),
                contractVersionValue = 0,
            ),
        )
        val availability = RcsAvailabilityStore()

        transport(availability, RcsCallbackRouter(backgroundScope)).connect()

        assertEquals(
            dev.bipinnatus.messaging.core.domain.RcsAvailability.DEGRADED,
            availability.state.value.availability,
        )
        assertEquals(0, availability.state.value.contractVersion)
    }

    @Test
    fun connect_withAppendedProviderContract_negotiatesIntersection() = runTest {
        val appended = RcsContractLayout.encode(
            RcsContractLayout.Layout(
                providerMethods = RcsContractLayout.PROVIDER_LAYOUT + "futureMethod",
                callbackMethods = RcsContractLayout.CALLBACK_LAYOUT + "futureCallback",
            ),
        )
        env.install(
            FakeRcsProvider(
                contractLayoutValue = appended,
                contractVersionValue = RcsContract.VERSION + 1,
            ),
        )
        val availability = RcsAvailabilityStore()

        val result = transport(availability, RcsCallbackRouter(backgroundScope)).connect()

        val negotiation = (result as ProviderTransport.ConnectResult.Connected).negotiation
        assertEquals(RcsContractLayout.PROVIDER_LAYOUT, negotiation.providerMethods)
        assertEquals(false, negotiation.supportsProviderMethod("futureMethod"))
        // Negotiated version is min(v3, v2) = v2, so the connection is not degraded.
        assertEquals(
            dev.bipinnatus.messaging.core.domain.RcsAvailability.AVAILABLE,
            availability.state.value.availability,
        )
    }

    @Test
    fun call_afterDeadObject_reportsDeadObjectAndDropsConnection() = runTest {
        val provider = FakeRcsProvider()
        env.install(provider)
        val availability = RcsAvailabilityStore()
        val transport = transport(availability, RcsCallbackRouter(backgroundScope))
        transport.connect()

        val result = transport.call { _, _ -> throw android.os.DeadObjectException("dead") }

        assertTrue(result.isFailure)
        assertEquals(
            dev.bipinnatus.messaging.core.domain.RcsAvailability.UNAVAILABLE,
            availability.state.value.availability,
        )
        assertEquals(RcsUnavailableReason.DEAD_OBJECT, availability.state.value.reason)
    }

    @Test
    fun connect_withOnlyForeignSignedProvider_reportsSignatureMismatch() = runTest {
        val provider = FakeRcsProvider()
        env.shadowPackages.getInternalMutablePackageInfo(env.application.packageName)
            ?.signatures = arrayOf(android.content.pm.Signature("own-cert".toByteArray()))
        env.installWithForeignSignature(provider, "foreign-cert".toByteArray())
        val availability = RcsAvailabilityStore()
        val transport = ProviderTransport(
            context = env.application,
            registry = ProviderRegistry(env.packageManager, env.application.packageName),
            availability = availability,
            callbackRouter = RcsCallbackRouter(backgroundScope),
        )

        val result = transport.connect()

        assertEquals(
            ProviderTransport.ConnectResult.Unavailable(
                RcsUnavailableReason.SIGNATURE_MISMATCH,
            ),
            result,
        )
        assertEquals(RcsUnavailableReason.SIGNATURE_MISMATCH, availability.state.value.reason)
    }

    @Test
    fun connect_prefersHigherPriorityProvider() = runTest {
        val low = FakeRcsProvider(capsValue = RcsProviderCaps("Low", RcsContract.VERSION, 1, 1))
        val high = FakeRcsProvider(capsValue = RcsProviderCaps("High", RcsContract.VERSION, 1, 10))
        val lowComponent = ComponentName("com.example.low", "com.example.low.Service")
        val highComponent = ComponentName("com.example.high", "com.example.high.Service")
        env.installProviderAt(low, lowComponent, priority = 1)
        env.installProviderAt(high, highComponent, priority = 10)
        val availability = RcsAvailabilityStore()

        transport(availability, RcsCallbackRouter(backgroundScope)).connect()

        assertEquals("High", availability.state.value.providerLabel)
    }
}
