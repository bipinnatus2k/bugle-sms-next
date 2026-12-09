package dev.bipinnatus.messaging.feature.conversation.port.ui.common.components.attachment

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.net.toUri
import dev.bipinnatus.messaging.feature.conversation.R
import dev.bipinnatus.messaging.feature.conversation.port.data.extension.isMessageAttachmentUri
import dev.bipinnatus.messaging.feature.conversation.port.ui.UIIntents
import dev.bipinnatus.messaging.feature.conversation.port.util.ContentType
import dev.bipinnatus.messaging.feature.conversation.port.util.LogUtil
import dev.bipinnatus.messaging.feature.conversation.port.util.UiUtils

private const val LOG_TAG = "AttachmentPreviewLauncher"

internal fun openAttachmentPreview(
    context: Context,
    contentUri: String,
    contentType: String,
) {
    val attachmentUri = contentUri.toUri()
    when {
        !attachmentUri.isMessageAttachmentUri() -> {
            LogUtil.w(LOG_TAG, "Refusing to open a URI that is not a message attachment")
            UiUtils.showToastAtBottom(R.string.port_activity_not_found_message)
        }

        ContentType.isVideoType(contentType) -> {
            UIIntents.get().launchFullScreenVideoViewer(context, attachmentUri)
        }

        else -> {
            openGenericAttachmentPreview(
                context = context,
                attachmentUri = attachmentUri,
                contentType = contentType,
            )
        }
    }
}

private fun openGenericAttachmentPreview(
    context: Context,
    attachmentUri: Uri,
    contentType: String,
) {
    val intent = Intent(Intent.ACTION_VIEW)
        .setDataAndType(attachmentUri, contentType)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)

    try {
        context.startActivity(intent)
    } catch (exception: ActivityNotFoundException) {
        LogUtil.w(LOG_TAG, "No activity found for the attachment preview intent", exception)
        UiUtils.showToastAtBottom(R.string.port_activity_not_found_message)
    } catch (exception: SecurityException) {
        LogUtil.w(LOG_TAG, "Not allowed to open the attachment", exception)
        UiUtils.showToastAtBottom(R.string.port_activity_not_found_message)
    }
}
