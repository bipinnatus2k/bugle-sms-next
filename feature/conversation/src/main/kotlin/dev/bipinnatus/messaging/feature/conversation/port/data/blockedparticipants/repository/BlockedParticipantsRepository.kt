package dev.bipinnatus.messaging.feature.conversation.port.data.blockedparticipants.repository

import dev.bipinnatus.messaging.feature.conversation.port.data.blockedparticipants.model.BlockedDirectChat
import dev.bipinnatus.messaging.feature.conversation.port.data.conversation.model.ConversationId
import kotlinx.collections.immutable.ImmutableList
import kotlinx.coroutines.flow.Flow

/**
 * 上游 `BlockedParticipantsRepository` 的活版本接口(会话页消费面)。
 */
internal interface BlockedParticipantsRepository {
    fun observeBlockedParticipants(): Flow<ImmutableList<BlockedDirectChat>>

    suspend fun setDestinationBlocked(
        destination: String,
        conversationId: ConversationId?,
        isBlocked: Boolean,
    ): Boolean
}
