package dev.bipinnatus.messaging.feature.conversation.port.ui.subscription.component

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import dev.bipinnatus.messaging.feature.conversation.port.data.subscription.model.Subscription
import dev.bipinnatus.messaging.feature.conversation.port.ui.subscription.mapper.toSimAccentColor

@Composable
internal fun SubscriptionSimAvatar(
    subscription: Subscription,
    modifier: Modifier = Modifier,
    size: Dp = SimAvatarDefaultSize,
) {
    SimAvatar(
        slotLabel = subscription.displaySlotId.toString(),
        accentColor = subscription.toSimAccentColor(),
        modifier = modifier,
        size = size,
    )
}
