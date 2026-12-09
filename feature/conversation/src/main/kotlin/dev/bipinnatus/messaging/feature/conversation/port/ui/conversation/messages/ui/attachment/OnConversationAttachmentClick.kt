package dev.bipinnatus.messaging.feature.conversation.port.ui.conversation.messages.ui.attachment

internal typealias OnConversationAttachmentClick = (
    contentType: String,
    contentUri: String,
    partId: String,
) -> Unit
