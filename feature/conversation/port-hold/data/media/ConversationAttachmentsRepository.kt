package dev.bipinnatus.messaging.feature.conversation.port.data.media.repository

import android.content.ContentResolver
import android.content.ContentValues
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import android.webkit.MimeTypeMap
import androidx.core.net.toUri
import dev.bipinnatus.messaging.feature.conversation.port.data.conversation.model.draft.ConversationDraftAttachment
import dev.bipinnatus.messaging.feature.conversation.port.data.conversation.model.draft.PhotoPickerDraftAttachment
import dev.bipinnatus.messaging.feature.conversation.port.data.media.model.AttachmentToSave
import dev.bipinnatus.messaging.feature.conversation.port.data.media.model.PhotoPickerDraftAttachmentResult
import dev.bipinnatus.messaging.feature.conversation.port.data.media.model.SaveAttachmentsResult
import dev.bipinnatus.messaging.feature.conversation.port.data.vcard.composer.ContactVCardComposer
import dev.bipinnatus.messaging.feature.conversation.port.datamodel.MediaScratchFileProvider
import dev.bipinnatus.messaging.feature.conversation.port.di.core.IoDispatcher
import dev.bipinnatus.messaging.feature.conversation.port.util.ContentType
import dev.bipinnatus.messaging.feature.conversation.port.util.LogUtil
import dev.bipinnatus.messaging.feature.conversation.port.util.core.extension.typedFlow
import dev.bipinnatus.messaging.feature.conversation.port.util.core.extension.unitFlow
import java.io.IOException
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn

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

