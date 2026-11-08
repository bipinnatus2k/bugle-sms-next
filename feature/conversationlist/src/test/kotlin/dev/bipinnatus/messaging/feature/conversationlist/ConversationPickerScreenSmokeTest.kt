package dev.bipinnatus.messaging.feature.conversationlist

import androidx.paging.PagingData
import kotlinx.coroutines.flow.flowOf
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import dev.bipinnatus.messaging.core.domain.ArchiveMode
import dev.bipinnatus.messaging.core.domain.Conversation
import dev.bipinnatus.messaging.core.domain.ConversationDeletion
import dev.bipinnatus.messaging.core.domain.ConversationListItem
import dev.bipinnatus.messaging.core.domain.ConversationRepository
import dev.bipinnatus.messaging.core.domain.Draft
import dev.bipinnatus.messaging.core.domain.Message
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** 冒烟:选会话屏(转发/分享/小部件配置共用)渲染 + 选择回调(S3b)。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ConversationPickerScreenSmokeTest {

    @get:Rule
    val composeRule = createComposeRule()

    private class FakeRepos : ConversationRepository {
        val items = MutableStateFlow<List<ConversationListItem>>(emptyList())
        override fun observeConversationListItems(archiveMode: ArchiveMode):
            Flow<List<ConversationListItem>> = items
        override fun observeConversations(archiveMode: ArchiveMode):
            Flow<List<Conversation>> = kotlinx.coroutines.flow.flowOf(emptyList())
        // S10/T10.1 补接口新成员(分页读面;非分页测试 fake 发空 PagingData)。
    override fun observeConversationListItemsPaged(
        archiveMode: dev.bipinnatus.messaging.core.domain.ArchiveMode,
    ): kotlinx.coroutines.flow.Flow<PagingData<dev.bipinnatus.messaging.core.domain.ConversationListItem>> =
        kotlinx.coroutines.flow.flowOf(PagingData.empty())

    // S10/T10.2 补接口新成员(消息流分页读面;非分页测试 fake 发空 PagingData)。
    override suspend fun readMessageStreamOrder(
        conversationId: String,
    ): List<dev.bipinnatus.messaging.core.domain.MessageStreamOrder> = emptyList()

    override fun observeMessagesPaged(
        conversationId: String,
    ): kotlinx.coroutines.flow.Flow<androidx.paging.PagingData<dev.bipinnatus.messaging.core.domain.Message>> =
        kotlinx.coroutines.flow.flowOf(androidx.paging.PagingData.empty())


    override fun observeMessages(conversationId: String):
            Flow<List<Message>> = kotlinx.coroutines.flow.flowOf(emptyList())
        override fun observeDraft(conversationId: String): Flow<Draft?> =
            kotlinx.coroutines.flow.flowOf(null)
        override fun observeConversationTitle(conversationId: String): Flow<String?> =
            kotlinx.coroutines.flow.flowOf(null)
        override fun observeActiveSelfSubscriptions():
            Flow<List<dev.bipinnatus.messaging.core.domain.SelfSubscription>> =
            kotlinx.coroutines.flow.flowOf(emptyList())
        override suspend fun getOrCreateConversation(recipients: List<String>): String = "c"
        override suspend fun archiveConversation(conversationId: String) = Unit
        override suspend fun unarchiveConversation(conversationId: String) = Unit
        override suspend fun deleteConversations(conversations: List<ConversationDeletion>) = Unit
        override suspend fun markConversationRead(conversationId: String) = Unit
        // S13② 接口新成员(本 fake 不触达)。
        override suspend fun markAllMessagesSeen() = Unit
        override suspend fun markConversationMessagesSeen(conversationId: String) = Unit
        override suspend fun setConversationFocus(conversationId: String) = Unit
        override suspend fun unsetConversationFocus() = Unit
        // S7a P3/P4 补接口新成员(不参与本测试)。
        override fun observeConversationParticipants(conversationId: String):
            kotlinx.coroutines.flow.Flow<List<dev.bipinnatus.messaging.core.domain.Participant>> =
            kotlinx.coroutines.flow.flowOf(emptyList())
        override fun observeConversationSelfParticipants(conversationId: String):
            kotlinx.coroutines.flow.Flow<List<dev.bipinnatus.messaging.core.domain.Participant>> =
            kotlinx.coroutines.flow.flowOf(emptyList())
        override fun observeBlockedParticipants():
            kotlinx.coroutines.flow.Flow<List<dev.bipinnatus.messaging.core.domain.Participant>> =
            kotlinx.coroutines.flow.flowOf(emptyList())
        override fun observeConversationOptions(conversationId: String):
            kotlinx.coroutines.flow.Flow<dev.bipinnatus.messaging.core.domain.ConversationOptions?> =
            kotlinx.coroutines.flow.flowOf(null)
        override suspend fun setDestinationBlocked(
            destination: String,
            blocked: Boolean,
            conversationId: String?,
        ) = Unit
    }

    @Test
    fun rendersRows_pickPassesId_newConversationGatedByFlag() {
        val repos = FakeRepos()
        repos.items.value = listOf(
            ConversationListItem(id = "7", name = "Alice", snippetText = "hi", timestamp = 100L),
            ConversationListItem(id = "8", name = null, snippetText = null, timestamp = 200L),
        )
        val picked = mutableListOf<String>()
        var newClicked = false
        composeRule.setContent {
            // S14/T14.2:VM 手工 factory 随入图删除,测试直调构造器(settings smoke 同款)。
            val vm = ConversationPickerViewModel(repos)
            ConversationPickerScreen(
                viewModel = vm,
                title = "选择会话",
                allowNewConversation = true,
                onPick = { picked += it },
                onNewConversation = { newClicked = true },
                onBack = {},
            )
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("新会话").performClick()
        assertEquals(true, newClicked)
        composeRule.onNodeWithText("Alice").performClick()
        assertEquals(listOf("7"), picked)
    }

    @Test
    fun withoutNewConversationFlag_entryHidden() {
        val repos = FakeRepos()
        composeRule.setContent {
            // S14/T14.2:VM 手工 factory 随入图删除,测试直调构造器(settings smoke 同款)。
            val vm = ConversationPickerViewModel(repos)
            ConversationPickerScreen(
                viewModel = vm,
                title = "选择会话",
                allowNewConversation = false,
                onPick = {},
                onBack = {},
            )
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("新会话").assertDoesNotExist()
    }
}
