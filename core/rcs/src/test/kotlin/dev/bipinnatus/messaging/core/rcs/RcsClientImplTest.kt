package dev.bipinnatus.messaging.core.rcs

import dev.bipinnatus.messaging.core.domain.RcsControl
import dev.bipinnatus.messaging.core.domain.RcsControlResult
import dev.bipinnatus.messaging.core.domain.RcsGroupOutcome
import dev.bipinnatus.messaging.core.domain.RcsRegistrationState
import dev.bipinnatus.messaging.core.domain.RcsSendFailure
import dev.bipinnatus.messaging.core.domain.RcsSendOutcome
import dev.bipinnatus.messaging.core.domain.RcsSendRequest
import dev.bipinnatus.messaging.core.rcs.contract.RcsContract
import dev.bipinnatus.messaging.core.rcs.contract.RcsContractLayout
import dev.bipinnatus.messaging.core.rcs.contract.RcsSendResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.advanceTimeBy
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
class RcsClientImplTest {

    private val env = TestProviderEnvironment()

    private fun build(
        provider: FakeRcsProvider,
        scope: CoroutineScope,
        cache: RcsCapabilityCache = RcsCapabilityCache(),
    ): Triple<RcsClientImpl, FakeRcsProvider, RcsAvailabilityStore> {
        env.install(provider)
        val availability = RcsAvailabilityStore()
        val router = RcsCallbackRouter(scope)
        val transport = ProviderTransport(
            context = env.application,
            registry = ProviderRegistry(env.packageManager),
            availability = availability,
            callbackRouter = router,
        )
        val client = RcsClientImpl(
            transport,
            availability,
            router,
            scope,
            cache,
            autoConnect = false,
        )
        return Triple(client, provider, availability)
    }

    @Test
    fun send_whenAccepted_returnsAccepted() = runTest {
        val (client, provider, _) = build(FakeRcsProvider(), backgroundScope)
        client.connectFirstAvailable()

        val outcome = client.send(request())

        assertEquals(RcsSendOutcome.Accepted, outcome)
        assertEquals("send:token-1:msg-1", provider.calls.last())
    }

    @Test
    fun send_whenRejected_mapsReasonCode() = runTest {
        val provider = FakeRcsProvider(
            sendResult = RcsSendResult(false, RcsContract.REASON_NOT_REGISTERED, "no reg"),
        )
        val (client, _, _) = build(provider, backgroundScope)
        client.connectFirstAvailable()

        val outcome = client.send(request())

        assertEquals(
            RcsSendOutcome.Rejected(RcsSendFailure.NOT_REGISTERED, "no reg"),
            outcome,
        )
    }

    @Test
    fun send_withoutAttach_reportsNotAttached() = runTest {
        val (client, _, _) = build(FakeRcsProvider(), backgroundScope)

        assertEquals(
            RcsSendOutcome.Rejected(RcsSendFailure.NOT_ATTACHED),
            client.send(request()),
        )
    }

    @Test
    fun control_startSubscription_carriesTokenAndSubId() = runTest {
        val (client, provider, _) = build(FakeRcsProvider(), backgroundScope)
        client.connectFirstAvailable()

        client.control(RcsControl.StartSubscription(subId = 3, msisdn = "+10086"))

        assertTrue(provider.calls.contains("start:token-1:3"))
    }

    @Test
    fun registrationCallback_updatesObservedState() = runTest {
        val (client, provider, _) = build(FakeRcsProvider(), backgroundScope)
        client.connectFirstAvailable()

        provider.attachedCallback?.onRegistrationStateChanged(
            0,
            RcsContract.REG_REGISTERED,
            null,
        )
        runCurrent()

        assertEquals(
            RcsRegistrationState.REGISTERED,
            client.observeState(0).first().registration,
        )
    }

    @Test
    fun queryCapability_isTextOnlyWhileAttached() = runTest {
        val (client, _, _) = build(FakeRcsProvider(), backgroundScope)

        assertFalse(client.queryCapability("+10086").text)

        client.connectFirstAvailable()

        assertTrue(client.queryCapability("+10086").text)
    }

    @Test
    fun send_unsupportedRejection_teachesCapabilityCache() = runTest {
        val provider = FakeRcsProvider(
            sendResult = RcsSendResult(false, RcsContract.REASON_UNSUPPORTED, "unsupported"),
        )
        val (client, _, _) = build(provider, backgroundScope)
        client.connectFirstAvailable()

        client.send(request())

        assertFalse(
            "a destination-level rejection must be remembered",
            client.queryCapability("+10086").text,
        )
    }

    @Test
    fun send_notRegisteredRejection_doesNotTeachCapabilityCache() = runTest {
        val provider = FakeRcsProvider(
            sendResult = RcsSendResult(false, RcsContract.REASON_NOT_REGISTERED, "no reg"),
        )
        val (client, _, _) = build(provider, backgroundScope)
        client.connectFirstAvailable()

        client.send(request())

        assertTrue(
            "a subscription fact is not a destination fact",
            client.queryCapability("+10086").text,
        )
    }

    @Test
    fun send_accepted_clearsLearnedFailure() = runTest {
        val cache = RcsCapabilityCache()
        cache.markUnsupported("+10086")
        val (client, _, _) = build(FakeRcsProvider(), backgroundScope, cache)
        client.connectFirstAvailable()

        assertEquals(RcsSendOutcome.Accepted, client.send(request()))

        assertTrue(client.queryCapability("+10086").text)
    }

    @Test
    fun manageGroup_isUnsupportedUntilTicket13() = runTest {
        val (client, _, _) = build(FakeRcsProvider(), backgroundScope)
        client.connectFirstAvailable()

        assertEquals(
            RcsGroupOutcome.Unsupported,
            client.manageGroup(
                dev.bipinnatus.messaging.core.domain.RcsGroupOperation(
                    conversationId = "c1",
                    action = dev.bipinnatus.messaging.core.domain.RcsGroupAction.CREATE,
                ),
            ),
        )
    }

    @Test
    fun deadObject_schedulesBackoffReconnectAndRecovers() = runTest {
        val provider = FakeRcsProvider()
        env.install(provider)
        val availability = RcsAvailabilityStore()
        val router = RcsCallbackRouter(backgroundScope)
        val transport = ProviderTransport(
            context = env.application,
            registry = ProviderRegistry(env.packageManager),
            availability = availability,
            callbackRouter = router,
        )
        val client = RcsClientImpl(
            transport,
            availability,
            router,
            backgroundScope,
            RcsCapabilityCache(),
            RcsReconnectPolicy(listOf(100L, 200L)),
            autoConnect = false,
        )
        client.connectFirstAvailable()
        assertTrue(transport.isAttached())

        transport.call { _, _ -> throw android.os.DeadObjectException("dead") }
        runCurrent()
        assertEquals(
            dev.bipinnatus.messaging.core.domain.RcsAvailability.UNAVAILABLE,
            availability.state.value.availability,
        )

        advanceTimeBy(100)
        runCurrent()

        assertEquals(
            "backoff reconnect must restore availability",
            dev.bipinnatus.messaging.core.domain.RcsAvailability.AVAILABLE,
            availability.state.value.availability,
        )
    }

    @Test
    fun control_provisioningCommands_whenProviderIsV1_areUnsupported() = runTest {
        val v1Layout = RcsContractLayout.encode(
            RcsContractLayout.Layout(
                providerMethods = RcsContractLayout.PROVIDER_LAYOUT.take(V1_PROVIDER_METHODS),
                callbackMethods = RcsContractLayout.CALLBACK_LAYOUT.take(V1_CALLBACK_METHODS),
            ),
        )
        val provider = FakeRcsProvider(
            contractLayoutValue = v1Layout,
            contractVersionValue = 1,
        )
        val (client, _, availability) = build(provider, backgroundScope)
        client.connectFirstAvailable()

        assertEquals(
            RcsControlResult.Unsupported,
            client.control(RcsControl.SubmitOtp(subId = 0, otp = "123456")),
        )
        assertEquals(
            RcsControlResult.Unsupported,
            client.control(RcsControl.SubmitTosConsent(0, "tos-v1", accepted = true)),
        )
        assertEquals(
            "old Provider degrades the capability, never the bind",
            false,
            availability.state.value.provisioningSupported,
        )
    }

    @Test
    fun connect_startsOnlyEnabledActiveSubscriptions() = runTest {
        val provider = FakeRcsProvider()
        env.install(provider)
        val availability = RcsAvailabilityStore()
        val router = RcsCallbackRouter(backgroundScope)
        val transport = ProviderTransport(
            context = env.application,
            registry = ProviderRegistry(env.packageManager),
            availability = availability,
            callbackRouter = router,
        )
        val client = RcsClientImpl(
            transport = transport,
            availability = availability,
            router = router,
            scope = backgroundScope,
            activeSubscriptions = RcsActiveSubscriptions { setOf(3, 4) },
            switchStore = RecordingSwitchStore(enabled = setOf(3)),
            autoConnect = false,
        )

        client.connectFirstAvailable()

        assertTrue(
            "enabled subscription starts after the handshake",
            provider.calls.contains("start:token-1:3"),
        )
        assertFalse(
            "switched-off subscription must not start",
            provider.calls.contains("start:token-1:4"),
        )
    }

    private fun request() = RcsSendRequest(
        messageId = "msg-1",
        subId = 0,
        to = "+10086",
        body = "hello",
    )

    private class RecordingSwitchStore(private val enabled: Set<Int>) :
        dev.bipinnatus.messaging.core.domain.RcsSubscriptionSwitchStore {
        override fun observeEnabled(
            subId: Int,
        ): kotlinx.coroutines.flow.Flow<Boolean> = kotlinx.coroutines.flow.flowOf(subId in enabled)

        override suspend fun isEnabled(subId: Int): Boolean = subId in enabled

        override suspend fun setEnabled(subId: Int, enabled: Boolean) = Unit
    }

    private companion object {
        /** v1 ended at `ackInboundMessages` (10 methods) / `onOtpRequired` (5 callbacks). */
        const val V1_PROVIDER_METHODS = 10
        const val V1_CALLBACK_METHODS = 5
    }
}
