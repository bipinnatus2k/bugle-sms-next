package dev.bipinnatus.messaging.feature.conversation.port.ui.conversation.screen.model

import androidx.compose.runtime.Immutable
import dev.bipinnatus.messaging.feature.conversation.port.data.conversation.model.MessageId
import dev.bipinnatus.messaging.feature.conversation.port.data.conversation.model.ParticipantId
import dev.bipinnatus.messaging.feature.conversation.port.data.conversation.model.draft.ConversationDraft
import dev.bipinnatus.messaging.feature.conversation.port.ui.conversation.entry.model.ConversationEntryStartupAttachment

@Immutable
internal data class ConversationPendingLaunchPayload(
    val draft: ConversationDraft? = null,
    val scrollMessageId: MessageId? = null,
    val selfParticipantId: ParticipantId? = null,
    val startupAttachment: ConversationEntryStartupAttachment? = null,
)
