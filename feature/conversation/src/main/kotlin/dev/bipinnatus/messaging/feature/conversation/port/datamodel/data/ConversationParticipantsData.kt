package dev.bipinnatus.messaging.feature.conversation.port.datamodel.data

/**
 * 移植兼容 DTO:上游 `ConversationParticipantsData` 的最小等价物。
 */
internal data class ConversationParticipantsData(
    val participants: List<ParticipantData> = emptyList(),
) {
    val size: Int get() = participants.size

    fun getFirstParticipant(): ParticipantData? = participants.firstOrNull()
}
