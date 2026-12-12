package dev.bipinnatus.messaging.feature.settings

import dev.bipinnatus.messaging.core.domain.MmsTransportPreference

/** hub 行(VM 投影;第一行恒为 [General],其后为旧 SettingsData 197-225 行排布的订阅行)。 */
sealed interface SettingsHubRow {
    data object General : SettingsHubRow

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
    /** 方向 B 搜索设置:保存最近搜索词条(默认开;关闭时仓库同步清历史)。 */
    val saveRecentSearches: Boolean = true,
    /** 搜索结果默认排序(true = 时间倒序最新在前)。 */
    val searchDefaultSortDesc: Boolean = true,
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
)
