package dev.bipinnatus.messaging.feature.conversation.port.domain.conversation.usecase.participant

import dev.bipinnatus.messaging.feature.conversation.port.datamodel.data.ParticipantData
import dev.bipinnatus.messaging.feature.conversation.port.sms.MmsConfig

internal fun conversationRecipientLimit(): Int {
    return MmsConfig.get(ParticipantData.DEFAULT_SELF_SUB_ID).recipientLimit
}
