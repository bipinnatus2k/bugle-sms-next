package dev.bipinnatus.messaging.core.rcs

import android.os.DeadObjectException
import dev.bipinnatus.messaging.core.domain.RcsAvailability
import dev.bipinnatus.messaging.core.domain.RcsCapability
import dev.bipinnatus.messaging.core.domain.RcsClient
import dev.bipinnatus.messaging.core.domain.RcsControl
import dev.bipinnatus.messaging.core.domain.RcsControlResult
import dev.bipinnatus.messaging.core.domain.RcsEvent
import dev.bipinnatus.messaging.core.domain.RcsGroupOperation
import dev.bipinnatus.messaging.core.domain.RcsGroupOutcome
import dev.bipinnatus.messaging.core.domain.RcsSendFailure
import dev.bipinnatus.messaging.core.domain.RcsSendOutcome
import dev.bipinnatus.messaging.core.domain.RcsSendRequest
import dev.bipinnatus.messaging.core.domain.RcsState
import dev.bipinnatus.messaging.core.domain.RcsSubscriptionSwitchStore
import dev.bipinnatus.messaging.core.domain.RcsUnavailableReason
import dev.bipinnatus.messaging.core.rcs.contract.RcsOutgoingMessage
import dev.bipinnatus.messaging.core.rcs.contract.RcsSendResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch

/**
 * `RcsClient` over [ProviderTransport]. The client owns the event fan-in (registration
 * and provisioning feed back into the availability store) and the initial discovery:
 * construction launches one connection attempt when [autoConnect] is true, which is what
 * makes the settings hub reflect "connected" without lifecycle plumbing.
 */
class RcsClientImpl(
    private val transport: ProviderTransport,
    private val availability: RcsAvailabilityStore,
    router: RcsCallbackRouter,
    private val scope: CoroutineScope,
    private val capabilityCache: RcsCapabilityCache = RcsCapabilityCache(),
    private val reconnectPolicy: RcsReconnectPolicy = RcsReconnectPolicy(),
    private val activeSubscriptions: RcsActiveSubscriptions = RcsActiveSubscriptions { emptySet() },
    private val switchStore: RcsSubscriptionSwitchStore? = null,
    autoConnect: Boolean = true,
) : RcsClient {

    override val events: Flow<RcsEvent> = router.events

    private val reconnectLoop = RcsReconnectLoop(
        scope = scope,
        policy = reconnectPolicy,
        connect = { connectFirstAvailable() },
        shouldStop = {
            availability.state.value.reason == RcsUnavailableReason.NOT_INSTALLED
        },
    )

    init {
        scope.launch {
            router.events.collect(::applyEvent)
        }
        // u12/05: a dead Provider starts the backoff loop; a voluntary disconnect does not
        // touch availability, so only real deaths reach here.
        scope.launch {
            availability.state.collect { state ->
                if (state.availability == RcsAvailability.UNAVAILABLE &&
                    state.reason == RcsUnavailableReason.DEAD_OBJECT
                ) {
                    reconnectLoop.start()
                }
            }
        }
        if (autoConnect) {
            scope.launch { connectFirstAvailable() }
        }
    }

    override fun observeState(subId: Int): Flow<RcsState> = availability.observeState(subId)

    override suspend fun send(request: RcsSendRequest): RcsSendOutcome {
        if (!transport.isAttached()) {
            return RcsSendOutcome.Rejected(RcsSendFailure.NOT_ATTACHED)
        }
        val outcome = completeSend(
            transport.call { provider, token ->
                provider.sendText(token, request.toContract())
            },
        )
        // Learned capability: a destination-level rejection (explicit UNSUPPORTED or a
        // provider INTERNAL failure for this message) teaches the cache; transport and
        // subscription facts (not attached / not registered / provider down) do not.
        val failureReason = (outcome as? RcsSendOutcome.Rejected)?.reason
        val destinationRejected = failureReason == RcsSendFailure.UNSUPPORTED ||
            failureReason == RcsSendFailure.INTERNAL
        if (outcome is RcsSendOutcome.Accepted) {
            capabilityCache.markSupported(request.to)
        } else if (destinationRejected) {
            capabilityCache.markUnsupported(request.to)
        }
        return outcome
    }

    private fun completeSend(result: Result<RcsSendResult>): RcsSendOutcome {
        val wire = result.getOrNull()
        return if (wire == null) {
            RcsSendOutcome.Rejected(
                reason = if (result.exceptionOrNull() is DeadObjectException) {
                    RcsSendFailure.PROVIDER_UNAVAILABLE
                } else {
                    RcsSendFailure.INTERNAL
                },
                detail = result.exceptionOrNull()?.message,
            )
        } else {
            val failure = RcsContractMapper.sendFailure(wire.accepted, wire.reasonCode)
            if (failure == null) {
                RcsSendOutcome.Accepted
            } else {
                RcsSendOutcome.Rejected(failure, wire.reason)
            }
        }
    }

    override suspend fun queryCapability(destination: String): RcsCapability =
        // Local policy + learned cache (ticket 04): the FFI has no capability query, so an
        // attached Provider is assumed to carry text unless this destination was rejected
        // as UNSUPPORTED recently.
        RcsCapability(text = transport.isAttached() && !capabilityCache.isUnsupported(destination))

    override suspend fun manageGroup(operation: RcsGroupOperation): RcsGroupOutcome =
        RcsGroupOutcome.Unsupported

    private val controlDispatcher = RcsControlDispatcher(transport)

    override suspend fun control(command: RcsControl): RcsControlResult =
        controlDispatcher.execute(command)

    override suspend fun ackInbound(messageIds: List<String>) {
        if (messageIds.isEmpty() || !transport.isAttached()) return
        transport.call { provider, token ->
            provider.ackInboundMessages(token, messageIds.toTypedArray())
        }.getOrNull()
    }

    /**
     * Discovers and connects once; repeated calls are cheap (transport is idempotent).
     * Every successful handshake also starts the enabled subscriptions, so registration
     * resumes after a reconnect without user action.
     */
    suspend fun connectFirstAvailable(): Boolean {
        val connected = transport.connect() is ProviderTransport.ConnectResult.Connected
        if (connected) startEnabledSubscriptions()
        return connected
    }

    private suspend fun startEnabledSubscriptions() {
        for (subId in activeSubscriptions.subIds()) {
            if (switchStore?.isEnabled(subId) != false) {
                control(RcsControl.StartSubscription(subId))
            }
        }
    }

    private fun applyEvent(event: RcsEvent) {
        when (event) {
            is RcsEvent.Registration -> availability.registrationChanged(event.subId, event.state)

            is RcsEvent.Provisioning ->
                availability.provisioningChanged(event.subId, event.state)

            is RcsEvent.Incoming,
            is RcsEvent.Status,
            is RcsEvent.OtpRequired,
            is RcsEvent.TosRequired,
            -> Unit
        }
    }

    private fun RcsSendRequest.toContract() = RcsOutgoingMessage(
        messageId = messageId,
        subId = subId,
        toUri = to,
        contentType = contentType,
        body = body,
        groupId = groupId,
    )
}
