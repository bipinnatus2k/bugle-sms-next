package dev.bipinnatus.messaging.feature.contactpicker

import androidx.paging.PagingData
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.hasText
import dev.bipinnatus.messaging.core.domain.ContactEntry
import dev.bipinnatus.messaging.core.domain.ContactRepository
import dev.bipinnatus.messaging.core.domain.ConversationRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** 冒烟:选人屏在 Robolectric + Compose 下可渲染、可选人、可确认(触发创建回调)。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ContactPickerScreenSmokeTest {

    @get:Rule
    val composeRule = createComposeRule()

    private class FakeContacts : ContactRepository {
        override suspend fun frequentContacts(): List<ContactEntry> = listOf(
            ContactEntry(1, "lk-1", "Alice", "+8610001", null),
        )

        // S10/T10.3 补接口新成员(联系人分页读面;fake 全量单页)。
        override fun allContactsPaged(): kotlinx.coroutines.flow.Flow<PagingData<ContactEntry>> =
            staticPagedFlow(
                listOf(
                    ContactEntry(1, "lk-1", "Alice", "+8610001", null),
                    ContactEntry(2, "lk-2", "Bob", "+8610002", null),
                ),
            )

        override fun searchContactsPaged(query: String): kotlinx.coroutines.flow.Flow<PagingData<ContactEntry>> =
            staticPagedFlow(emptyList())
        override fun isPossibleDestination(raw: String): Boolean = raw.startsWith("+")
        override fun recipientLimit(): Int = 20
    }

    private class FakeConversations : ConversationRepository {
        val created = mutableListOf<List<String>>()
        override suspend fun getOrCreateConversation(recipients: List<String>): String {
            created += recipients
            return "conv-smoke"
        }

        override fun observeConversations(archiveMode: dev.bipinnatus.messaging.core.domain.ArchiveMode):
            Flow<List<dev.bipinnatus.messaging.core.domain.Conversation>> = flowOf(emptyList())
        override fun observeConversationListItems(archiveMode: dev.bipinnatus.messaging.core.domain.ArchiveMode):
            Flow<List<dev.bipinnatus.messaging.core.domain.ConversationListItem>> = flowOf(emptyList())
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
            Flow<List<dev.bipinnatus.messaging.core.domain.Message>> = flowOf(emptyList())
        override fun observeDraft(conversationId: String):
            Flow<dev.bipinnatus.messaging.core.domain.Draft?> = flowOf(null)
        override fun observeConversationTitle(conversationId: String): Flow<String?> = flowOf(null)
        override fun observeActiveSelfSubscriptions():
            Flow<List<dev.bipinnatus.messaging.core.domain.SelfSubscription>> = flowOf(emptyList())
        override suspend fun archiveConversation(conversationId: String) = Unit
        override suspend fun unarchiveConversation(conversationId: String) = Unit
        override suspend fun deleteConversations(conversations: List<dev.bipinnatus.messaging.core.domain.ConversationDeletion>) = Unit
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
    fun screenRendersLists_pickAndCreateFlow() {
        val contacts = FakeContacts()
        val conversations = FakeConversations()
        var createdId: String? = null
        composeRule.setContent {
            // S14/T14.2:VM 手工 factory 随入图删除,测试直调构造器(settings smoke 同款)。
            val vm = ContactPickerViewModel(contacts, conversations)
            ContactPickerScreen(
                viewModel = vm,
                onConversationCreated = { createdId = it },
                onBack = {},
            )
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Frequent contacts").assertExists()
        // "Alice" 在常联系/全部两区各一行(节点重复);点选仅存在于全部区的 Bob。
        composeRule.onNode(androidx.compose.ui.test.hasScrollAction())
            .performScrollToNode(androidx.compose.ui.test.hasText("Bob"))
        composeRule.onNodeWithText("Bob").performClick()
        composeRule.waitForIdle()
        // 确认按钮可点 → 创建回调带回 id。
        composeRule.onNodeWithText("Start conversation").performClick()
        composeRule.waitForIdle()
        assertEquals("conv-smoke", createdId)
        assertEquals(listOf(listOf("+8610002")), conversations.created)
    }

    @Test
    fun allContactsSection_rendersBelowFrequent() {
        composeRule.setContent {
            // S14/T14.2:VM 手工 factory 随入图删除,测试直调构造器(settings smoke 同款)。
            val vm = ContactPickerViewModel(FakeContacts(), FakeConversations())
            ContactPickerScreen(viewModel = vm, onConversationCreated = {}, onBack = {})
        }
        composeRule.waitForIdle()
        composeRule.onNode(androidx.compose.ui.test.hasScrollAction())
            .performScrollToNode(androidx.compose.ui.test.hasText("Bob"))
        composeRule.onNodeWithText("Bob").assertExists()
    }
}
