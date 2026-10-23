package dev.bipinnatus.messaging.feature.conversation

import androidx.compose.runtime.Composable

/**
 * U4 附件面板缝(hygiene T2.2):会话屏对附件选择器 UI 的最小契约,由 :app 聚合层
 * 注入 :feature:mediapicker 的 MediaPickerPanel —— feature 间零依赖。
 *
 * 语义与直挂版一致:selected 高亮待发附件集(与 domain OutgoingAttachment 同形);
 * onSelect 选中即入待发集;onUnselect(uri) 从待发集移除;onConfirm/onDismiss 收起
 * 面板回输入区(附件 chips 复位)。
 *
 * 规格 ⑤ §7.2 扩容两个形参:三态归会话页所有(D5),所以
 *  - [expansion] 是**下行**:COLLAPSED 时会话页**不组合**面板,`:app` 只在被调用时画面板;
 *  - [onExpansionChange] 是面板把手/惯性手势的**上行**通道,`:app` 把
 *    `MediaPickerExpansion.HALF/FULL/CLOSED` 映射成 `HALF/FULL/COLLAPSED` 再转传。
 */
data class MediaPick(val uri: String, val contentType: String)

typealias MediaPickerPanelSlot = @Composable (
    selected: List<MediaPick>,
    onSelect: (MediaPick) -> Unit,
    onUnselect: (uri: String) -> Unit,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    expansion: ComposerPanelExpansion,
    onExpansionChange: (ComposerPanelExpansion) -> Unit,
) -> Unit