package dev.bipinnatus.messaging.feature.conversation.port.data.conversation.repository

import dev.bipinnatus.messaging.feature.conversation.port.data.conversation.model.ConversationId
import dev.bipinnatus.messaging.feature.conversation.port.data.conversation.model.MessageId
import dev.bipinnatus.messaging.feature.conversation.port.data.conversation.model.ParticipantId
import dev.bipinnatus.messaging.feature.conversation.port.data.conversation.model.message.ConversationMessageDetailsResult
import dev.bipinnatus.messaging.feature.conversation.port.data.conversation.model.message.ConversationMessagePosition
import dev.bipinnatus.messaging.feature.conversation.port.data.conversation.model.message.ConversationMessagesWindow
import dev.bipinnatus.messaging.feature.conversation.port.data.conversation.model.message.ConversationMessagesWindowRequest
import dev.bipinnatus.messaging.feature.conversation.port.data.conversation.model.metadata.ConversationMetadata
import dev.bipinnatus.messaging.feature.conversation.port.data.conversation.model.send.ConversationSendData
import dev.bipinnatus.messaging.feature.conversation.port.datamodel.data.ConversationMessageData
import kotlinx.coroutines.flow.Flow

/**
 * 上游 `ConversationsRepository` 的接口面(移植层活版本)。
 *
 * 与 `port-hold/` 里的原文件相比只保留**接口**(实现类依赖 legacy ContentProvider/
 * DatabaseHelper/MmsUtils,由本仓 `ConversationsRepositoryAdapter` 以 `:core:domain`
 * 重写)。
 */
internal interface ConversationsRepository {
    fun getConversationMetadata(conversationId: ConversationId): Flow<ConversationMetadata?>

    suspend fun getConversationMetadataSnapshot(
        conversationId: ConversationId,
    ): ConversationMetadata?

    /**
     * Window over the messages of a conversation, emitted oldest-first; re-queried whenever the
     * conversation changes or [windows] asks for another window, which stops loading the one before.
     */
    fun getConversationMessages(
        conversationId: ConversationId,
        windows: Flow<ConversationMessagesWindowRequest>,
    ): Flow<ConversationMessagesWindow>

    suspend fun getConversationSendData(
        conversationId: ConversationId,
        requestedSelfParticipantId: ParticipantId?,
    ): ConversationSendData?

    suspend fun getConversationMessage(
        conversationId: ConversationId,
        messageId: MessageId,
    ): ConversationMessageData?

    /**
     * Where [messageId] sorts in the conversation, for a window around it; null when the message
     * no longer exists there.
     */
    suspend fun getMessagePosition(
        conversationId: ConversationId,
        messageId: MessageId,
    ): ConversationMessagePosition?

    fun deleteMessages(messageIds: Collection<MessageId>)

    fun downloadMessage(messageId: MessageId)

    suspend fun getMessageDetails(
        conversationId: ConversationId,
        messageId: MessageId,
    ): ConversationMessageDetailsResult?

    fun resendMessage(messageId: MessageId)

    suspend fun archiveConversation(conversationId: ConversationId)

    suspend fun unarchiveConversation(conversationId: ConversationId)

    suspend fun isConversationPinned(conversationId: ConversationId): Boolean

    suspend fun pinConversation(conversationId: ConversationId)

    suspend fun unpinConversation(conversationId: ConversationId)

    suspend fun markConversationRead(conversationId: ConversationId)

    suspend fun markConversationUnread(conversationId: ConversationId)

    fun deleteConversation(conversationId: ConversationId, cutoffTimestamp: Long)

    fun deleteConversations(cutoffTimestampsByConversationId: Map<ConversationId, Long>)

    suspend fun setConversationSelfId(conversationId: ConversationId, selfId: ParticipantId)
}
