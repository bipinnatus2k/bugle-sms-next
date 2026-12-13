package dev.bipinnatus.messaging.core.domain

import kotlinx.coroutines.flow.Flow

/**
 * 设置域契约(S1/U5):通用设置 + 每卡设置 + 设置 hub 行 + MMS 传输偏好。
 *
 * 语义锚点(全部零漂移,实现层负责):
 *  - 通用面 = 旧 `preferences_application.xml`(SettingsActivity/ApplicationSettingsActivity);
 *  - 每卡面 = 旧 `preferences_per_subscription.xml`(PerSubscriptionSettingsActivity),
 *    开关写旧 `BugleSubscriptionPrefs(subId)` —— 发送/下载链路读的就是同一份存储;
 *  - hub 行 = 旧 `SettingsData.getSettingsItems()`(常规行 + 多卡每卡一行/单卡"高级"行);
 *  - 传输偏好 = ADR-0003 的手动开关(实现 = TransportModeStore,新能力非旧功能)。
 */

/** 通用设置快照(拉取式:屏幕 onResume 重取,旧 onResume→updateSmsEnabledPreferences 语义)。 */
data class GeneralSettings(
    /** 本应用是否系统默认短信应用(旧 PhoneUtils.isDefaultSmsApp)。 */
    val isDefaultSmsApp: Boolean,
    /** "默认短信应用"行的摘要:当前默认应用名(本应用为默认时显示自己)。 */
    val defaultSmsAppLabel: String,
    /** 信息发送提示音(旧 send_sound_pref)。 */
    val sendSound: Boolean,
    /** 右滑删除会话(旧 swipe_right_deletes_conversation_key)。 */
    val swipeToDelete: Boolean,
)

/** 每卡设置快照(旧 preferences_per_subscription + 运营商门 + 默认应用禁用逻辑)。 */
data class SubscriptionSettings(
    val subId: Int,
    /** 运营商允许群发彩信(不允许则整行隐藏;旧 MmsConfig.getGroupMmsEnabled)。 */
    val groupMmsAllowed: Boolean,
    /** 运营商允许送达报告(不允许则整行隐藏;旧 getSMSDeliveryReportsEnabled)。 */
    val deliveryReportsAllowed: Boolean,
    /** 群发彩信开关(旧 group_mms_pref)。 */
    val groupMmsEnabled: Boolean,
    /** 本卡号码展示值:偏好值或 canonical 兜底,已格式化;空串 = 未知(旧 PhoneNumberPreference.getSummary)。 */
    val displayPhoneNumber: String,
    /** 自动检索彩信(旧 auto_retrieve_mms_pref)。 */
    val autoRetrieveMms: Boolean,
    /** 漫游时自动检索(依赖上一项;旧 auto_retrieve_mms_when_roaming_pref)。 */
    val autoRetrieveMmsWhenRoaming: Boolean,
    /** 短信送达报告(旧 delivery_reports_pref)。 */
    val deliveryReports: Boolean,
    /**
     * 垃圾拦截开关(u9;新键 buglesub_spam_filter,legacy 无对应,默认 true = 票面
     * §7 裁定 5 按「默认开」落地)。**只门禁拦截**:验证码提取不受其门(独立能力,
     * 通知增强无害)。receive 链消费经 DataModule 的 runBlocking 投影(同引擎
     * deliveryReportsSource 先例)。
     */
    val spamFilterEnabled: Boolean = true,
    /** 是否可编辑(非默认短信应用时整体禁用,旧 PerSubscriptionSettingsFragment 尾段)。 */
    val editable: Boolean,
)

/** 设置 hub 的一行(SettingsData.SettingsItem 的投影)。 */
data class SettingsSelfRow(
    val subId: Int,
    /** 行标题:单活动卡时固定"高级设置",多卡时 "SIM 卡 "<名>""(旧 sim_specific_settings)。 */
    val title: String,
    /** 行摘要:本卡号码显示值或"未知号码"。 */
    val detail: String,
)

/** MMS 传输偏好(ADR-0003;值语义见 TransportModeStore)。 */
enum class MmsTransportPreference {
    /** 平台优先,失败自动降级 HTTP 一次(默认)。 */
    AUTO,

    /** 固定平台轨。 */
    PLATFORM,

    /** 固定 HTTP 轨。 */
    HTTP,
}

interface SettingsRepository {
    suspend fun getGeneralSettings(): GeneralSettings

    /**
     * 右滑删除偏好的活流(S10/T10.6):会话列表按此切换滑动手势语义(默认双滑 = 归档;
     * 开启 → 右滑 = 删除,左滑仍归档)。DataStore 活流,设置页切换即时生效。
     */
    fun observeSwipeToDelete(): Flow<Boolean>

    suspend fun setSendSound(enabled: Boolean)

    suspend fun setSwipeToDelete(enabled: Boolean)

    /**
     * 自定义拦截规则总开关(全局;关 = 垃圾自定义规则与发件人名单不进分析快照,
     * 内置词表/管线照常)。与 per-sub 的 [setSpamFilter] 分层:本开关关的是用户自
     * 定义规则那一层,不关内置拦截判定本身。DataStore 活流,拦截规则屏切换即时生效
     * (缓存下条短信即按新开关);缺键默认开。
     */
    fun observeInterceptRulesEnabled(): Flow<Boolean>

    suspend fun setInterceptRulesEnabled(enabled: Boolean)

    /**
     * 自定义验证码规则总开关(全局;关 = 仅内置验证码管线,自定义规则库不参与提取)。
     * 与拦截总开关独立(验证码提取不属拦截语义);DataStore 活流,缺键默认开。
     */
    fun observeCodeRulesEnabled(): Flow<Boolean>

    suspend fun setCodeRulesEnabled(enabled: Boolean)

    /** hub 行流(旧 SettingsData 自参与者 loader;实现过滤活动订阅并按 旧 197-225 行 排布)。 */
    fun observeSelfRows(): Flow<List<SettingsSelfRow>>

    suspend fun getSubscriptionSettings(subId: Int): SubscriptionSettings

    /** 群发彩信开关(旧 GroupMmsSettingDialog.changeGroupMmsSettings 的落点)。 */
    suspend fun setGroupMms(subId: Int, enabled: Boolean)

    /**
     * 本卡号码(旧 PhoneNumberPreference.setText + Activity 的 onSharedPreferenceChanged):
     * 输入 canonical 化后等于默认值则清除偏好;非空落偏好并触发 self 参与者刷新。
     */
    suspend fun setPhoneNumber(subId: Int, rawInput: String)

    suspend fun setAutoRetrieveMms(subId: Int, enabled: Boolean)

    suspend fun setAutoRetrieveMmsWhenRoaming(subId: Int, enabled: Boolean)

    suspend fun setDeliveryReports(subId: Int, enabled: Boolean)

    /**
     * 垃圾拦截开关(u9;per-sub:每卡拦截规则/意愿可能不同,或用户不想对某卡设置
     * 拦截)。写 DataStore 新键,无 legacy 镜像(垃圾过滤是新能力,无 legacy 读点)。
     */
    suspend fun setSpamFilter(subId: Int, enabled: Boolean)

    suspend fun getMmsTransportMode(): MmsTransportPreference

    suspend fun setMmsTransportMode(mode: MmsTransportPreference)
}
