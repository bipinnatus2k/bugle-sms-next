package dev.bipinnatus.messaging.feature.conversation.port.ui.conversation.composer.model

import dev.bipinnatus.messaging.feature.conversation.port.data.satellite.model.SatelliteConnection
import dev.bipinnatus.messaging.feature.conversation.port.data.subscription.model.SubId
import dev.bipinnatus.messaging.feature.conversation.port.data.subscription.model.Subscription
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.ImmutableMap
import kotlinx.collections.immutable.persistentMapOf

internal data class ConversationSubscriptionSelectionState(
    val subscriptions: ImmutableList<Subscription>,
    val areSubscriptionsLoaded: Boolean,
    val defaultSmsSubscriptionId: SubId,
    val satelliteConnections: ImmutableMap<SubId, SatelliteConnection> = persistentMapOf(),
)
