package dev.bipinnatus.messaging.feature.conversation.port.ui.conversation.entry.model

import androidx.compose.runtime.Immutable
import dev.bipinnatus.messaging.feature.conversation.port.data.conversation.model.ConversationId
import dev.bipinnatus.messaging.feature.conversation.port.data.conversation.model.MessageId
import dev.bipinnatus.messaging.feature.conversation.port.datamodel.data.MessageData

@Immutable
internal data class ConversationEntryLaunchRequest(
    val conversationId: ConversationId?,
    val draftData: MessageData? = null,
    val startupAttachmentUri: String? = null,
    val startupAttachmentType: String? = null,
    val messageId: MessageId? = null,
)
