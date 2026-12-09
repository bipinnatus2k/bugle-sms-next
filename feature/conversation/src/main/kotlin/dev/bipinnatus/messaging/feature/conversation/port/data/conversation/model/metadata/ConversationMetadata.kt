package dev.bipinnatus.messaging.feature.conversation.port.data.conversation.model.metadata

import dev.bipinnatus.messaging.feature.conversation.port.data.conversation.model.ParticipantId

internal data class ConversationMetadata(
    val conversationName: String,
    val selfParticipantId: ParticipantId?,
    val isGroupConversation: Boolean,
    val includeEmailAddress: Boolean,
    val participantCount: Int,
    val otherParticipantDisplayDestination: String?,
    val otherParticipantNormalizedDestination: String?,
    val otherParticipantContactLookupKey: String?,
    val otherParticipantPhotoUri: String?,
    val isArchived: Boolean,
    val isBlocked: Boolean,
    val isSnoozed: Boolean,
    val composerAvailability: ConversationComposerAvailability,
    val sortTimestamp: Long,
)
