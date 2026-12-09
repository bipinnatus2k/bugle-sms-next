package dev.bipinnatus.messaging.feature.conversation.port.domain.conversation.usecase.action

import dev.bipinnatus.messaging.feature.conversation.port.data.conversation.event.ConversationArchiveEvents
import dev.bipinnatus.messaging.feature.conversation.port.data.conversation.model.ConversationId
import dev.bipinnatus.messaging.feature.conversation.port.data.conversation.repository.ConversationsRepository
import javax.inject.Inject

internal fun interface UnarchiveConversation {
    suspend operator fun invoke(conversationId: ConversationId)
}

internal class UnarchiveConversationImpl @Inject constructor(
    private val conversationsRepository: ConversationsRepository,
    private val conversationArchiveEvents: ConversationArchiveEvents,
) : UnarchiveConversation {

    override suspend fun invoke(conversationId: ConversationId) {
        conversationArchiveEvents.notifyUnarchived(conversationId = conversationId)
        conversationsRepository.unarchiveConversation(conversationId = conversationId)
    }
}
