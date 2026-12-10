package dev.bipinnatus.messaging.feature.conversation.port.data.media.repository

import android.content.ContentValues
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import dev.bipinnatus.messaging.feature.conversation.port.data.conversation.model.draft.ConversationDraftAttachment
import dev.bipinnatus.messaging.feature.conversation.port.data.media.model.AttachmentToSave
import dev.bipinnatus.messaging.feature.conversation.port.data.media.model.PhotoPickerDraftAttachmentResult
import dev.bipinnatus.messaging.feature.conversation.port.data.media.model.SaveAttachmentsResult
import dev.bipinnatus.messaging.feature.conversation.port.util.PortAppContext
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn

/**
 * `ConversationAttachmentsRepository` 的移植适配实现。
 *
 * - `saveAttachmentsToMediaStore`:移植本仓旧 `saveAttachmentsToStorage`
 *   (S7a.5 P-B 的 SaveAttachmentTask 等价物)——图片/视频进 Pictures/<应用名>,
 *   其余进 Downloads;pre-Q 无 RELATIVE_PATH 且未再申请写外存权限,直接计失败
 *   (与旧票面偏差申报一致)。
 * - 照片选择器/联系人草稿装配属排除面(本仓 `:feature:mediapicker`),显式空流;
 *   `deleteTemporaryAttachment` 无本仓暂存面,no-op。
 */
internal class ConversationAttachmentsRepositoryAdapter @Inject constructor() :
    ConversationAttachmentsRepository {

    override fun createDraftAttachmentsFromPhotoPicker(
        contentUris: List<String>,
    ): Flow<PhotoPickerDraftAttachmentResult> = flowOf()

    override fun createDraftAttachmentsFromContacts(
        contactUris: List<String>,
    ): Flow<List<ConversationDraftAttachment>> = flowOf(emptyList())

    override fun deleteTemporaryAttachment(contentUri: String): Flow<Unit> = flowOf(Unit)

    override fun saveAttachmentsToMediaStore(
        attachments: List<AttachmentToSave>,
    ): Flow<SaveAttachmentsResult> = flow {
        emit(saveAttachments(attachments))
    }.flowOn(Dispatchers.IO)

    private fun saveAttachments(attachments: List<AttachmentToSave>): SaveAttachmentsResult {
        val context = PortAppContext.require()
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            return SaveAttachmentsResult(
                imageCount = 0,
                videoCount = 0,
                otherCount = 0,
                failCount = attachments.size,
            )
        }

        val appName = context.applicationInfo.loadLabel(context.packageManager).toString()
        var images = 0
        var videos = 0
        var others = 0
        var failed = 0

        for (attachment in attachments) {
            try {
                val isImage = attachment.contentType.startsWith("image/")
                val isVideo = attachment.contentType.startsWith("video/")
                val collection = when {
                    isImage -> MediaStore.Images.Media.EXTERNAL_CONTENT_URI
                    isVideo -> MediaStore.Video.Media.EXTERNAL_CONTENT_URI
                    else -> MediaStore.Downloads.EXTERNAL_CONTENT_URI
                }
                val values = ContentValues().apply {
                    put(MediaStore.MediaColumns.MIME_TYPE, attachment.contentType)
                    put(
                        MediaStore.MediaColumns.RELATIVE_PATH,
                        if (isImage || isVideo) {
                            Environment.DIRECTORY_PICTURES + "/" + appName
                        } else {
                            Environment.DIRECTORY_DOWNLOADS
                        },
                    )
                    put(MediaStore.MediaColumns.IS_PENDING, 1)
                }
                val target = context.contentResolver.insert(collection, values)
                    ?: throw IllegalStateException("MediaStore insert rejected ${attachment.contentUri}")
                context.contentResolver.openInputStream(Uri.parse(attachment.contentUri))
                    ?.use { input ->
                        context.contentResolver.openOutputStream(target)?.use { output ->
                            input.copyTo(output)
                        } ?: throw IllegalStateException("no output stream")
                    } ?: throw IllegalStateException("no input stream ${attachment.contentUri}")
                context.contentResolver.update(
                    target,
                    ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) },
                    null,
                    null,
                )
                when {
                    isImage -> images++
                    isVideo -> videos++
                    else -> others++
                }
            } catch (error: Exception) {
                failed++
            }
        }

        return SaveAttachmentsResult(
            imageCount = images,
            videoCount = videos,
            otherCount = others,
            failCount = failed,
        )
    }
}
