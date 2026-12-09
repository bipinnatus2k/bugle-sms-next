package dev.bipinnatus.messaging.feature.conversation.port.ui.conversation.screen.model

import dev.bipinnatus.messaging.feature.conversation.port.data.conversation.model.MessageId

internal sealed interface ConversationScreenNavEvent {

    data object CloseConversation : ConversationScreenNavEvent

    data object CloseAfterArchive : ConversationScreenNavEvent

    data object CloseAfterUnarchive : ConversationScreenNavEvent

    data class NavigateToMessageDetails(
        val messageId: MessageId,
    ) : ConversationScreenNavEvent

    data class ForwardMessage(
        val messageId: MessageId,
    ) : ConversationScreenNavEvent
}
