package dev.bipinnatus.messaging.feature.conversation.port.ui.conversation.composer.model

import dev.bipinnatus.messaging.feature.conversation.port.data.conversation.model.draft.ConversationDraft
import dev.bipinnatus.messaging.feature.conversation.port.data.conversation.model.draft.ConversationDraftPendingAttachment
import dev.bipinnatus.messaging.feature.conversation.port.domain.conversation.usecase.draft.model.ConversationDraftSendProtocol

internal data class ConversationDraftState(
    val draft: ConversationDraft = ConversationDraft(),
    val pendingAttachments: List<ConversationDraftPendingAttachment> = emptyList(),
    val sendProtocol: ConversationDraftSendProtocol = ConversationDraftSendProtocol.SMS,
    val messageTextRevision: Int = 0,
)
