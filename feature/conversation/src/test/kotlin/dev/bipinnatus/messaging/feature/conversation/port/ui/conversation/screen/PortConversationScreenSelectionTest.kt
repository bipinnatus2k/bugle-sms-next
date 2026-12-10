package dev.bipinnatus.messaging.feature.conversation.port.ui.conversation.screen

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import dev.bipinnatus.messaging.feature.conversation.port.data.conversation.model.ArchivedConversation
import dev.bipinnatus.messaging.feature.conversation.port.data.conversation.model.ConversationId
import dev.bipinnatus.messaging.feature.conversation.port.data.conversation.model.MessageId
import dev.bipinnatus.messaging.feature.conversation.R
import dev.bipinnatus.messaging.feature.conversation.port.ui.conversation.CONVERSATION_SELECTION_OVERFLOW_BUTTON_TEST_TAG
import dev.bipinnatus.messaging.feature.conversation.port.ui.conversation.screen.model.ConversationMessageAction
import dev.bipinnatus.messaging.feature.conversation.port.ui.conversation.screen.model.ConversationMessageSelectionUiState
import dev.bipinnatus.messaging.feature.conversation.port.ui.conversation.screen.model.ConversationScreenEffect
import dev.bipinnatus.messaging.feature.conversation.port.ui.conversation.screen.model.ConversationScreenNavEvent
import dev.bipinnatus.messaging.feature.conversation.port.ui.conversation.screen.model.ConversationScreenScaffoldUiState
import kotlinx.collections.immutable.persistentSetOf
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emptyFlow
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * 壳层回归:选择态一旦进入,顶栏必须切到选择态顶栏(用户真机反馈
 * 「点击 Select message 无反应」的 UI 面锁定)。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PortConversationScreenSelectionTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun `selection state switches the top bar`() {
        val model = FakeScreenModel()

        compose.setContent {
            PortConversationScreen(
                screenModel = model,
                composerSlot = { _, _ -> },
                onNavigateBack = {},
            )
        }
        compose.waitForIdle()
        val closeLabel = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
            .getString(R.string.port_close_selection)
        compose.onNodeWithContentDescription(closeLabel).assertDoesNotExist()

        model.scaffold.value = model.scaffold.value.copy(
            selection = ConversationMessageSelectionUiState(
                selectedMessageIds = persistentSetOf(MessageId("message-1")),
                availableActions = persistentSetOf(ConversationMessageAction.Delete),
            ),
        )
        compose.waitForIdle()

        compose.onNodeWithContentDescription(closeLabel).assertExists()
    }

    private class FakeScreenModel : PortConversationScreenModel {
        val scaffold = MutableStateFlow(ConversationScreenScaffoldUiState())

        override val scaffoldUiState: StateFlow<ConversationScreenScaffoldUiState> = scaffold
        override val composer: StateFlow<PortComposerUiState> = MutableStateFlow(PortComposerUiState())
        override val effects: Flow<ConversationScreenEffect> = emptyFlow()
        override val navigationEvents: Flow<ConversationScreenNavEvent> = emptyFlow()
        override val archivedConversations: Flow<ArchivedConversation> = emptyFlow()
        override val unarchivedConversationIds: Flow<ConversationId> = emptyFlow()

        override fun onLoadOlderMessages() = Unit
        override fun onLoadNewerMessages() = Unit
        override fun onLoadNewestMessages() = Unit
        override fun onLoadMessage(messageId: MessageId) = Unit
        override fun onTargetMessageShown(messageId: MessageId) = Unit
        override fun onMessageHighlightFinished(messageId: MessageId) = Unit
        override fun onMessageClick(messageId: MessageId) = Unit
        override fun onMessageLongClick(messageId: MessageId) = Unit
        override fun onMessageDownloadClick(messageId: MessageId) = Unit
        override fun onMessageResendClick(messageId: MessageId) = Unit
        override fun onMessageActionClick(messageId: MessageId, action: ConversationMessageAction) = Unit
        override fun onMessageSelectionActionClick(action: ConversationMessageAction) = Unit
        override fun onCopyTextClick(text: String) = Unit
        override fun dismissMessageSelection() = Unit
        override fun confirmDeleteSelectedMessages() = Unit
        override fun dismissDeleteMessageConfirmation() = Unit
        override fun onArchiveConversationClick() = Unit
        override fun onUnarchiveConversationClick() = Unit
        override fun onUnblockClick() = Unit
        override fun onAddContactClick() = Unit
        override fun onDeleteConversationClick() = Unit
        override fun confirmDeleteConversation() = Unit
        override fun dismissDeleteConversationConfirmation() = Unit
        override fun onUndoArchiveClick(archivedConversation: ArchivedConversation) = Unit
        override fun onUndoUnarchiveClick(conversationId: ConversationId) = Unit
        override fun onScreenForegrounded() = Unit
        override fun onScreenBackgrounded() = Unit
        override fun onDraftTextChange(text: String) = Unit
        override fun onSendClick() = Unit
        override fun onAttachmentAdded(uri: String, contentType: String) = Unit
        override fun onRemoveAttachment(uri: String) = Unit
        override fun onSelectSim(subId: Int?) = Unit
    }
}
