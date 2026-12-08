package dev.bipinnatus.messaging.feature.settings

import dev.bipinnatus.messaging.core.domain.MmsTransportPreference

/** hub 行(VM 投影;第一行恒为 [General],其后为旧 SettingsData 197-225 行排布的订阅行)。 */
sealed interface SettingsHubRow {
    data object General : SettingsHubRow

    /**
     * u12/02: RCS Provider 状态行。只在 Provider 可用时入列(不可用 = 设置里没有 RCS
     * 入口);[degraded] 来自协商契约版本低于本机,表示追加能力缺失而非不可用。
     * [title] 为 Provider 自报标签,null 时 UI 用固定文案兜底。
     */
    data class Rcs(
        val title: String?,
        val degraded: Boolean,
        val contractVersion: Int,
        val detail: String?,
    ) : SettingsHubRow

    data class Subscription(
        val subId: Int,
        val title: String,
        val detail: String,
    ) : SettingsHubRow
}

/** 通用设置屏状态(拉取式;[GeneralSettingsViewModel.refresh] 于 onResume 重取)。 */
data class GeneralSettingsUiState(
    val isDefaultSmsApp: Boolean = true,
    val defaultSmsAppLabel: String = "",
    val sendSound: Boolean = true,
    val swipeToDelete: Boolean = false,
    val transportMode: MmsTransportPreference = MmsTransportPreference.AUTO,
)

/** 每卡设置屏状态(镜像 SubscriptionSettings;加载中用安全默认)。 */
data class SubscriptionSettingsUiState(
    val loaded: Boolean = false,
    val groupMmsAllowed: Boolean = false,
    val deliveryReportsAllowed: Boolean = false,
    val groupMmsEnabled: Boolean = true,
    /** 空串 = 未知号码(旧 PhoneNumberPreference 摘要的 Unknown 分支)。 */
    val displayPhoneNumber: String = "",
    val autoRetrieveMms: Boolean = true,
    val autoRetrieveMmsWhenRoaming: Boolean = false,
    val deliveryReports: Boolean = false,
    /** u9:垃圾拦截开关(默认 true = 票面 §7 裁定 5;只门禁拦截,验证码提取不受门)。 */
    val spamFilterEnabled: Boolean = true,
    val editable: Boolean = true,
    // ---- u12/06:RCS 每订阅配置面 ----
    /** Provider 可用/降级时显示整个 RCS 小节。 */
    val rcsAvailable: Boolean = false,
    /** 每订阅开关(持久化;关闭 → stopForSub 且出向不再选 RCS)。 */
    val rcsEnabled: Boolean = true,
    /** 协商契约缺 v2 provisioning 方法时为 false → 显示"该能力不可用"。 */
    val rcsProvisioningSupported: Boolean = false,
    val rcsRegistration: dev.bipinnatus.messaging.core.domain.RcsRegistrationState =
        dev.bipinnatus.messaging.core.domain.RcsRegistrationState.UNREGISTERED,
    val rcsProvisioning: dev.bipinnatus.messaging.core.domain.RcsProvisioningState =
        dev.bipinnatus.messaging.core.domain.RcsProvisioningState.NOT_PROVISIONED,
    /** Provider 要求 OTP 时弹输入框(值只活在对话框,不写 Room/日志)。 */
    val rcsOtpRequired: Boolean = false,
    /** 可读 OTP 错误(可重试)。 */
    val rcsOtpError: String? = null,
    /** 非 null → 弹 ToS 同意框(ticket 06)。 */
    val rcsTosId: String? = null,
)
