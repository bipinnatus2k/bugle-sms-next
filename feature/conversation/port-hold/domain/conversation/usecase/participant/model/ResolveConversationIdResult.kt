package dev.bipinnatus.messaging.feature.conversation.port.domain.conversation.usecase.participant.model

import dev.bipinnatus.messaging.feature.conversation.port.data.conversation.model.ConversationId

internal sealed interface ResolveConversationIdResult {
    data object EmptyDestinations : ResolveConversationIdResult

    data object NotResolved : ResolveConversationIdResult

    data class Resolved(
        val conversationId: ConversationId,
    ) : ResolveConversationIdResult
}
