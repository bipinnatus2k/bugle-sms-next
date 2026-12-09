package dev.bipinnatus.messaging.feature.conversation.port.ui.conversation.messages.model.message

import androidx.compose.runtime.Immutable
import dev.bipinnatus.messaging.feature.conversation.port.ui.conversation.messages.model.attachment.ConversationAttachmentSections
import dev.bipinnatus.messaging.feature.conversation.port.ui.conversation.messages.model.attachment.ConversationMessageAttachment
import kotlinx.collections.immutable.ImmutableList

@Immutable
internal data class ConversationMessageContent(
    val subjectText: String?,
    val bodyText: String?,
    val attachments: ImmutableList<ConversationMessageAttachment>,
    val attachmentSections: ConversationAttachmentSections,
    val isAttachmentOnly: Boolean,
)
