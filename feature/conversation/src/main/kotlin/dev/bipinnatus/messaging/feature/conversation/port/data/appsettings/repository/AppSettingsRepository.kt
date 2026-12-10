package dev.bipinnatus.messaging.feature.conversation.port.data.appsettings.repository

import dev.bipinnatus.messaging.feature.conversation.port.data.appsettings.model.LinkOpeningMode

/**
 * 上游 `AppSettingsRepository` 的活版本接口(只保留会话页当前消费的读面)。
 *
 * 上游完整接口还含 `getAppSettings()/setBooleanPref()/setLinkOpeningMode()`(设置屏 +
 * 聊天内开关);这些调用点未移植,等设置侧接入时再扩。实现见
 * [AppSettingsRepositoryAdapter](本仓 `:core:domain SettingsRepository` 暂无这两个偏好,
 * 先按旧默认值)。
 */
internal interface AppSettingsRepository {
    suspend fun isYouTubeLinkPreviewsEnabled(): Boolean

    suspend fun getLinkOpeningMode(): LinkOpeningMode
}
