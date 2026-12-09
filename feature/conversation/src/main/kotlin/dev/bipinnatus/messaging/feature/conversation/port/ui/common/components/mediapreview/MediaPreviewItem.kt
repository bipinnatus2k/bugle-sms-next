package dev.bipinnatus.messaging.feature.conversation.port.ui.common.components.mediapreview

import androidx.compose.runtime.Immutable

@Immutable
internal data class MediaPreviewItem(
    val contentUri: String,
    val contentType: String,
    val isVideo: Boolean,
)
