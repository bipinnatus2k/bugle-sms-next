package dev.bipinnatus.messaging.feature.conversation.port.data.subscription.repository

import dev.bipinnatus.messaging.feature.conversation.port.data.conversation.model.ConversationId
import dev.bipinnatus.messaging.feature.conversation.port.data.conversation.model.ParticipantId
import dev.bipinnatus.messaging.feature.conversation.port.util.BuglePrefs
import javax.inject.Inject
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart

internal interface ConversationSimSelectionRepository {
    fun observe(conversationId: ConversationId): Flow<ParticipantId?>
    fun getSelectedSelfId(conversationId: ConversationId): ParticipantId?
    fun setSelectedSelfId(conversationId: ConversationId, selfId: ParticipantId)
}

