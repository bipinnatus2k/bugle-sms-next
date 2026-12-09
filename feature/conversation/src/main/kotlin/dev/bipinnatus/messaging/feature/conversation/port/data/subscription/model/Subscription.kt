package dev.bipinnatus.messaging.feature.conversation.port.data.subscription.model

import androidx.compose.runtime.Immutable
import dev.bipinnatus.messaging.feature.conversation.port.data.conversation.model.ParticipantId
import dev.bipinnatus.messaging.feature.conversation.port.data.conversation.model.metadata.ConversationSubscriptionLabel

@Immutable
internal data class Subscription(
    val selfParticipantId: ParticipantId,
    val subId: SubId,
    val label: ConversationSubscriptionLabel,
    val displayDestination: String?,
    val displaySlotId: Int,
    val color: Int,
)
