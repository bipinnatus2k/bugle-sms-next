package dev.bipinnatus.messaging.feature.conversation.port.data.appsettings.repository

import dev.bipinnatus.messaging.feature.conversation.port.data.appsettings.model.LinkOpeningMode
import javax.inject.Inject

/**
 * `AppSettingsRepository` 的移植适配实现。
 *
 * 本仓 `:core:domain SettingsRepository` 目前没有"YouTube 预览开关"与"链接打开方式"
 * 两个偏好(它们属于上游通用设置面;本仓设置屏尚未迁到该面),因此:
 *  - `isYouTubeLinkPreviewsEnabled` = 旧默认 true(关闭预览是显式用户选择);
 *  - `getLinkOpeningMode` = 旧默认 `AskBeforeOpening`(先确认再打开)。
 * 等设置屏接入这两项后,在此处改为读 `SettingsRepository`(接口不变,调用点零改动)。
 */
internal class AppSettingsRepositoryAdapter @Inject constructor() : AppSettingsRepository {

    override suspend fun isYouTubeLinkPreviewsEnabled(): Boolean = true

    override suspend fun getLinkOpeningMode(): LinkOpeningMode = LinkOpeningMode.AskBeforeOpening
}
