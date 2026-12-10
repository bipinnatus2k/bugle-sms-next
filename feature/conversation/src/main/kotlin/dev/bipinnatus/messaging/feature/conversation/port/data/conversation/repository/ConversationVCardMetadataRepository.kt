package dev.bipinnatus.messaging.feature.conversation.port.data.conversation.repository

import dev.bipinnatus.messaging.feature.conversation.port.data.conversation.model.attachment.ConversationVCardAttachmentMetadata
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow

/**
 * 上游 `ConversationVCardMetadataRepository` 的活版本接口(只保留读取面)。
 */
internal interface ConversationVCardMetadataRepository {
    fun observeAttachmentMetadata(
        contentUri: String?,
        refreshes: Flow<Unit> = emptyFlow(),
    ): Flow<ConversationVCardAttachmentMetadata>
}
