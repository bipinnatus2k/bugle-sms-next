package dev.bipinnatus.messaging.feature.conversation.port.ui.subscription.model

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import dev.bipinnatus.messaging.feature.conversation.port.data.conversation.model.ParticipantId

@Immutable
internal data class SimOptionUiModel(
    val id: ParticipantId,
    val label: String,
    val destination: String?,
    val slotLabel: String,
    val accentColor: Color?,
)
