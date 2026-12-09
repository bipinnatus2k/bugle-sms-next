package dev.bipinnatus.messaging.feature.conversation.port.data.conversation.model.metadata

internal sealed interface ConversationComposerAvailability {
    data object Editable : ConversationComposerAvailability

    data class Unavailable(
        val reason: ConversationComposerDisabledReason,
    ) : ConversationComposerAvailability
}
