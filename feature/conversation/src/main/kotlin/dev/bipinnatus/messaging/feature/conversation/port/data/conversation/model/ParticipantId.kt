package dev.bipinnatus.messaging.feature.conversation.port.data.conversation.model

@JvmInline
internal value class ParticipantId(
    val value: String,
) {
    companion object {
        fun fromOrNull(value: String?): ParticipantId? {
            return value?.takeIf { it.isNotBlank() }?.let(::ParticipantId)
        }
    }
}
