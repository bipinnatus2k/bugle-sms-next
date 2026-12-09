package dev.bipinnatus.messaging.feature.conversation.port.data.conversation.repository

import android.content.ContentResolver
import android.database.ContentObserver
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.core.net.toUri
import dev.bipinnatus.messaging.feature.conversation.port.data.conversation.mapper.ConversationDraftMessageDataMapper
import dev.bipinnatus.messaging.feature.conversation.port.data.conversation.mapper.ConversationMessageDataDraftMapper
import dev.bipinnatus.messaging.feature.conversation.port.data.conversation.model.ConversationId
import dev.bipinnatus.messaging.feature.conversation.port.data.conversation.model.ParticipantId
import dev.bipinnatus.messaging.feature.conversation.port.data.conversation.model.draft.ConversationDraft
import dev.bipinnatus.messaging.feature.conversation.port.data.conversation.model.draft.ConversationDraftAttachment
import dev.bipinnatus.messaging.feature.conversation.port.data.conversation.store.ConversationDraftStore
import dev.bipinnatus.messaging.feature.conversation.port.data.extension.runInTransaction
import dev.bipinnatus.messaging.feature.conversation.port.datamodel.MessagingContentProvider
import dev.bipinnatus.messaging.feature.conversation.port.datamodel.data.MessageData
import dev.bipinnatus.messaging.feature.conversation.port.di.core.DefaultDispatcher
import dev.bipinnatus.messaging.feature.conversation.port.di.core.IoDispatcher
import dev.bipinnatus.messaging.feature.conversation.port.di.core.MessagingDbDispatcher
import dev.bipinnatus.messaging.feature.conversation.port.util.ContentType
import dev.bipinnatus.messaging.feature.conversation.port.util.LogUtil
import dev.bipinnatus.messaging.feature.conversation.port.util.MediaMetadataRetrieverWrapper
import javax.inject.Inject
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

internal interface ConversationDraftsRepository {
    fun observeConversationDraft(conversationId: ConversationId): Flow<ConversationDraft>

    suspend fun saveDraft(
        conversationId: ConversationId,
        draft: ConversationDraft,
    )

    suspend fun moveDraft(
        fromConversationId: ConversationId,
        toConversationId: ConversationId,
    )
}

