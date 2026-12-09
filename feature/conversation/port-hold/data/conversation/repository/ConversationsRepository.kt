package dev.bipinnatus.messaging.feature.conversation.port.data.conversation.repository

import android.content.ContentResolver
import android.database.ContentObserver
import android.net.Uri
import dev.bipinnatus.messaging.feature.conversation.port.data.conversation.mapper.ConversationMessageDetailsMapper
import dev.bipinnatus.messaging.feature.conversation.port.data.conversation.model.ConversationId
import dev.bipinnatus.messaging.feature.conversation.port.data.conversation.model.MessageId
import dev.bipinnatus.messaging.feature.conversation.port.data.conversation.model.ParticipantId
import dev.bipinnatus.messaging.feature.conversation.port.data.conversation.model.message.ConversationMessageDetailsData
import dev.bipinnatus.messaging.feature.conversation.port.data.conversation.model.message.ConversationMessageDetailsResult
import dev.bipinnatus.messaging.feature.conversation.port.data.conversation.model.message.ConversationMessagePosition
import dev.bipinnatus.messaging.feature.conversation.port.data.conversation.model.message.ConversationMessagesWindow
import dev.bipinnatus.messaging.feature.conversation.port.data.conversation.model.message.ConversationMessagesWindowRequest
import dev.bipinnatus.messaging.feature.conversation.port.data.conversation.model.metadata.ConversationComposerAvailability
import dev.bipinnatus.messaging.feature.conversation.port.data.conversation.model.metadata.ConversationComposerDisabledReason
import dev.bipinnatus.messaging.feature.conversation.port.data.conversation.model.metadata.ConversationMetadata
import dev.bipinnatus.messaging.feature.conversation.port.data.conversation.model.send.ConversationSendData
import dev.bipinnatus.messaging.feature.conversation.port.data.conversation.platform.MessageDetailsPlatformSource
import dev.bipinnatus.messaging.feature.conversation.port.data.conversation.store.ConversationArchiveStore
import dev.bipinnatus.messaging.feature.conversation.port.data.conversation.store.ConversationPinStore
import dev.bipinnatus.messaging.feature.conversation.port.data.conversation.store.ConversationReadStore
import dev.bipinnatus.messaging.feature.conversation.port.data.conversation.store.ConversationSelfIdStore
import dev.bipinnatus.messaging.feature.conversation.port.data.conversationsettings.repository.ConversationNotificationRepository
import dev.bipinnatus.messaging.feature.conversation.port.data.sms.MmsConfigLoadSource
import dev.bipinnatus.messaging.feature.conversation.port.datamodel.DatabaseHelper.ConversationColumns
import dev.bipinnatus.messaging.feature.conversation.port.datamodel.DatabaseHelper.ParticipantColumns
import dev.bipinnatus.messaging.feature.conversation.port.datamodel.MessagingContentProvider
import dev.bipinnatus.messaging.feature.conversation.port.datamodel.action.DeleteConversationAction
import dev.bipinnatus.messaging.feature.conversation.port.datamodel.action.DeleteMessageAction
import dev.bipinnatus.messaging.feature.conversation.port.datamodel.action.RedownloadMmsAction
import dev.bipinnatus.messaging.feature.conversation.port.datamodel.action.ResendMessageAction
import dev.bipinnatus.messaging.feature.conversation.port.datamodel.data.ConversationListItemData
import dev.bipinnatus.messaging.feature.conversation.port.datamodel.data.ConversationMessageData
import dev.bipinnatus.messaging.feature.conversation.port.datamodel.data.ConversationParticipantsData
import dev.bipinnatus.messaging.feature.conversation.port.datamodel.data.ParticipantData
import dev.bipinnatus.messaging.feature.conversation.port.di.core.DefaultDispatcher
import dev.bipinnatus.messaging.feature.conversation.port.di.core.MessagingDbDispatcher
import dev.bipinnatus.messaging.feature.conversation.port.sms.canReplyToDestinationFromAnySubscription
import dev.bipinnatus.messaging.feature.conversation.port.util.db.ReversedCursor
import dev.bipinnatus.messaging.feature.conversation.port.util.db.ext.getInt
import dev.bipinnatus.messaging.feature.conversation.port.util.db.ext.getLong
import dev.bipinnatus.messaging.feature.conversation.port.util.db.ext.getStringOrEmpty
import javax.inject.Inject
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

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

