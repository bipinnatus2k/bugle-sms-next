package dev.bipinnatus.messaging.feature.settings

import dev.bipinnatus.messaging.core.domain.RcsAvailability
import dev.bipinnatus.messaging.core.domain.RcsCapability
import dev.bipinnatus.messaging.core.domain.RcsClient
import dev.bipinnatus.messaging.core.domain.RcsControl
import dev.bipinnatus.messaging.core.domain.RcsEvent
import dev.bipinnatus.messaging.core.domain.RcsGroupOperation
import dev.bipinnatus.messaging.core.domain.RcsGroupOutcome
import dev.bipinnatus.messaging.core.domain.RcsSendFailure
import dev.bipinnatus.messaging.core.domain.RcsSendOutcome
import dev.bipinnatus.messaging.core.domain.RcsSendRequest
import dev.bipinnatus.messaging.core.domain.RcsState
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow

/** Test double for the settings screens: one mutable state, no transport. */
class FakeRcsClient(
    initialState: RcsState = RcsState(RcsAvailability.UNAVAILABLE),
) : RcsClient {

    val state = MutableStateFlow(initialState)

    override val events: Flow<RcsEvent> = emptyFlow()

    override fun observeState(subId: Int): Flow<RcsState> = state

    override suspend fun send(request: RcsSendRequest): RcsSendOutcome =
        RcsSendOutcome.Rejected(RcsSendFailure.PROVIDER_UNAVAILABLE)

    override suspend fun queryCapability(destination: String): RcsCapability = RcsCapability()

    override suspend fun manageGroup(operation: RcsGroupOperation): RcsGroupOutcome =
        RcsGroupOutcome.Unsupported

    override suspend fun control(command: RcsControl) = Unit

    override suspend fun ackInbound(messageIds: List<String>) = Unit
}
