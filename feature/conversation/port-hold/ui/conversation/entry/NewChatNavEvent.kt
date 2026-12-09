package dev.bipinnatus.messaging.feature.conversation.port.ui.conversation.entry.model

import dev.bipinnatus.messaging.feature.conversation.port.data.conversation.model.ConversationId
import dev.bipinnatus.messaging.feature.conversation.port.data.conversation.model.ParticipantId

internal sealed interface NewChatNavEvent {

    data object Close : NewChatNavEvent

    data class OpenConversation(
        val conversationId: ConversationId,
        val selfParticipantId: ParticipantId?,
    ) : NewChatNavEvent
}
