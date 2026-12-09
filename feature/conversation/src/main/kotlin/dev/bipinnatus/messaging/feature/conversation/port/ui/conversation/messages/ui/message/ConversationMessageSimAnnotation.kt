package dev.bipinnatus.messaging.feature.conversation.port.ui.conversation.messages.ui.message

import dev.bipinnatus.messaging.feature.conversation.port.data.conversation.model.ParticipantId
import dev.bipinnatus.messaging.feature.conversation.port.ui.conversation.messages.model.message.ConversationMessageUiModel

internal fun resolveConversationMessageSimDisplayName(
    message: ConversationMessageUiModel,
    messageBelow: ConversationMessageUiModel?,
    simDisplayNameByParticipantId: Map<ParticipantId, String>,
): String? {
    val selfParticipantId = message.selfParticipantId
    val displayName = selfParticipantId?.let(simDisplayNameByParticipantId::get)

    val isLastInSimRun = messageBelow == null ||
        messageBelow.isIncoming != message.isIncoming ||
        messageBelow.selfParticipantId != selfParticipantId

    return when {
        simDisplayNameByParticipantId.size <= 1 -> null
        message.mmsDownload != null -> displayName
        !isLastInSimRun -> null
        else -> displayName
    }
}
