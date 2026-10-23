package dev.bipinnatus.messaging.feature.conversation

/**
 * 会话页底部三态(规格 ⑤ §7.1)。名字与 `:feature:mediapicker` 的那套**无关**——
 * feature→feature 依赖禁令(规格 ⑤ P7 / hygiene T2.2)不允许这里出现
 * `MediaPickerExpansion` 这个枚举名,两者由 `:app` 的媒体面板缝做映射
 * (ConversationAccess.kt 的 `mediaPickerPanelSlot`)。
 *
 * 三态归**会话页**所有(规格 ⑤ D5/W7):`showMediaPicker: Boolean` 只能表达两态,
 * 而面板已经能到三态;且面板自己揣着状态会有两处真相。
 */
enum class ComposerPanelExpansion { COLLAPSED, HALF, FULL }

/**
 * 面板上行的收档规则(规格 ⑤ §7.2)。
 *
 * 现在**就是**直通:它存在唯一的理由是把"面板知道而会话页不知道"的规则(横屏强制 FULL,
 * 规格 ⑤ §3 E12 目前在面板内部)留出一个改点——那时只改这个函数,会话页的测试面不用重写。
 * **别把它写成带 `if` 的聪明版本**:现在没有那条知识(T14 会红)。
 */
internal fun reducePanelExpansion(
    current: ComposerPanelExpansion,
    reported: ComposerPanelExpansion,
): ComposerPanelExpansion = reported