package dev.bipinnatus.messaging.feature.conversation.port.ui.conversation.messages.model.attachment

import androidx.compose.runtime.Immutable
import dev.bipinnatus.messaging.feature.conversation.port.data.conversation.model.attachment.ConversationVCardAttachmentType
import dev.bipinnatus.messaging.feature.conversation.port.data.vcard.model.VCardAvatarPhoto

@Immutable
internal sealed interface ConversationInlineAttachment {
    val key: String
    val openAction: ConversationAttachmentOpenAction?

    @Immutable
    data class Audio(
        override val key: String,
        val contentUri: String,
        override val openAction: ConversationAttachmentOpenAction?,
        val titleText: String?,
        val titleTextResId: Int?,
        val durationMillis: Long = 0L,
    ) : ConversationInlineAttachment

    @Immutable
    data class File(
        override val key: String,
        override val openAction: ConversationAttachmentOpenAction?,
        val subtitleTextResId: Int?,
        val titleText: String?,
        val titleTextResId: Int?,
    ) : ConversationInlineAttachment

    @Immutable
    data class VCard(
        override val key: String,
        val contentUri: String,
        override val openAction: ConversationAttachmentOpenAction?,
        val type: ConversationVCardAttachmentType,
        val avatarPhoto: VCardAvatarPhoto?,
        val normalizedDestination: String?,
        val titleText: String?,
        val titleTextResId: Int?,
        val subtitleText: String?,
        val subtitleTextResId: Int?,
    ) : ConversationInlineAttachment
}
