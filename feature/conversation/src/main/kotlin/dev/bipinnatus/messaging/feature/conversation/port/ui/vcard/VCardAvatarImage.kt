package dev.bipinnatus.messaging.feature.conversation.port.ui.vcard

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import dev.bipinnatus.messaging.feature.conversation.port.data.vcard.model.VCardAvatarPhoto
import dev.bipinnatus.messaging.feature.conversation.port.ui.common.components.participant.ParticipantAvatarImage

@Composable
internal fun rememberVCardAvatarImage(
    avatarPhoto: VCardAvatarPhoto?,
): ParticipantAvatarImage? {
    return remember(avatarPhoto) {
        avatarPhoto
            ?.asReadOnlyByteBuffer()
            ?.let(ParticipantAvatarImage::Bytes)
    }
}
