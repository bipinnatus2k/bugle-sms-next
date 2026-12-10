package dev.bipinnatus.messaging.feature.conversation.port.ui.conversation.messages.delegate

import android.content.ClipboardManager
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import dev.bipinnatus.messaging.feature.conversation.port.data.conversation.model.ConversationId
import dev.bipinnatus.messaging.feature.conversation.port.data.conversation.model.MessageId
import dev.bipinnatus.messaging.feature.conversation.port.data.conversation.model.ParticipantId
import dev.bipinnatus.messaging.feature.conversation.port.data.conversation.model.message.ConversationMessageDetailsResult
import dev.bipinnatus.messaging.feature.conversation.port.data.conversation.model.message.ConversationMessagePosition
import dev.bipinnatus.messaging.feature.conversation.port.data.conversation.model.message.ConversationMessagesWindow
import dev.bipinnatus.messaging.feature.conversation.port.data.conversation.model.message.ConversationMessagesWindowRequest
import dev.bipinnatus.messaging.feature.conversation.port.data.conversation.model.metadata.ConversationMetadata
import dev.bipinnatus.messaging.feature.conversation.port.data.conversation.model.send.ConversationSendData
import dev.bipinnatus.messaging.feature.conversation.port.data.conversation.repository.ConversationsRepository
import dev.bipinnatus.messaging.feature.conversation.port.data.media.model.AttachmentToSave
import dev.bipinnatus.messaging.feature.conversation.port.data.media.model.PhotoPickerDraftAttachmentResult
import dev.bipinnatus.messaging.feature.conversation.port.data.media.model.SaveAttachmentsResult
import dev.bipinnatus.messaging.feature.conversation.port.data.media.repository.ConversationAttachmentsRepository
import dev.bipinnatus.messaging.feature.conversation.port.data.conversation.model.draft.ConversationDraftAttachment
import dev.bipinnatus.messaging.feature.conversation.port.datamodel.data.ConversationMessageData
import dev.bipinnatus.messaging.feature.conversation.port.domain.conversation.usecase.action.CheckConversationActionRequirements
import dev.bipinnatus.messaging.feature.conversation.port.domain.conversation.usecase.action.ConversationActionRequirementsResult
import dev.bipinnatus.messaging.feature.conversation.port.ui.conversation.messages.model.message.ConversationMessagesUiState
import dev.bipinnatus.messaging.feature.conversation.port.ui.conversation.preview.previewIncomingMessage
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * 选择态委托的回归测试(用户真机反馈「点击 Select message 无反应」):
 * 长按/菜单选消息必须进入选择模式,tap 在模式内必须切换掉。
 *
 * Robolectric:委托构造注入 `ClipboardManager`(系统服务)。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ConversationMessageSelectionDelegateTest {

    @Test
    fun `long click enters selection mode and click toggles it off`() = runTest {
        val messages = FakeMessagesDelegate()
        val delegate = ConversationMessageSelectionDelegateImpl(
            checkConversationActionRequirements = CheckConversationActionRequirements {
                ConversationActionRequirementsResult.Ready
            },
            clipboardManager = ApplicationProvider.getApplicationContext<Context>()
                .getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager,
            conversationAttachmentsRepository = FakeAttachmentsRepository(),
            conversationMessagesDelegate = messages,
            conversationsRepository = FakeConversationsRepository(),
            defaultDispatcher = UnconfinedTestDispatcher(testScheduler),
        )

        delegate.bind(
            scope = CoroutineScope(UnconfinedTestDispatcher(testScheduler)),
            conversationIdFlow = MutableStateFlow(ConversationId(CONVERSATION_ID)),
        )

        val messageId = messages.presentMessage.messageId

        delegate.onMessageLongClick(messageId)
        assertTrue("长按必须进入选择模式", delegate.state.value.isSelectionMode)
        assertEquals(1, delegate.state.value.selectedMessageCount)

        delegate.onMessageClick(messageId)
        assertFalse("选择态内 tap 必须切掉选择", delegate.state.value.isSelectionMode)

        delegate.onMessageLongClick(messageId)
        assertTrue(delegate.state.value.isSelectionMode)
        delegate.dismissMessageSelection()
        assertFalse(delegate.state.value.isSelectionMode)
    }

    private class FakeMessagesDelegate : ConversationMessagesDelegate {
        private val message = previewIncomingMessage(messageId = MessageId(MESSAGE_ID))

        val presentMessage get() = message

        override val state: StateFlow<ConversationMessagesUiState> =
            MutableStateFlow(
                ConversationMessagesUiState.Present(messages = persistentListOf(message)),
            )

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

    private class FakeAttachmentsRepository : ConversationAttachmentsRepository {
        override fun createDraftAttachmentsFromPhotoPicker(
            contentUris: List<String>,
        ): Flow<PhotoPickerDraftAttachmentResult> = emptyFlow()

        override fun createDraftAttachmentsFromContacts(
            contactUris: List<String>,
        ): Flow<List<ConversationDraftAttachment>> = flowOf(emptyList())

        override fun deleteTemporaryAttachment(contentUri: String): Flow<Unit> = flowOf(Unit)

        override fun saveAttachmentsToMediaStore(
            attachments: List<AttachmentToSave>,
        ): Flow<SaveAttachmentsResult> = flowOf(
            SaveAttachmentsResult(imageCount = 0, videoCount = 0, otherCount = 0, failCount = 0),
        )
    }

    private class FakeConversationsRepository : ConversationsRepository {
        override fun getConversationMetadata(
            conversationId: ConversationId,
        ): Flow<ConversationMetadata?> = emptyFlow()

        override suspend fun getConversationMetadataSnapshot(
            conversationId: ConversationId,
        ): ConversationMetadata? = null

        override fun getConversationMessages(
            conversationId: ConversationId,
            windows: Flow<ConversationMessagesWindowRequest>,
        ): Flow<ConversationMessagesWindow> = emptyFlow()

        override suspend fun getConversationSendData(
            conversationId: ConversationId,
            requestedSelfParticipantId: ParticipantId?,
        ): ConversationSendData? = null

        override suspend fun getConversationMessage(
            conversationId: ConversationId,
            messageId: MessageId,
        ): ConversationMessageData? = null

        override suspend fun getMessagePosition(
            conversationId: ConversationId,
            messageId: MessageId,
        ): ConversationMessagePosition? = null

        override fun deleteMessages(messageIds: Collection<MessageId>) = Unit

        override fun downloadMessage(messageId: MessageId) = Unit

        override suspend fun getMessageDetails(
            conversationId: ConversationId,
            messageId: MessageId,
        ): ConversationMessageDetailsResult? = null

        override fun resendMessage(messageId: MessageId) = Unit

        override suspend fun archiveConversation(conversationId: ConversationId) = Unit

        override suspend fun unarchiveConversation(conversationId: ConversationId) = Unit

        override suspend fun isConversationPinned(conversationId: ConversationId): Boolean = false

        override suspend fun pinConversation(conversationId: ConversationId) = Unit

        override suspend fun unpinConversation(conversationId: ConversationId) = Unit

        override suspend fun markConversationRead(conversationId: ConversationId) = Unit

        override suspend fun markConversationUnread(conversationId: ConversationId) = Unit

        override fun deleteConversation(
            conversationId: ConversationId,
            cutoffTimestamp: Long,
        ) = Unit

        override fun deleteConversations(
            cutoffTimestampsByConversationId: Map<ConversationId, Long>,
        ) = Unit

        override suspend fun setConversationSelfId(
            conversationId: ConversationId,
            selfId: ParticipantId,
        ) = Unit
    }

    private companion object {
        const val CONVERSATION_ID = "1"
        const val MESSAGE_ID = "message-1"
    }
}
