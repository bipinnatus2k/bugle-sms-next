package dev.bipinnatus.messaging.feature.conversation.port.data.media.repository

import dev.bipinnatus.messaging.feature.conversation.port.data.conversation.model.draft.ConversationDraftAttachment
import dev.bipinnatus.messaging.feature.conversation.port.data.conversation.model.draft.PhotoPickerDraftAttachment
import dev.bipinnatus.messaging.feature.conversation.port.data.media.model.AttachmentToSave
import dev.bipinnatus.messaging.feature.conversation.port.data.media.model.PhotoPickerDraftAttachmentResult
import dev.bipinnatus.messaging.feature.conversation.port.data.media.model.SaveAttachmentsResult
import kotlinx.coroutines.flow.Flow

/**
 * 上游 `ConversationAttachmentsRepository` 的活版本接口(会话页消费面)。
 *
 * 照片选择器/相机/联系人 vCard 的草稿装配属于排除面(本仓 `:feature:mediapicker`),
 * 会话页选择态只消费 [saveAttachmentsToMediaStore]。
 */
internal interface ConversationAttachmentsRepository {
    fun createDraftAttachmentsFromPhotoPicker(
        contentUris: List<String>,
    ): Flow<PhotoPickerDraftAttachmentResult>

    fun createDraftAttachmentsFromContacts(
        contactUris: List<String>,
    ): Flow<List<ConversationDraftAttachment>>

    fun deleteTemporaryAttachment(
        contentUri: String,
    ): Flow<Unit>

    fun saveAttachmentsToMediaStore(
        attachments: List<AttachmentToSave>,
    ): Flow<SaveAttachmentsResult>
}
