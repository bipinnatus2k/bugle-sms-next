package dev.bipinnatus.messaging.feature.conversation.port.data.conversation.repository

import dev.bipinnatus.messaging.feature.conversation.port.data.conversation.mapper.ConversationVCardMetadataMapper
import dev.bipinnatus.messaging.feature.conversation.port.data.conversation.model.attachment.ConversationVCardAttachmentMetadata
import dev.bipinnatus.messaging.feature.conversation.port.data.vcard.repository.VCardEntryRepository
import javax.inject.Inject
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map

internal interface ConversationVCardMetadataRepository {
    fun observeAttachmentMetadata(
        contentUri: String?,
        refreshes: Flow<Unit> = emptyFlow(),
    ): Flow<ConversationVCardAttachmentMetadata>
}

