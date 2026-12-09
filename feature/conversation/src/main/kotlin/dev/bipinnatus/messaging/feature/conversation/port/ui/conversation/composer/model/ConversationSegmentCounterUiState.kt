package dev.bipinnatus.messaging.feature.conversation.port.ui.conversation.composer.model

import androidx.compose.runtime.Immutable

@Immutable
internal data class ConversationSegmentCounterUiState(
    val codePointsRemainingInCurrentMessage: Int,
    val messageCount: Int,
)
