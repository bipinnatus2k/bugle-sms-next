package dev.bipinnatus.messaging.feature.conversation

import app.cash.turbine.test
import dev.bipinnatus.messaging.core.domain.ArchiveMode
import dev.bipinnatus.messaging.core.domain.Conversation
import dev.bipinnatus.messaging.core.domain.ConversationDeletion
import dev.bipinnatus.messaging.core.domain.ConversationListItem
import dev.bipinnatus.messaging.core.domain.Message
import dev.bipinnatus.messaging.core.domain.ConversationRepository
import dev.bipinnatus.messaging.core.domain.Draft
import dev.bipinnatus.messaging.core.domain.LegacyConversationOperations
import dev.bipinnatus.messaging.core.domain.LegacyMessagingOperations
import dev.bipinnatus.messaging.core.domain.MessageRepository
import dev.bipinnatus.messaging.core.domain.OutgoingMessage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * U2 会话页 VM 测试(fake 仓库;委托断言只看参数,事务语义由委托缝的 legacy 锚点保证)。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ConversationViewModelTest {

    private class FakeConversationRepository : ConversationRepository {
        val drafts = MutableSharedFlow<Draft?>(replay = 1, onBufferOverflow = kotlinx.coroutines.channels.BufferOverflow.DROP_OLDEST)
        val readCalls = mutableListOf<String>()
        val focused = mutableListOf<String>()
        val archived = mutableListOf<Pair<String, Boolean>>()
        val deleted = mutableListOf<ConversationDeletion>()

        override fun observeDraft(conversationId: String) = drafts
        val titleFlow = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)
        val selfSubsFlow = kotlinx.coroutines.flow.MutableStateFlow<
            List<dev.bipinnatus.messaging.core.domain.SelfSubscription>>(emptyList())
        val messagesFlow = kotlinx.coroutines.flow.MutableStateFlow<List<Message>>(emptyList())
        override fun observeConversationTitle(conversationId: String): Flow<String?> = titleFlow
        override fun observeActiveSelfSubscriptions():
            Flow<List<dev.bipinnatus.messaging.core.domain.SelfSubscription>> = selfSubsFlow
        override suspend fun markConversationRead(conversationId: String) { readCalls += conversationId }
    override suspend fun setConversationFocus(conversationId: String) { focused += conversationId }
    override suspend fun unsetConversationFocus() = Unit
        override suspend fun archiveConversation(conversationId: String) { archived += conversationId to true }
        override suspend fun unarchiveConversation(conversationId: String) { archived += conversationId to false }
        override suspend fun deleteConversations(conversations: List<ConversationDeletion>) { deleted += conversations }
        override suspend fun getOrCreateConversation(recipients: List<String>): String = "conv-created"
        override fun observeConversations(archiveMode: ArchiveMode): kotlinx.coroutines.flow.Flow<List<Conversation>> = flowOf(emptyList())
        override fun observeMessages(conversationId: String): kotlinx.coroutines.flow.Flow<List<Message>> = messagesFlow
        override fun observeConversationListItems(archiveMode: ArchiveMode): kotlinx.coroutines.flow.Flow<List<ConversationListItem>> = flowOf(emptyList())
        // S7a P3/P4 补接口新成员(不参与本测试)。
        override fun observeConversationParticipants(conversationId: String):
            kotlinx.coroutines.flow.Flow<List<dev.bipinnatus.messaging.core.domain.Participant>> = flowOf(emptyList())
        override fun observeBlockedParticipants():
            kotlinx.coroutines.flow.Flow<List<dev.bipinnatus.messaging.core.domain.Participant>> = flowOf(emptyList())
        override fun observeConversationOptions(conversationId: String):
            kotlinx.coroutines.flow.Flow<dev.bipinnatus.messaging.core.domain.ConversationOptions?> = flowOf(null)
        override suspend fun setDestinationBlocked(
            destination: String,
            blocked: Boolean,
            conversationId: String?,
        ) = Unit
    }

    private class FakeMessageRepository : MessageRepository {
        val sent = mutableListOf<OutgoingMessage>()
        val savedDrafts = mutableListOf<Pair<String, String>>()
        override suspend fun sendMessage(message: OutgoingMessage) { sent += message }
        override suspend fun saveDraft(conversationId: String, text: String) { savedDrafts += conversationId to text }
    }

    private val convRepo = FakeConversationRepository()
    private val msgRepo = FakeMessageRepository()
    private val dispatcher = StandardTestDispatcher()

    @Before
    fun setUp() { Dispatchers.setMain(dispatcher) }

    @After
    fun tearDown() { Dispatchers.resetMain() }

    private fun viewModel(conversationId: String = "conv-1") =
        ConversationViewModel(convRepo, msgRepo, conversationId)

    @Test
    fun send_sendsBodyToConversation_andClearsDraftText() = runTest(dispatcher) {
        val vm = viewModel()
        vm.onDraftTextChange("hello")
        vm.send()
        runCurrent()
        assertEquals(listOf("hello"), msgRepo.sent.map { it.body })
        assertEquals("conv-1", msgRepo.sent.single().conversationId)
        assertEquals("", vm.draftText.value)
    }

    @Test
    fun send_blankText_isIgnored() = runTest(dispatcher) {
        val vm = viewModel()
        vm.onDraftTextChange("   ")
        vm.send()
        runCurrent()
        assertTrue(msgRepo.sent.isEmpty())
    }

    @Test
    fun draftFlow_fillsText_untilUserEdits() = runTest(dispatcher) {
        val vm = viewModel()
        vm.draftText.test {
            assertEquals("", awaitItem())
            convRepo.drafts.emit(Draft(conversationId = "conv-1", messageId = null, text = "saved"))
            assertEquals("saved", awaitItem())
            vm.onDraftTextChange("typed")
            assertEquals("typed", awaitItem())
            convRepo.drafts.emit(Draft(conversationId = "conv-1", messageId = null, text = "stale"))
            advanceUntilIdle()
            // 用户已编辑,DB 流不再覆盖输入。
            assertEquals("typed", vm.draftText.value)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun persistDraft_writesCurrentText() = runTest(dispatcher) {
        val vm = viewModel()
        vm.onDraftTextChange("bye")
        vm.persistDraft()
        runCurrent()
        assertEquals(listOf("conv-1" to "bye"), msgRepo.savedDrafts)
    }

    @Test
    fun markRead_initMarksOnce_thenExplicitCallAddsSecond() = runTest(dispatcher) {
        // U2 评审后语义:init(聚焦)即自动已读一次;显式 onResumedUi/markRead 再标一次。
        val vm = viewModel()
        runCurrent()
        assertEquals("after init", listOf("conv-1"), convRepo.readCalls)
        vm.markRead()
        runCurrent()
        assertEquals(listOf("conv-1", "conv-1"), convRepo.readCalls)
    }

    @Test
    fun messages_preserveRepositoryDescOrder_noDoubleReversal() = runTest(dispatcher) {
        // B1 修复回归锁:VM 不得再翻转(reverseLayout 列表需要 index 0 = 最新)。
        val newest = Message(
            id = "30", conversationId = "conv-1", senderParticipantId = null, selfId = null,
            state = dev.bipinnatus.messaging.core.domain.MessageState.INCOMING_COMPLETE,
            protocol = dev.bipinnatus.messaging.core.domain.Protocol.SMS,
            text = "new", sentTimestamp = 300, receivedTimestamp = 300,
        )
        val oldest = Message(
            id = "10", conversationId = "conv-1", senderParticipantId = null, selfId = null,
            state = dev.bipinnatus.messaging.core.domain.MessageState.INCOMING_COMPLETE,
            protocol = dev.bipinnatus.messaging.core.domain.Protocol.SMS,
            text = "old", sentTimestamp = 100, receivedTimestamp = 100,
        )
        convRepo.messagesFlow.value = listOf(newest, oldest)
        val vm = viewModel()
        vm.messages.test {
            assertEquals("stateIn 初值", emptyList<Message>(), awaitItem())
            assertEquals("上游当前值保持 DESC,不再翻转", listOf(newest, oldest), awaitItem())
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun selfSubscriptions_followRepositoryFlow() = runTest(dispatcher) {
        val vm = viewModel()
        vm.selfSubscriptions.test {
            assertEquals(
                emptyList<dev.bipinnatus.messaging.core.domain.SelfSubscription>(),
                awaitItem(),
            )
            convRepo.selfSubsFlow.value = listOf(
                dev.bipinnatus.messaging.core.domain.SelfSubscription(1, "卡一"),
                dev.bipinnatus.messaging.core.domain.SelfSubscription(2, null),
            )
            assertEquals(2, awaitItem().size)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun init_setsConversationFocus() = runTest(dispatcher) {
        viewModel()
        runCurrent()
        assertTrue("focused=" + convRepo.focused + " read=" + convRepo.readCalls, convRepo.focused.contains("conv-1"))
    }

    @Test
    fun title_fallsBackToConversationId_thenFollowsRepository() = runTest(dispatcher) {
        val vm = viewModel()
        assertEquals("初始未加载回退裸 id", "conv-1", vm.title.value)
        vm.title.test {
            assertEquals("conv-1", awaitItem())
            convRepo.titleFlow.value = "Alice, Bob"
            assertEquals("Alice, Bob", awaitItem())
            convRepo.titleFlow.value = null
            assertEquals("清空后仍回退", "conv-1", awaitItem())
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun send_withoutSelection_usesSystemDefaultSubId() = runTest(dispatcher) {
        val vm = viewModel()
        vm.onDraftTextChange("hi")
        vm.send()
        runCurrent()
        assertEquals(-1, msgRepo.sent.single().subId)
    }

    @Test
    fun send_withSelectedSub_passesSelectedSubId() = runTest(dispatcher) {
        val vm = viewModel()
        vm.selectSubId(5)
        vm.onDraftTextChange("hi")
        vm.send()
        runCurrent()
        assertEquals(5, msgRepo.sent.single().subId)
    }

    @Test
    fun selectSubId_togglingBackToNull_restoresAuto() = runTest(dispatcher) {
        val vm = viewModel()
        vm.selectSubId(2)
        vm.selectSubId(null)
        vm.onDraftTextChange("hi")
        vm.send()
        runCurrent()
        assertEquals(-1, msgRepo.sent.single().subId)
    }
}
