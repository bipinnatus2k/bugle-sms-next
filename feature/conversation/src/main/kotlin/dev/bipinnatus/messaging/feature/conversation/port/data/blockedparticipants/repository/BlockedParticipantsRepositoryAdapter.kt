package dev.bipinnatus.messaging.feature.conversation.port.data.blockedparticipants.repository

import dev.bipinnatus.messaging.core.domain.ConversationRepository
import dev.bipinnatus.messaging.feature.conversation.port.data.blockedparticipants.model.BlockedDirectChat
import dev.bipinnatus.messaging.feature.conversation.port.data.conversation.model.ConversationId
import javax.inject.Inject
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf

/**
 * `BlockedParticipantsRepository` 的移植适配实现。
 *
 * 写面 `setDestinationBlocked` 直传本仓 `ConversationRepository`。
 *
 * 读面 `observeBlockedParticipants` 暂发空列表:本仓域 blocked 参与者
 * (`ConversationRepository.observeBlockedParticipants`)不带会话 id,而
 * `BlockedDirectChat` 需要 `conversationId` 才能跳转;阻塞列表屏在排除面,
 * 会话页本身只消费写面。后续接阻塞列表时补"参与者→会话"查询再接回。
 */
internal class BlockedParticipantsRepositoryAdapter @Inject constructor(
    private val conversations: ConversationRepository,
) : BlockedParticipantsRepository {

    override fun observeBlockedParticipants(): Flow<ImmutableList<BlockedDirectChat>> =
        flowOf(persistentListOf())

    override suspend fun setDestinationBlocked(
        destination: String,
        conversationId: ConversationId?,
        isBlocked: Boolean,
    ): Boolean {
        conversations.setDestinationBlocked(
            destination = destination,
            blocked = isBlocked,
            conversationId = conversationId?.value,
        )
        return true
    }
}
