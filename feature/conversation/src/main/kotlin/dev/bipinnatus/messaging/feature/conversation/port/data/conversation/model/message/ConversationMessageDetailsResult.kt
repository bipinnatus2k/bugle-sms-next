package dev.bipinnatus.messaging.feature.conversation.port.data.conversation.model.message

import dev.bipinnatus.messaging.feature.conversation.port.datamodel.data.ConversationMessageData

internal data class ConversationMessageDetailsResult(
    val message: ConversationMessageData,
    val details: ConversationMessageDetails,
)
