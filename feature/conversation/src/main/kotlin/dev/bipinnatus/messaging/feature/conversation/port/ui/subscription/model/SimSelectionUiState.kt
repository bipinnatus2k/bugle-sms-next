package dev.bipinnatus.messaging.feature.conversation.port.ui.subscription.model

import androidx.compose.runtime.Immutable
import dev.bipinnatus.messaging.feature.conversation.port.data.conversation.model.ParticipantId
import dev.bipinnatus.messaging.feature.conversation.port.data.subscription.model.Subscription
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf

@Immutable
internal data class SimSelectionUiState(
    val subscriptions: ImmutableList<Subscription> = persistentListOf(),
    val selectedSelfParticipantId: ParticipantId? = null,
)
