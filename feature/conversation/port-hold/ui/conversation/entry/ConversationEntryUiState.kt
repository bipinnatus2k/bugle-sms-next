package dev.bipinnatus.messaging.feature.conversation.port.ui.conversation.entry.model

import androidx.compose.runtime.Immutable
import dev.bipinnatus.messaging.feature.conversation.port.data.conversation.model.ConversationId
import dev.bipinnatus.messaging.feature.conversation.port.data.conversation.model.MessageId
import dev.bipinnatus.messaging.feature.conversation.port.data.conversation.model.ParticipantId
import dev.bipinnatus.messaging.feature.conversation.port.data.conversation.model.draft.ConversationDraft

@Immutable
internal data class ConversationEntryUiState(
    val conversationId: ConversationId? = null,
    val pendingDraft: ConversationDraft? = null,
    val pendingScrollMessageId: MessageId? = null,
    val pendingSelfParticipantId: ParticipantId? = null,
    val pendingStartupAttachment: ConversationEntryStartupAttachment? = null,
)

@Immutable
internal data class ConversationEntryStartupAttachment(
    val contentType: String,
    val contentUri: String,
)
