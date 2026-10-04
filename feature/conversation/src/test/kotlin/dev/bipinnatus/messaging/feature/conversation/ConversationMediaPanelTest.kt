package dev.bipinnatus.messaging.feature.conversation

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import dev.bipinnatus.messaging.core.domain.ArchiveMode
import dev.bipinnatus.messaging.core.domain.Conversation
import dev.bipinnatus.messaging.core.domain.ConversationDeletion
import dev.bipinnatus.messaging.core.domain.ConversationListItem
import dev.bipinnatus.messaging.core.domain.ConversationOptions
import dev.bipinnatus.messaging.core.domain.Draft
import dev.bipinnatus.messaging.core.domain.Message
import dev.bipinnatus.messaging.core.domain.MessageRepository
import dev.bipinnatus.messaging.core.domain.OutgoingMessage
import dev.bipinnatus.messaging.core.domain.Participant
import dev.bipinnatus.messaging.core.domain.SelfSubscription
import dev.bipinnatus.messaging.core.domain.ConversationRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * U4 对接冒烟:会话屏"附件"按钮 → mediapicker 面板;面板确认收起 → 附件 chips 回到
 * 输入区;选中集走既有 addAttachment/removeAttachment 链(U4-lite 启动器路径已替换)。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ConversationMediaPanelTest {

    @get:Rule
    val composeRule = createComposeRule()

    private class FakeRepos : ConversationRepository, MessageRepository {
        val messagesFlow = MutableStateFlow<List<Message>>(emptyList())
        override fun observeMessages(conversationId: String): Flow<List<Message>> = messagesFlow
        override fun observeConversations(archiveMode: ArchiveMode): Flow<List<Conversation>> =
            flowOf(emptyList())

        override fun observeConversationListItems(
            archiveMode: ArchiveMode,
        ): Flow<List<ConversationListItem>> = flowOf(emptyList())
        override fun observeDraft(conversationId: String): Flow<Draft?> = flowOf(null)
        val titleFlow = MutableStateFlow<String?>(null)
        override fun observeConversationTitle(conversationId: String): Flow<String?> = titleFlow
        override fun observeActiveSelfSubscriptions(): Flow<List<SelfSubscription>> =
            flowOf(emptyList())

        override fun observeConversationParticipants(
            conversationId: String,
        ): Flow<List<Participant>> = flowOf(emptyList())

        override fun observeConversationSelfParticipants(
            conversationId: String,
        ): Flow<List<Participant>> = flowOf(emptyList())

        override fun observeBlockedParticipants(): Flow<List<Participant>> =
            flowOf(emptyList())

        override fun observeConversationOptions(
            conversationId: String,
        ): Flow<ConversationOptions?> = flowOf(null)

        override suspend fun archiveConversation(conversationId: String) = Unit
        override suspend fun unarchiveConversation(conversationId: String) = Unit
        override suspend fun deleteConversations(
            conversations: List<ConversationDeletion>,
        ) = Unit
        override suspend fun getOrCreateConversation(recipients: List<String>): String =
            "conv-created"

        override suspend fun markConversationRead(conversationId: String) = Unit
        override suspend fun setConversationFocus(conversationId: String) = Unit
        override suspend fun unsetConversationFocus() = Unit
        override suspend fun setDestinationBlocked(
            destination: String,
            blocked: Boolean,
            conversationId: String?,
        ) = Unit

        override suspend fun sendMessage(message: OutgoingMessage) = Unit
        override suspend fun saveDraft(conversationId: String, text: String) = Unit
        override suspend fun deleteMessage(messageId: String) = Unit
        override suspend fun resendMessage(messageId: String) = Unit
        override suspend fun redownloadMms(messageId: String) = Unit
    }

    private fun render(repos: FakeRepos): ConversationViewModel {
        val viewModel = ConversationViewModel(
            conversationRepository = repos,
            messageRepository = repos,
            conversationId = "conv-mp",
        )
        composeRule.setContent {
            ConversationScreen(viewModel = viewModel, onBack = {})
        }
        return viewModel
    }

    @Test
    fun attachButton_opensPanel_withDocumentTabReachable() {
        val repos = FakeRepos()
        render(repos)

        // 面板未开:点"添加附件"开面板(四页签入口)。
        composeRule.onNodeWithContentDescription("添加附件").performClick()
        composeRule.onNodeWithTag("mediapicker_panel").assertExists()
        composeRule.onNodeWithTag("mediapicker_tab_document").performClick()
        composeRule.onNodeWithTag("mediapicker_pick_documents").assertExists()
        composeRule.onNodeWithTag("mediapicker_tab_gallery").performClick()
    }

    @Test
    fun selectionFlowsThroughViewModelAttachments_andConfirmCloses() {
        val repos = FakeRepos()
        val viewModel = render(repos)

        composeRule.onNodeWithContentDescription("添加附件").performClick()
        composeRule.onNodeWithTag("mediapicker_panel").assertExists()

        // 选中即入待发集(既有 addAttachment 链;图库/相机/录音共用同一回调)。
        composeRule.runOnIdle {
            viewModel.addAttachment("content://mp/1", "image/jpeg")
        }
        composeRule.onNodeWithTag("mediapicker_confirm_bar").assertExists()
        composeRule.onNodeWithTag("mediapicker_confirm").performClick()

        // 确认 = 收面板回输入区(resumeCompose 语义),附件 chips 显示在输入区。
        composeRule.onNodeWithTag("mediapicker_panel").assertDoesNotExist()
        composeRule.onNodeWithContentDescription("移除附件").assertExists()
    }

    @Test
    fun panelUnselect_removesFromViewModelAttachments() {
        val repos = FakeRepos()
        val viewModel = render(repos)
        composeRule.runOnIdle {
            viewModel.addAttachment("content://mp/1", "image/jpeg")
        }

        composeRule.onNodeWithContentDescription("添加附件").performClick()
        // 面板 onUnselect 回调 → removeAttachment(图库取消选择同链)。
        composeRule.runOnIdle {
            viewModel.removeAttachment("content://mp/1")
        }
        composeRule.onNodeWithTag("mediapicker_confirm_bar").assertDoesNotExist()
        composeRule.onNodeWithTag("mediapicker_panel").assertExists()
    }

    /** 参数面联检(映射面:OutgoingAttachment ↔ MediaPickerItem 同形)。 */
    @Test
    fun panelItemMapping_matchesOutgoingAttachmentShape() {
        val item = dev.bipinnatus.messaging.feature.mediapicker.MediaPickerItem(
            "content://x",
            "video/mp4",
        )
        assertEquals("content://x", item.uri)
        assertEquals("video/mp4", item.contentType)
    }
}
