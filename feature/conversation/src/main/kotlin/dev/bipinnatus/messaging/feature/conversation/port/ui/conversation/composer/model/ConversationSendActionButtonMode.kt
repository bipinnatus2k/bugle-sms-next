package dev.bipinnatus.messaging.feature.conversation.port.ui.conversation.composer.model

import androidx.compose.runtime.Immutable

@Immutable
internal enum class ConversationSendActionButtonMode {
    Send,
    Record,
    Stop,
}
