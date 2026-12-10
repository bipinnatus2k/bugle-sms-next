package dev.bipinnatus.messaging.feature.conversation.port.domain.conversation.usecase.action

import dev.bipinnatus.messaging.feature.conversation.port.data.conversation.event.ConversationArchiveEvents
import dev.bipinnatus.messaging.feature.conversation.port.data.conversation.model.ArchivedConversation
import dev.bipinnatus.messaging.feature.conversation.port.data.conversation.model.ConversationId
import dev.bipinnatus.messaging.feature.conversation.port.data.conversation.repository.ConversationsRepository
import javax.inject.Inject

internal fun interface ArchiveConversation {
    suspend operator fun invoke(conversationId: ConversationId)
}

internal class ArchiveConversationImpl @Inject constructor(
    private val conversationsRepository: ConversationsRepository,
    private val conversationArchiveEvents: ConversationArchiveEvents,
) : ArchiveConversation {

    override suspend fun invoke(conversationId: ConversationId) {
        conversationArchiveEvents.notifyArchived(
            archivedConversation = ArchivedConversation(
                conversationId = conversationId,
                wasPinned = conversationsRepository.isConversationPinned(
                    conversationId = conversationId,
                ),
            ),
        )
        conversationsRepository.archiveConversation(conversationId = conversationId)
    }
}
