package dev.bipinnatus.messaging.feature.conversation.port.data.blockedparticipants.repository

import android.content.ContentResolver
import android.database.ContentObserver
import android.net.Uri
import dev.bipinnatus.messaging.feature.conversation.port.data.blockedparticipants.model.BlockedDirectChat
import dev.bipinnatus.messaging.feature.conversation.port.data.conversation.model.ConversationId
import dev.bipinnatus.messaging.feature.conversation.port.datamodel.BugleDatabaseOperations
import dev.bipinnatus.messaging.feature.conversation.port.datamodel.DataModel
import dev.bipinnatus.messaging.feature.conversation.port.datamodel.DatabaseHelper
import dev.bipinnatus.messaging.feature.conversation.port.datamodel.DatabaseHelper.ConversationColumns
import dev.bipinnatus.messaging.feature.conversation.port.datamodel.DatabaseHelper.ParticipantColumns
import dev.bipinnatus.messaging.feature.conversation.port.datamodel.MessagingContentProvider
import dev.bipinnatus.messaging.feature.conversation.port.datamodel.action.UpdateDestinationBlockedAction.UpdateDestinationBlockedActionListener
import dev.bipinnatus.messaging.feature.conversation.port.datamodel.action.UpdateDestinationBlockedAction.updateDestinationBlocked
import dev.bipinnatus.messaging.feature.conversation.port.datamodel.data.ParticipantData
import dev.bipinnatus.messaging.feature.conversation.port.di.core.MainDispatcher
import dev.bipinnatus.messaging.feature.conversation.port.di.core.MessagingDbDispatcher
import javax.inject.Inject
import kotlin.coroutines.resume
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext

internal interface BlockedParticipantsRepository {
    fun observeBlockedParticipants(): Flow<ImmutableList<BlockedDirectChat>>

    suspend fun setDestinationBlocked(
        destination: String,
        conversationId: ConversationId?,
        isBlocked: Boolean,
    ): Boolean
}

