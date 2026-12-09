package dev.bipinnatus.messaging.feature.conversation.port.ui.conversation.entry.model

internal sealed interface NewChatEffect {

    data class ShowMessage(
        val messageResId: Int,
    ) : NewChatEffect
}
