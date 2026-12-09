package dev.bipinnatus.messaging.feature.conversation.port.data.media.model

import dev.bipinnatus.messaging.feature.conversation.port.data.conversation.model.draft.PhotoPickerDraftAttachment

internal sealed interface PhotoPickerDraftAttachmentResult {
    data class Resolved(
        val photoPickerDraftAttachment: PhotoPickerDraftAttachment,
    ) : PhotoPickerDraftAttachmentResult

    data class Failed(
        val sourceContentUri: String,
    ) : PhotoPickerDraftAttachmentResult
}
