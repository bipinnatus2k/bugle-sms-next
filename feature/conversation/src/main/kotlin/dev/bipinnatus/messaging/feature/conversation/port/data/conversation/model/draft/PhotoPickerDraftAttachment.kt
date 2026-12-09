package dev.bipinnatus.messaging.feature.conversation.port.data.conversation.model.draft

internal data class PhotoPickerDraftAttachment(
    val sourceContentUri: String,
    val draftAttachment: ConversationDraftAttachment,
)
