package dev.bipinnatus.messaging.feature.conversation.port.ui.conversation.messages.model.attachment

import androidx.compose.runtime.Immutable

@Immutable
internal sealed interface ConversationAttachmentOpenAction {

    @Immutable
    data class OpenContent(
        val contentType: String,
        val contentUri: String,
        val partId: String = "",
    ) : ConversationAttachmentOpenAction

    @Immutable
    data class OpenExternal(
        val uri: String,
    ) : ConversationAttachmentOpenAction
}
