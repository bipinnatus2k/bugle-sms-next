package dev.bipinnatus.messaging.feature.conversation.port.data.blockedparticipants.model

import dev.bipinnatus.messaging.feature.conversation.port.data.conversation.model.ConversationId
import dev.bipinnatus.messaging.feature.conversation.port.datamodel.data.ParticipantData

internal data class BlockedDirectChat(
    val participant: ParticipantData,
    val conversationId: ConversationId,
)
