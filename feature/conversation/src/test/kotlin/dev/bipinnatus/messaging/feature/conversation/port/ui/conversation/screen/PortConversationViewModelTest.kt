package dev.bipinnatus.messaging.feature.conversation.port.ui.conversation.screen

import androidx.paging.PagingData
import dev.bipinnatus.messaging.core.domain.ArchiveMode
import dev.bipinnatus.messaging.core.domain.Conversation
import dev.bipinnatus.messaging.core.domain.ConversationDeletion
import dev.bipinnatus.messaging.core.domain.ConversationListItem
import dev.bipinnatus.messaging.core.domain.ConversationOptions
import dev.bipinnatus.messaging.core.domain.ConversationRepository
import dev.bipinnatus.messaging.core.domain.DefaultSmsAppGate
import dev.bipinnatus.messaging.core.domain.Draft
import dev.bipinnatus.messaging.core.domain.Message
import dev.bipinnatus.messaging.core.domain.MessageRepository
import dev.bipinnatus.messaging.core.domain.MessageStreamOrder
import dev.bipinnatus.messaging.core.domain.OutgoingMessage
import dev.bipinnatus.messaging.core.domain.Part
import dev.bipinnatus.messaging.core.domain.Participant
import dev.bipinnatus.messaging.core.domain.SelfSubscription
import dev.bipinnatus.messaging.feature.conversation.port.data.conversation.model.ArchivedConversation
import dev.bipinnatus.messaging.feature.conversation.port.data.conversation.model.ConversationId
import dev.bipinnatus.messaging.feature.conversation.port.data.conversation.model.MessageId
import dev.bipinnatus.messaging.feature.conversation.port.ui.conversation.messages.delegate.ConversationMessageSelectionDelegate
import dev.bipinnatus.messaging.feature.conversation.port.ui.conversation.messages.delegate.ConversationMessagesDelegate
import dev.bipinnatus.messaging.feature.conversation.port.ui.conversation.messages.model.message.ConversationMessagesUiState
import dev.bipinnatus.messaging.feature.conversation.port.ui.conversation.metadata.delegate.ConversationMetadataDelegate
import dev.bipinnatus.messaging.feature.conversation.port.ui.conversation.metadata.model.ConversationMetadataUiState
import dev.bipinnatus.messaging.feature.conversation.port.ui.conversation.screen.model.ConversationMessageAction
import dev.bipinnatus.messaging.feature.conversation.port.ui.conversation.screen.model.ConversationMessageSelectionUiState
import dev.bipinnatus.messaging.feature.conversation.port.ui.conversation.screen.model.ConversationScreenEffect
import dev.bipinnatus.messaging.feature.conversation.port.ui.conversation.screen.model.ConversationScreenNavEvent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * 移植壳 lean VM 的底栏面测试(纯 JVM;三处上游委托用 fake 接口,不碰 Android/Hilt)。
 *
 * 锁的行为:草稿回流(未编辑时)、发送清空 + 存库调用、附件即选即入框/移除、
 * 发送门(非默认短信应用不发)。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class PortConversationViewModelTest {

    private val dispatcher = StandardTestDispatcher()
    private val conversations = FakeConversationRepository()
    private val messages = FakeMessageRepository()

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `draft load fills composer before user edits`() = runTest(dispatcher) {
        conversations.draft.value = Draft(
            conversationId = CONVERSATION_ID,
            messageId = "42",
            text = "hello",
            attachments = listOf(
                Part(
                    id = "7",
                    messageId = "42",
                    contentType = "image/png",
                    uri = "content://parts/7",
                ),
            ),
        )

        val viewModel = createViewModel()
        backgroundScope.launch(dispatcher) { viewModel.composer.collect {} }
        advanceUntilIdle()

        assertEquals("hello", viewModel.composer.value.text)
        assertEquals(
            listOf("content://parts/7" to "image/png"),
            viewModel.composer.value.attachments.map { it.uri to it.contentType },
        )
    }

    @Test
    fun `send clears draft and persists empty draft`() = runTest(dispatcher) {
        val viewModel = createViewModel()
        backgroundScope.launch(dispatcher) { viewModel.composer.collect {} }
        advanceUntilIdle()

        viewModel.onDraftTextChange("hi there")
        viewModel.onSendClick()
        advanceUntilIdle()

        assertEquals(1, messages.sent.size)
        assertEquals("hi there", messages.sent.single().body)
        assertEquals("", viewModel.composer.value.text)
        assertTrue(viewModel.composer.value.attachments.isEmpty())
        assertEquals(listOf(CONVERSATION_ID to ""), messages.savedDrafts)
    }

    @Test
    fun `attachments add and remove flow into composer`() = runTest(dispatcher) {
        val viewModel = createViewModel()
        backgroundScope.launch(dispatcher) { viewModel.composer.collect {} }
        advanceUntilIdle()

        viewModel.onAttachmentAdded(uri = "content://a", contentType = "image/jpeg")
        advanceUntilIdle()
        assertEquals(
            listOf("content://a" to "image/jpeg"),
            viewModel.composer.value.attachments.map { it.uri to it.contentType },
        )

        viewModel.onRemoveAttachment(uri = "content://a")
        advanceUntilIdle()
        assertTrue(viewModel.composer.value.attachments.isEmpty())
    }

    @Test
    fun `send is blocked when not default sms app`() = runTest(dispatcher) {
        val viewModel = createViewModel(defaultSmsApp = false)
        backgroundScope.launch(dispatcher) { viewModel.composer.collect {} }
        advanceUntilIdle()

        viewModel.onDraftTextChange("blocked")
        viewModel.onSendClick()
        advanceUntilIdle()

        assertTrue(messages.sent.isEmpty())
        assertEquals("blocked", viewModel.composer.value.text)
    }

    @Test
    fun `message long click shows up in scaffold selection state`() = runTest(dispatcher) {
        val selection = FakeSelectionDelegate()
        val viewModel = PortConversationViewModel(
            messagesDelegate = FakeMessagesDelegate(),
            metadataDelegate = FakeMetadataDelegate(),
            selectionDelegate = selection,
            conversations = conversations,
            messages = messages,
            defaultSmsAppGate = DefaultSmsAppGate { true },
            conversationId = CONVERSATION_ID,
            focusMessageId = null,
            initialText = null,
        )
        backgroundScope.launch(dispatcher) { viewModel.scaffoldUiState.collect {} }
        advanceUntilIdle()

        assertFalse(viewModel.scaffoldUiState.value.selection.isSelectionMode)

        viewModel.onMessageLongClick(MessageId("message-1"))
        advanceUntilIdle()

        assertTrue(
            "选择态必须进入 scaffold(壳据此切顶栏)",
            viewModel.scaffoldUiState.value.selection.isSelectionMode,
        )
    }

    private fun createViewModel(defaultSmsApp: Boolean = true): PortConversationViewModel {
        return PortConversationViewModel(
            messagesDelegate = FakeMessagesDelegate(),
            metadataDelegate = FakeMetadataDelegate(),
            selectionDelegate = FakeSelectionDelegate(),
            conversations = conversations,
            messages = messages,
            defaultSmsAppGate = DefaultSmsAppGate { defaultSmsApp },
            conversationId = CONVERSATION_ID,
            focusMessageId = null,
            initialText = null,
        )
    }

    private class FakeConversationRepository : ConversationRepository {
        val draft = MutableStateFlow<Draft?>(null)

        override fun observeDraft(conversationId: String): Flow<Draft?> = draft

        override fun observeActiveSelfSubscriptions(): Flow<List<SelfSubscription>> =
            flowOf(emptyList())

        override suspend fun markConversationRead(conversationId: String) = Unit

        override fun observeConversations(archiveMode: ArchiveMode): Flow<List<Conversation>> = throw UnsupportedOperationException("not used")

        override fun observeMessages(conversationId: String): Flow<List<Message>> = throw UnsupportedOperationException("not used")

        override fun observeMessagesPaged(conversationId: String): Flow<PagingData<Message>> = throw UnsupportedOperationException("not used")

        override suspend fun readMessageStreamOrder(conversationId: String): List<MessageStreamOrder> = throw UnsupportedOperationException("not used")

        override fun observeConversationListItems(
            archiveMode: ArchiveMode,
        ): Flow<List<ConversationListItem>> = throw UnsupportedOperationException("not used")

        override fun observeConversationListItemsPaged(
            archiveMode: ArchiveMode,
        ): Flow<PagingData<ConversationListItem>> = throw UnsupportedOperationException("not used")

        override suspend fun archiveConversation(conversationId: String) = throw UnsupportedOperationException("not used")

        override suspend fun unarchiveConversation(conversationId: String) = throw UnsupportedOperationException("not used")

        override suspend fun deleteConversations(conversations: List<ConversationDeletion>) = throw UnsupportedOperationException("not used")

        override suspend fun markAllMessagesSeen() = throw UnsupportedOperationException("not used")

        override suspend fun markConversationMessagesSeen(conversationId: String) = throw UnsupportedOperationException("not used")

        override suspend fun setConversationFocus(conversationId: String) = throw UnsupportedOperationException("not used")

        override suspend fun unsetConversationFocus() = throw UnsupportedOperationException("not used")

        override fun observeConversationTitle(conversationId: String): Flow<String?> = throw UnsupportedOperationException("not used")

        override suspend fun getOrCreateConversation(recipients: List<String>): String = throw UnsupportedOperationException("not used")

        override fun observeConversationParticipants(
            conversationId: String,
        ): Flow<List<Participant>> = throw UnsupportedOperationException("not used")

        override fun observeConversationSelfParticipants(
            conversationId: String,
        ): Flow<List<Participant>> = throw UnsupportedOperationException("not used")

        override fun observeBlockedParticipants(): Flow<List<Participant>> = throw UnsupportedOperationException("not used")

        override fun observeConversationOptions(
            conversationId: String,
        ): Flow<ConversationOptions?> = throw UnsupportedOperationException("not used")

        override suspend fun setDestinationBlocked(
            destination: String,
            blocked: Boolean,
            conversationId: String?,
        ) = throw UnsupportedOperationException("not used")
    }

    private class FakeMessageRepository : MessageRepository {
        val sent = mutableListOf<OutgoingMessage>()
        val savedDrafts = mutableListOf<Pair<String, String>>()

        override suspend fun sendMessage(message: OutgoingMessage) {
            sent += message
        }

        override suspend fun saveDraft(conversationId: String, text: String) {
            savedDrafts += conversationId to text
        }

        override suspend fun sendMessageToRecipients(
            recipientsJoined: String,
            body: String,
            subject: String?,
            subId: Int,
        ) = throw UnsupportedOperationException("not used")

        override suspend fun deleteMessage(messageId: String) = throw UnsupportedOperationException("not used")

        override suspend fun resendMessage(messageId: String) = throw UnsupportedOperationException("not used")

        override suspend fun redownloadMms(messageId: String) = throw UnsupportedOperationException("not used")
    }

    private class FakeMessagesDelegate : ConversationMessagesDelegate {
        override val state: StateFlow<ConversationMessagesUiState> =
            MutableStateFlow(ConversationMessagesUiState.Loading)

        override fun bind(scope: CoroutineScope, conversationIdFlow: StateFlow<ConversationId?>) = Unit

        override fun refresh() = Unit

        override fun loadOlderMessages() = Unit

        override fun loadNewerMessages() = Unit

        override fun loadNewestMessages() = Unit

        override fun loadMessage(messageId: MessageId) = Unit

        override fun startAtMessage(conversationId: ConversationId, messageId: MessageId) = Unit

        override fun highlightMessage(messageId: MessageId) = Unit

        override fun clearMessageHighlight(messageId: MessageId) = Unit
    }

    private class FakeMetadataDelegate : ConversationMetadataDelegate {
        override val state: StateFlow<ConversationMetadataUiState> =
            MutableStateFlow(ConversationMetadataUiState.Loading)

        override val effects: Flow<ConversationScreenEffect> = emptyFlow()

        override val navigationEvents: Flow<ConversationScreenNavEvent> = emptyFlow()

        override val archivedConversations: Flow<ArchivedConversation> = emptyFlow()

        override val unarchivedConversationIds: Flow<ConversationId> = emptyFlow()

        override val isDeleteConversationConfirmationVisible: StateFlow<Boolean> =
            MutableStateFlow(false)

        override fun bind(scope: CoroutineScope, conversationIdFlow: StateFlow<ConversationId?>) = Unit

        override fun onArchiveConversationClick() = Unit

        override fun onUnarchiveConversationClick() = Unit

        override fun onUndoArchiveClick(archivedConversation: ArchivedConversation) = Unit

        override fun onUndoUnarchiveClick(conversationId: ConversationId) = Unit

        override fun onUnblockConversationClick() = Unit

        override fun onAddContactClick() = Unit

        override fun onDeleteConversationClick() = Unit

        override fun confirmDeleteConversation() = Unit

        override fun dismissDeleteConversationConfirmation() = Unit
    }

    private class FakeSelectionDelegate : ConversationMessageSelectionDelegate {
        private val mutableState = MutableStateFlow(ConversationMessageSelectionUiState())

        override val state: StateFlow<ConversationMessageSelectionUiState> = mutableState

        override val effects: Flow<ConversationScreenEffect> = emptyFlow()

        override val navigationEvents: Flow<ConversationScreenNavEvent> = emptyFlow()

        override fun bind(scope: CoroutineScope, conversationIdFlow: StateFlow<ConversationId?>) = Unit

        override fun onDefaultSmsRoleRequestResult(resultCode: Int): Boolean = false

        override fun onMessageClick(messageId: MessageId) = Unit

        override fun onMessageDownloadClick(messageId: MessageId) = Unit

        override fun onMessageLongClick(messageId: MessageId) {
            mutableState.value = ConversationMessageSelectionUiState(
                selectedMessageIds = kotlinx.collections.immutable.persistentSetOf(messageId),
            )
        }

        override fun onMessageResendClick(messageId: MessageId) = Unit

        override fun onMessageActionClick(
            messageId: MessageId,
            action: ConversationMessageAction,
        ) = Unit

        override fun onMessageSelectionActionClick(action: ConversationMessageAction) = Unit

        override fun onCopyTextClick(text: String) = Unit

        override fun dismissDeleteMessageConfirmation() = Unit

        override fun dismissMessageSelection() = Unit

        override fun confirmDeleteSelectedMessages() = Unit
    }

    private companion object {
        const val CONVERSATION_ID = "123"
    }
}
