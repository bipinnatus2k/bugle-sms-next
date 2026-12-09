package dev.bipinnatus.messaging.feature.conversation.port.data.conversation.model.send

import dev.bipinnatus.messaging.feature.conversation.port.data.conversation.model.metadata.ConversationMetadata
import dev.bipinnatus.messaging.feature.conversation.port.data.subscription.model.SubId
import dev.bipinnatus.messaging.feature.conversation.port.datamodel.data.ConversationParticipantsData
import dev.bipinnatus.messaging.feature.conversation.port.datamodel.data.ParticipantData

internal data class ConversationSendData(
    val metadata: ConversationMetadata,
    val participants: ConversationParticipantsData,
    val selfParticipant: ParticipantData?,
) {
    val selfSubId: SubId
        get() = SubId(selfParticipant?.subId ?: ParticipantData.DEFAULT_SELF_SUB_ID)
}
