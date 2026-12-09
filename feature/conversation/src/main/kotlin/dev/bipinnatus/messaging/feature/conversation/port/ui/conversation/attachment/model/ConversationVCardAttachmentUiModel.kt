package dev.bipinnatus.messaging.feature.conversation.port.ui.conversation.attachment.model

import androidx.compose.runtime.Immutable
import dev.bipinnatus.messaging.feature.conversation.port.data.conversation.model.attachment.ConversationVCardAttachmentType
import dev.bipinnatus.messaging.feature.conversation.port.data.vcard.model.VCardAvatarPhoto

@Immutable
internal data class ConversationVCardAttachmentUiModel(
    val type: ConversationVCardAttachmentType,
    val avatarPhoto: VCardAvatarPhoto? = null,
    val normalizedDestination: String? = null,
    val titleText: String? = null,
    val titleTextResId: Int? = null,
    val subtitleText: String? = null,
    val subtitleTextResId: Int? = null,
)
