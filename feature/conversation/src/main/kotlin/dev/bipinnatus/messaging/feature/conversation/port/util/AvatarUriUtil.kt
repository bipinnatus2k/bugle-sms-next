package dev.bipinnatus.messaging.feature.conversation.port.util

import android.net.Uri

/**
 * 移植兼容:上游 `AvatarUriUtil` 中 UI 侧实际使用的两个判定。
 *
 * 本仓 `:core:domain` 有同协议的解析器 `avatarTilesOf`,移植层先按上游语义
 * (scheme `messaging` / authority `avatar`,主 URI 查询参数 `m`)做最小实现。
 */
internal object AvatarUriUtil {
    private const val SCHEME = "messaging"
    private const val AUTHORITY = "avatar"
    private const val PARAM_PRIMARY_URI = "m"

    fun isAvatarUri(uri: Uri): Boolean {
        return uri.scheme == SCHEME && uri.authority == AUTHORITY
    }

    fun getPrimaryUri(uri: Uri): Uri? {
        return uri.getQueryParameter(PARAM_PRIMARY_URI)?.let(Uri::parse)
    }
}
