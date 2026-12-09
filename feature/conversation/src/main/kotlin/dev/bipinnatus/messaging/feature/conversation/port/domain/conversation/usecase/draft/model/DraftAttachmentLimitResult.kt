package dev.bipinnatus.messaging.feature.conversation.port.domain.conversation.usecase.draft.model

import dev.bipinnatus.messaging.feature.conversation.port.data.conversation.model.draft.ConversationDraftAttachment

internal data class DraftAttachmentLimitResult(
    val attachmentsToAdd: List<ConversationDraftAttachment>,
    val didDropAttachments: Boolean,
)
