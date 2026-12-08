package dev.bipinnatus.messaging.core.rcs

import dev.bipinnatus.messaging.core.domain.RcsAvailability
import dev.bipinnatus.messaging.core.domain.RcsUnavailableReason
import dev.bipinnatus.messaging.core.rcs.contract.RcsContract
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RcsProviderLifecycleTest {

    private val env = TestProviderEnvironment()

    @Test
    fun packageEvents_driveRemoveAndRehandshake() = runTest {
        env.install(FakeRcsProvider())
        val availability = RcsAvailabilityStore()
        val router = RcsCallbackRouter(backgroundScope)
        val transport = ProviderTransport(
            context = env.application,
            registry = ProviderRegistry(env.packageManager),
            availability = availability,
            callbackRouter = router,
        )
        val lifecycle = RcsProviderLifecycle(transport, availability, backgroundScope)

        lifecycle.onPackageInstalledOrReplaced()
        runCurrent()
        assertEquals(RcsAvailability.AVAILABLE, availability.state.value.availability)
        assertTrue(transport.isAttached())

        // Uninstall: immediate UNAVAILABLE + NOT_INSTALLED + detached.
        lifecycle.onPackageRemoved()
        assertEquals(RcsAvailability.UNAVAILABLE, availability.state.value.availability)
        assertEquals(RcsUnavailableReason.NOT_INSTALLED, availability.state.value.reason)
        assertFalse(transport.isAttached())

        // Reinstall / upgrade: a fresh handshake brings it back.
        env.install(FakeRcsProvider(capsValue = capsWithVersion(RcsContract.VERSION)))
        lifecycle.onPackageInstalledOrReplaced()
        runCurrent()
        assertEquals(RcsAvailability.AVAILABLE, availability.state.value.availability)
        assertTrue(transport.isAttached())
    }

    private fun capsWithVersion(version: Int) =
        dev.bipinnatus.messaging.core.rcs.contract.RcsProviderCaps(
            providerLabel = "Fake Provider",
            contractVersion = version,
            featureFlags = dev.bipinnatus.messaging.core.rcs.contract.RcsContract.FEATURE_TEXT,
            priority = 0,
        )
}
