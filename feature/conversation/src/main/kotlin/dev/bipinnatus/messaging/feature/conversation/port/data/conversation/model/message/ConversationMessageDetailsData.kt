package dev.bipinnatus.messaging.feature.conversation.port.data.conversation.model.message

import dev.bipinnatus.messaging.feature.conversation.port.datamodel.data.ConversationMessageData
import dev.bipinnatus.messaging.feature.conversation.port.datamodel.data.ConversationParticipantsData
import dev.bipinnatus.messaging.feature.conversation.port.datamodel.data.ParticipantData

internal data class ConversationMessageDetailsData(
    val message: ConversationMessageData,
    val participants: ConversationParticipantsData,
    val selfParticipant: ParticipantData?,
)
