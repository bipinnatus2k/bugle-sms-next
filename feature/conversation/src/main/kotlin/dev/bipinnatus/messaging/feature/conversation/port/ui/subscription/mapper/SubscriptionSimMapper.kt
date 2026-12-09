package dev.bipinnatus.messaging.feature.conversation.port.ui.subscription.mapper

import android.content.res.Resources
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalResources
import dev.bipinnatus.messaging.feature.conversation.R
import dev.bipinnatus.messaging.feature.conversation.port.data.conversation.model.ParticipantId
import dev.bipinnatus.messaging.feature.conversation.port.data.conversation.model.metadata.ConversationSubscriptionLabel
import dev.bipinnatus.messaging.feature.conversation.port.data.subscription.model.Subscription
import dev.bipinnatus.messaging.feature.conversation.port.ui.subscription.model.SimOptionUiModel
import dev.bipinnatus.messaging.feature.conversation.port.ui.subscription.model.SimSelectorUiState
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.toImmutableList

@Composable
internal fun ConversationSubscriptionLabel.resolveDisplayName(): String {
    return resolveDisplayName(resources = LocalResources.current)
}

internal fun ConversationSubscriptionLabel.resolveDisplayName(
    resources: Resources,
): String {
    return when (this) {
        is ConversationSubscriptionLabel.Named -> name

        is ConversationSubscriptionLabel.Slot -> {
            resources.getString(R.string.port_sim_slot_identifier, slotId.toString())
        }

        is ConversationSubscriptionLabel.DebugFake -> {
            resources.getString(R.string.port_debug_emulated_sim_display_name, slotId.toString())
        }
    }
}

@Composable
internal fun rememberSimSelectorUiState(
    subscriptions: ImmutableList<Subscription>,
    selectedSelfParticipantId: ParticipantId?,
): SimSelectorUiState {
    val resources = LocalResources.current

    return remember(subscriptions, selectedSelfParticipantId, resources) {
        SimSelectorUiState(
            options = subscriptions
                .map { subscription -> subscription.toSimOptionUiModel(resources = resources) }
                .toImmutableList(),
            selectedId = selectedSelfParticipantId,
        )
    }
}

internal fun Subscription.toSimOptionUiModel(resources: Resources): SimOptionUiModel {
    return SimOptionUiModel(
        id = selfParticipantId,
        label = label.resolveDisplayName(resources = resources),
        destination = displayDestination,
        slotLabel = displaySlotId.toString(),
        accentColor = toSimAccentColor(),
    )
}

internal fun Subscription.toSimAccentColor(): Color? {
    return when (color) {
        0 -> null
        else -> Color(color = color)
    }
}
