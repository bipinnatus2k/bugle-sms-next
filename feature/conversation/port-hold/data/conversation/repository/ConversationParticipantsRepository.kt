package dev.bipinnatus.messaging.feature.conversation.port.data.conversation.repository

import android.content.ContentResolver
import android.database.ContentObserver
import android.net.Uri
import dev.bipinnatus.messaging.feature.conversation.port.data.conversation.model.ConversationId
import dev.bipinnatus.messaging.feature.conversation.port.data.conversation.model.ParticipantId
import dev.bipinnatus.messaging.feature.conversation.port.data.conversation.model.recipient.ConversationRecipient
import dev.bipinnatus.messaging.feature.conversation.port.datamodel.MessagingContentProvider
import dev.bipinnatus.messaging.feature.conversation.port.datamodel.data.ParticipantData
import dev.bipinnatus.messaging.feature.conversation.port.di.core.DefaultDispatcher
import dev.bipinnatus.messaging.feature.conversation.port.di.core.MessagingDbDispatcher
import javax.inject.Inject
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map

internal interface ConversationParticipantsRepository {
    fun getParticipants(
        conversationId: ConversationId,
    ): Flow<ImmutableList<ConversationRecipient>>
}

