package dev.bipinnatus.messaging.feature.conversation.port.datamodel

import android.content.ContentResolver
import android.net.Uri

/**
 * 移植兼容:上游 `MediaScratchFileProvider.isMediaScratchSpaceUri`。
 *
 * 上游 authority 由 `BuildConfig.APPLICATION_ID + ".datamodel.MediaScratchFileProvider"`
 * 派生;移植层按后缀判定,避免把 host 应用的 `BuildConfig` 拉进 feature 模块。
 * 该判定只用于"附件 URI 是否可外发/复制",路径段数校验与上游一致。
 */
internal object MediaScratchFileProvider {
    private const val AUTHORITY_SUFFIX = ".datamodel.MediaScratchFileProvider"
    private const val VALID_FILE_ID_PATTERN = "^[A-Za-z0-9_-]+$"

    fun isMediaScratchSpaceUri(uri: Uri): Boolean {
        val segments = uri.pathSegments
        return uri.scheme == ContentResolver.SCHEME_CONTENT &&
            uri.authority?.endsWith(AUTHORITY_SUFFIX) == true &&
            segments.size == 1 &&
            segments[0].matches(Regex(VALID_FILE_ID_PATTERN))
    }
}
