package dev.bipinnatus.messaging.feature.conversation.port.domain.conversation.usecase.avatar

import dev.bipinnatus.messaging.core.domain.avatarTilesOf
import javax.inject.Inject

internal fun interface ResolveAvatarUri {
    operator fun invoke(icon: String?): String?
}

/**
 * 上游 `ResolveAvatarUri` 语义:avatar 协议串取主照片 uri,非协议串原样返回,空白为 null。
 *
 * 解析直接复用本仓 `:core:domain` 的 [avatarTilesOf](同一 `messaging://avatar/…` 协议的
 * 唯一解析器,含 `m` 参数与百分号解码)。与上游的唯一差异:对群组型(`g`)串,
 * 上游 `getPrimaryUri` 返回 null,这里返回首个成员的照片 —— 本用例只服务单参与者头像,
 * 群组串不应出现在该入参位。
 */
internal class ResolveAvatarUriImpl @Inject constructor() : ResolveAvatarUri {

    override operator fun invoke(icon: String?): String? {
        val iconUriString = icon?.takeIf(String::isNotBlank) ?: return null

        return avatarTilesOf(icon = iconUriString, fallbackName = null)
            .firstOrNull()
            ?.photoUri
    }
}
