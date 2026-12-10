package dev.bipinnatus.messaging.feature.conversation.port.ui.conversation.screen

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import dev.bipinnatus.messaging.feature.conversation.port.data.conversation.model.ArchivedConversation
import dev.bipinnatus.messaging.feature.conversation.port.data.conversation.model.ConversationId
import dev.bipinnatus.messaging.feature.conversation.port.data.conversation.model.MessageId
import dev.bipinnatus.messaging.feature.conversation.port.ui.conversation.screen.model.ConversationMessageAction
import dev.bipinnatus.messaging.feature.conversation.port.ui.conversation.screen.model.ConversationScreenEffect
import dev.bipinnatus.messaging.feature.conversation.port.ui.conversation.screen.model.ConversationScreenNavEvent
import dev.bipinnatus.messaging.feature.conversation.port.ui.conversation.screen.model.ConversationScreenScaffoldUiState
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

/**
 * 会话页移植的底栏状态(本仓 `ChatComposerBar` 的输入面;底栏 UI 及媒体选择器
 * 由 `:app` 的 slot 实现,见 [PortComposerSlot])。
 */
@Immutable
internal data class PortComposerUiState(
    val text: String = "",
    val attachments: ImmutableList<PortComposerAttachment> = persistentListOf(),
    val sims: ImmutableList<PortComposerSim> = persistentListOf(),
    val selectedSubId: Int? = null,
    val sendAllowed: Boolean = true,
)

@Immutable
internal data class PortComposerAttachment(
    val uri: String,
    val contentType: String,
)

@Immutable
internal data class PortComposerSim(
    val subId: Int,
    val label: String,
)

/**
 * 底栏 slot(沿用本仓跨 feature 的 slot 模式):`:app` 用本仓 `ChatComposerBar` +
 * `MediaPickerPanelSlot` 实现;媒体选择/相机不入移植包。
 *
 * 收敛成 (state, actions) 两参:Compose 编译器对 10 参 composable lambda 的
 * `$changed` 掩码有缺陷(`Function with 11 params had 1 changed params but expected 2`),
 * 两参即可绕开;内部模型仍不跨模块外泄(载体只用公开基础类型)。
 */
@Immutable
data class PortComposerState(
    val text: String = "",
    val attachments: List<Pair<String, String>> = emptyList(),
    val sims: List<Pair<Int, String>> = emptyList(),
    val selectedSubId: Int? = null,
    val sendAllowed: Boolean = true,
)

class PortComposerActions(
    val onTextChange: (String) -> Unit,
    val onSend: () -> Unit,
    val onAttachmentAdded: (uri: String, contentType: String) -> Unit,
    val onRemoveAttachment: (uri: String) -> Unit,
    val onSelectSim: (subId: Int?) -> Unit,
)

typealias PortComposerSlot = @Composable (
    state: PortComposerState,
    actions: PortComposerActions,
) -> Unit

/**
 * 会话页壳的 ViewModel 契约(lean:三处数据委托 + 本仓 composer 状态)。
 *
 * 与上游 `ConversationScreenModel` 的差异:composer/mediapicker/audio/SIM 的委托面
 * 整体移除(底栏保留本仓实现),只保留屏幕渲染所需的读态与动作。
 */
internal interface PortConversationScreenModel {
    val scaffoldUiState: StateFlow<ConversationScreenScaffoldUiState>
    val composer: StateFlow<PortComposerUiState>
    val effects: Flow<ConversationScreenEffect>
    val navigationEvents: Flow<ConversationScreenNavEvent>
    val archivedConversations: Flow<ArchivedConversation>
    val unarchivedConversationIds: Flow<ConversationId>

    // 消息流
    fun onLoadOlderMessages()
    fun onLoadNewerMessages()
    fun onLoadNewestMessages()
    fun onLoadMessage(messageId: MessageId)
    fun onTargetMessageShown(messageId: MessageId)
    fun onMessageHighlightFinished(messageId: MessageId)
    fun onMessageClick(messageId: MessageId)
    fun onMessageLongClick(messageId: MessageId)
    fun onMessageDownloadClick(messageId: MessageId)
    fun onMessageResendClick(messageId: MessageId)
    fun onMessageActionClick(messageId: MessageId, action: ConversationMessageAction)
    fun onMessageSelectionActionClick(action: ConversationMessageAction)
    fun onCopyTextClick(text: String)

    // 选择态
    fun dismissMessageSelection()
    fun confirmDeleteSelectedMessages()
    fun dismissDeleteMessageConfirmation()

    // 顶栏/会话动作
    fun onArchiveConversationClick()
    fun onUnarchiveConversationClick()
    fun onUnblockClick()
    fun onAddContactClick()
    fun onDeleteConversationClick()
    fun confirmDeleteConversation()
    fun dismissDeleteConversationConfirmation()
    fun onUndoArchiveClick(archivedConversation: ArchivedConversation)
    fun onUndoUnarchiveClick(conversationId: ConversationId)

    // 生命周期/底栏
    fun onScreenForegrounded()
    fun onScreenBackgrounded()
    fun onDraftTextChange(text: String)
    fun onSendClick()
    fun onAttachmentAdded(uri: String, contentType: String)
    fun onRemoveAttachment(uri: String)
    fun onSelectSim(subId: Int?)
}
