package dev.bipinnatus.messaging.feature.conversation.port.ui.common.components.attachment

import android.content.Context
import android.content.Intent
import androidx.core.net.toUri
import dev.bipinnatus.messaging.feature.conversation.port.data.extension.isMessageAttachmentUri
import dev.bipinnatus.messaging.feature.conversation.port.util.LogUtil

/**
 * 上游 `openAttachmentPreview`(AttachmentPreviewLauncher.kt)的移植实现。
 *
 * 上游经 legacy `UIIntents` 构造 ACTION_VIEW 并跳转;本仓不搬 legacy intents 面,
 * 直接以 `Intent.ACTION_VIEW + GRANT_READ` 打开。上游的"仅消息附件 uri 可外发"
 * 守卫保留(`isMessageAttachmentUri`)。
 */
internal fun openAttachmentPreview(
    context: Context,
    contentUri: String,
    contentType: String,
) {
    if (!contentUri.isMessageAttachmentUri()) {
        LogUtil.w("AttachmentPreview", "Refusing to open non-attachment uri: $contentUri")
        return
    }

    val intent = Intent(Intent.ACTION_VIEW).apply {
        setDataAndType(contentUri.toUri(), contentType)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }

    runCatching { context.startActivity(intent) }
        .onFailure { error ->
            LogUtil.e("AttachmentPreview", "No activity for $contentUri ($contentType)", error)
        }
}
