package dev.bipinnatus.messaging.feature.conversation.port.data.conversationsettings.model

import dev.bipinnatus.messaging.feature.conversation.port.data.conversation.model.ConversationId
import dev.bipinnatus.messaging.feature.conversation.port.data.conversation.model.ParticipantId
import dev.bipinnatus.messaging.feature.conversation.port.datamodel.data.ParticipantData
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf

internal data class ConversationSettingsData(
    val conversationId: ConversationId,
    val conversationTitle: String = "",
    val isArchived: Boolean = false,
    val isSnoozed: Boolean = false,
    val participants: ImmutableList<ParticipantData> = persistentListOf(),
    val dbSelfParticipantId: ParticipantId? = null,
)
