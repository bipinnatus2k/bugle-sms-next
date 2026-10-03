package dev.bipinnatus.messaging.feature.conversation

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTextInput
import dev.bipinnatus.messaging.core.domain.ArchiveMode
import dev.bipinnatus.messaging.core.domain.Conversation
import dev.bipinnatus.messaging.core.domain.ConversationDeletion
import dev.bipinnatus.messaging.core.domain.ConversationListItem
import dev.bipinnatus.messaging.core.domain.ConversationRepository
import dev.bipinnatus.messaging.core.domain.Draft
import dev.bipinnatus.messaging.core.domain.Message
import dev.bipinnatus.messaging.core.domain.MessageRepository
import dev.bipinnatus.messaging.core.domain.OutgoingMessage
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** 冒烟:会话页在 Robolectric + Compose 下可渲染,输入可触发回调(U2)。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ConversationScreenSmokeTest {

    @get:Rule
    val composeRule = createComposeRule()

    private class FakeRepos : ConversationRepository, MessageRepository {
        override fun observeConversations(archiveMode: ArchiveMode): Flow<List<Conversation>> =
            flowOf(emptyList())

        override fun observeMessages(conversationId: String): Flow<List<Message>> =
            flowOf(emptyList())

        override fun observeDraft(conversationId: String): Flow<Draft?> = flowOf(null)
        val titleFlow = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)
        val selfSubIds = kotlinx.coroutines.flow.MutableStateFlow<
            List<dev.bipinnatus.messaging.core.domain.SelfSubscription>>(emptyList())
        override fun observeConversationTitle(conversationId: String): Flow<String?> = titleFlow
        override fun observeActiveSelfSubscriptions():
            Flow<List<dev.bipinnatus.messaging.core.domain.SelfSubscription>> = selfSubIds

        override fun observeConversationListItems(
            archiveMode: ArchiveMode,
        ): Flow<List<ConversationListItem>> = flowOf(emptyList())

        override suspend fun archiveConversation(conversationId: String) = Unit

        override suspend fun unarchiveConversation(conversationId: String) = Unit

        override suspend fun deleteConversations(conversations: List<ConversationDeletion>) = Unit
        override suspend fun getOrCreateConversation(recipients: List<String>): String = "conv-created"

        override suspend fun markConversationRead(conversationId: String) = Unit
    override suspend fun setConversationFocus(conversationId: String) = Unit
    override suspend fun unsetConversationFocus() = Unit

        // S7a P3/P4 补接口新成员(不参与本测试)。
        override fun observeConversationParticipants(conversationId: String):
            Flow<List<dev.bipinnatus.messaging.core.domain.Participant>> = flowOf(emptyList())
        override fun observeBlockedParticipants():
            Flow<List<dev.bipinnatus.messaging.core.domain.Participant>> = flowOf(emptyList())
        override fun observeConversationOptions(conversationId: String):
            Flow<dev.bipinnatus.messaging.core.domain.ConversationOptions?> = flowOf(null)
        override suspend fun setDestinationBlocked(
            destination: String,
            blocked: Boolean,
            conversationId: String?,
        ) = Unit

        override suspend fun sendMessage(message: OutgoingMessage) = Unit

        override suspend fun saveDraft(conversationId: String, text: String) = Unit
    }

    @Test
    fun screenRendersComposeBar_andAcceptsInput() {
        composeRule.setContent {
            val viewModel = ConversationViewModel(
                conversationRepository = FakeRepos(),
                messageRepository = FakeRepos(),
                conversationId = "conv-smoke",
            )
            ConversationScreen(viewModel = viewModel, onBack = {})
        }
        composeRule.onNodeWithContentDescription("发送").assertExists()
        composeRule.onNodeWithText("输入消息").performTextInput("hi")
    }

    @Test
    fun titleShowsRepositoryName_andSimChipsAppearWithTwoSubs() {
        val repos = FakeRepos()
        repos.titleFlow.value = "Alice"
        composeRule.setContent {
            val viewModel = ConversationViewModel(
                conversationRepository = repos,
                messageRepository = repos,
                conversationId = "conv-smoke",
            )
            ConversationScreen(viewModel = viewModel, onBack = {})
        }
        // 标题接仓库流(裸 id 修复)。
        composeRule.onNodeWithText("Alice").assertExists()
        // 单卡不显示选择行。
        composeRule.onNodeWithText("SIM 1").assertDoesNotExist()
        // 双卡显示 自动 + 两个 chip(B0 SIM 选择器接线)。
        composeRule.runOnUiThread {
            repos.selfSubIds.value = listOf(
                dev.bipinnatus.messaging.core.domain.SelfSubscription(2, "卡一"),
                dev.bipinnatus.messaging.core.domain.SelfSubscription(5, null),
            )
        }
        composeRule.onNodeWithText("自动").assertExists()
        composeRule.onNodeWithText("卡一").assertExists()
        composeRule.onNodeWithText("SIM 2").assertExists()
    }
}
