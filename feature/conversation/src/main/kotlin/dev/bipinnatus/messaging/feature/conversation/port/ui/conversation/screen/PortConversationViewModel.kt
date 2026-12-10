package dev.bipinnatus.messaging.feature.conversation.port.ui.conversation.screen

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.assisted.Assisted
import dagger.assisted.AssistedFactory
import dagger.assisted.AssistedInject
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.bipinnatus.messaging.core.domain.ConversationRepository
import dev.bipinnatus.messaging.core.domain.DefaultSmsAppGate
import dev.bipinnatus.messaging.core.domain.MessageRepository
import dev.bipinnatus.messaging.core.domain.OutgoingAttachment
import dev.bipinnatus.messaging.core.domain.OutgoingMessage
import dev.bipinnatus.messaging.feature.conversation.port.data.conversation.model.ArchivedConversation
import dev.bipinnatus.messaging.feature.conversation.port.data.conversation.model.ConversationId
import dev.bipinnatus.messaging.feature.conversation.port.data.conversation.model.MessageId
import dev.bipinnatus.messaging.feature.conversation.port.ui.conversation.composer.model.ConversationComposerUiState
import dev.bipinnatus.messaging.feature.conversation.port.ui.conversation.messages.delegate.ConversationMessageSelectionDelegate
import dev.bipinnatus.messaging.feature.conversation.port.ui.conversation.messages.delegate.ConversationMessagesDelegate
import dev.bipinnatus.messaging.feature.conversation.port.ui.conversation.messages.model.message.ConversationMessagesUiState
import dev.bipinnatus.messaging.feature.conversation.port.ui.conversation.metadata.delegate.ConversationMetadataDelegate
import dev.bipinnatus.messaging.feature.conversation.port.ui.conversation.metadata.model.ConversationMetadataUiState
import dev.bipinnatus.messaging.feature.conversation.port.ui.conversation.screen.model.ConversationMessageAction
import dev.bipinnatus.messaging.feature.conversation.port.ui.conversation.screen.model.ConversationMessageSelectionUiState
import dev.bipinnatus.messaging.feature.conversation.port.ui.conversation.screen.model.ConversationScreenEffect
import dev.bipinnatus.messaging.feature.conversation.port.ui.conversation.screen.model.ConversationScreenNavEvent
import dev.bipinnatus.messaging.feature.conversation.port.ui.conversation.screen.model.ConversationScreenScaffoldUiState
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * 会话页壳的 lean ViewModel(移植 06 票 P6 面)。
 *
 * 数据面 = 三处上游委托(消息窗口/元数据/选择态),原样复用;
 * 底栏面 = **本仓实现**(草稿文本/附件/订阅/SIM/sendAllowed),不再移植上游
 * composer/audio/mediapicker/SIM 委托。媒体选择器与相机经 `:app` 的
 * [PortComposerSlot] 注入。
 */
@HiltViewModel(assistedFactory = PortConversationViewModel.Factory::class)
internal class PortConversationViewModel @AssistedInject constructor(
    private val messagesDelegate: ConversationMessagesDelegate,
    private val metadataDelegate: ConversationMetadataDelegate,
    private val selectionDelegate: ConversationMessageSelectionDelegate,
    private val conversations: ConversationRepository,
    private val messages: MessageRepository,
    private val defaultSmsAppGate: DefaultSmsAppGate,
    @Assisted("conversationId") conversationId: String,
    @Assisted("focusMessageId") focusMessageId: String?,
    @Assisted("initialText") initialText: String?,
) : ViewModel(), PortConversationScreenModel {

    private val conversation = ConversationId(conversationId)
    private val conversationIdFlow = MutableStateFlow<ConversationId?>(conversation)

    private val draftText = MutableStateFlow(initialText.orEmpty())
    private val attachments = MutableStateFlow<List<OutgoingAttachment>>(emptyList())
    private val selectedSubId = MutableStateFlow<Int?>(null)
    private val sendAllowed = MutableStateFlow(defaultSmsAppGate.isDefaultSmsApp())

    /** 用户动过底栏后,库里的草稿回流不再覆盖当前输入(与旧 VM 的 userEdited 守卫同义)。 */
    private var userEdited: Boolean = !initialText.isNullOrEmpty()

    private val selfSubscriptions = conversations.observeActiveSelfSubscriptions()
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(SUBSCRIPTION_TIMEOUT_MILLIS),
            initialValue = emptyList(),
        )

    override val composer: StateFlow<PortComposerUiState> = combine(
        draftText,
        attachments,
        selfSubscriptions,
        selectedSubId,
        sendAllowed,
    ) { text, pendingAttachments, subscriptions, selected, canSend ->
        PortComposerUiState(
            text = text,
            attachments = pendingAttachments
                .map { PortComposerAttachment(uri = it.uri, contentType = it.contentType) }
                .toImmutableList(),
            sims = subscriptions
                .map { subscription ->
                    PortComposerSim(
                        subId = subscription.subId,
                        label = subscription.displayName ?: "SIM ${subscription.subId}",
                    )
                }
                .toImmutableList(),
            selectedSubId = selected,
            sendAllowed = canSend,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(SUBSCRIPTION_TIMEOUT_MILLIS),
        initialValue = PortComposerUiState(text = draftText.value),
    )

    private val scaffoldComposer = combine(
        draftText,
        attachments,
        sendAllowed,
    ) { text, pendingAttachments, canSend ->
        ConversationComposerUiState(
            messageText = text,
            attachments = persistentListOf(),
            isMessageFieldEnabled = canSend,
            isSendEnabled = canSend && (text.isNotBlank() || pendingAttachments.isNotEmpty()),
            hasWorkingDraft = text.isNotBlank() || pendingAttachments.isNotEmpty(),
        )
    }

    override val scaffoldUiState: StateFlow<ConversationScreenScaffoldUiState> = combine(
        metadataDelegate.state,
        messagesDelegate.state,
        selectionDelegate.state,
        metadataDelegate.isDeleteConversationConfirmationVisible,
        scaffoldComposer,
    ) { metadata, messagesState, selection, deleteVisible, composerState ->
        buildScaffoldUiState(
            metadata = metadata,
            messages = messagesState,
            selection = selection,
            isDeleteConfirmationVisible = deleteVisible,
            composer = composerState,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(SUBSCRIPTION_TIMEOUT_MILLIS),
        initialValue = ConversationScreenScaffoldUiState(),
    )

    override val effects: Flow<ConversationScreenEffect> =
        merge(metadataDelegate.effects, selectionDelegate.effects)

    override val navigationEvents: Flow<ConversationScreenNavEvent> =
        merge(metadataDelegate.navigationEvents, selectionDelegate.navigationEvents)

    override val archivedConversations: Flow<ArchivedConversation> =
        metadataDelegate.archivedConversations

    override val unarchivedConversationIds: Flow<ConversationId> =
        metadataDelegate.unarchivedConversationIds

    init {
        messagesDelegate.bind(viewModelScope, conversationIdFlow)
        selectionDelegate.bind(viewModelScope, conversationIdFlow)
        metadataDelegate.bind(viewModelScope, conversationIdFlow)

        focusMessageId?.let { targetId ->
            messagesDelegate.startAtMessage(
                conversationId = conversation,
                messageId = MessageId(targetId),
            )
        }

        viewModelScope.launch {
            conversations.observeDraft(conversation.value).collect { draft ->
                if (!userEdited) {
                    draftText.value = draft?.text.orEmpty()
                    attachments.value = draft?.attachments.orEmpty().mapNotNull { part ->
                        val uri = part.uri ?: return@mapNotNull null
                        val contentType = part.contentType ?: return@mapNotNull null
                        OutgoingAttachment(uri = uri, contentType = contentType)
                    }
                }
            }
        }
    }

    // ---- 消息流 ----

    override fun onLoadOlderMessages() = messagesDelegate.loadOlderMessages()

    override fun onLoadNewerMessages() = messagesDelegate.loadNewerMessages()

    override fun onLoadNewestMessages() = messagesDelegate.loadNewestMessages()

    override fun onLoadMessage(messageId: MessageId) = messagesDelegate.loadMessage(messageId)

    override fun onTargetMessageShown(messageId: MessageId) = messagesDelegate.highlightMessage(messageId)

    override fun onMessageHighlightFinished(messageId: MessageId) =
        messagesDelegate.clearMessageHighlight(messageId)

    override fun onMessageClick(messageId: MessageId) = selectionDelegate.onMessageClick(messageId)

    override fun onMessageLongClick(messageId: MessageId) = selectionDelegate.onMessageLongClick(messageId)

    override fun onMessageDownloadClick(messageId: MessageId) =
        selectionDelegate.onMessageDownloadClick(messageId)

    override fun onMessageResendClick(messageId: MessageId) =
        selectionDelegate.onMessageResendClick(messageId)

    override fun onMessageActionClick(messageId: MessageId, action: ConversationMessageAction) =
        selectionDelegate.onMessageActionClick(messageId = messageId, action = action)

    override fun onMessageSelectionActionClick(action: ConversationMessageAction) =
        selectionDelegate.onMessageSelectionActionClick(action)

    override fun onCopyTextClick(text: String) = selectionDelegate.onCopyTextClick(text)

    // ---- 选择态 ----

    override fun dismissMessageSelection() = selectionDelegate.dismissMessageSelection()

    override fun confirmDeleteSelectedMessages() = selectionDelegate.confirmDeleteSelectedMessages()

    override fun dismissDeleteMessageConfirmation() =
        selectionDelegate.dismissDeleteMessageConfirmation()

    // ---- 顶栏/会话动作 ----

    override fun onArchiveConversationClick() = metadataDelegate.onArchiveConversationClick()

    override fun onUnarchiveConversationClick() = metadataDelegate.onUnarchiveConversationClick()

    override fun onUnblockClick() = metadataDelegate.onUnblockConversationClick()

    override fun onAddContactClick() = metadataDelegate.onAddContactClick()

    override fun onDeleteConversationClick() = metadataDelegate.onDeleteConversationClick()

    override fun confirmDeleteConversation() = metadataDelegate.confirmDeleteConversation()

    override fun dismissDeleteConversationConfirmation() =
        metadataDelegate.dismissDeleteConversationConfirmation()

    override fun onUndoArchiveClick(archivedConversation: ArchivedConversation) =
        metadataDelegate.onUndoArchiveClick(archivedConversation)

    override fun onUndoUnarchiveClick(conversationId: ConversationId) =
        metadataDelegate.onUndoUnarchiveClick(conversationId)

    // ---- 生命周期/底栏 ----

    override fun onScreenForegrounded() {
        sendAllowed.value = defaultSmsAppGate.isDefaultSmsApp()
        viewModelScope.launch { conversations.markConversationRead(conversation.value) }
    }

    override fun onScreenBackgrounded() {
        viewModelScope.launch { messages.saveDraft(conversation.value, draftText.value) }
    }

    override fun onDraftTextChange(text: String) {
        userEdited = true
        draftText.value = text
    }

    override fun onSendClick() {
        val text = draftText.value
        val pendingAttachments = attachments.value
        if (!sendAllowed.value || (text.isBlank() && pendingAttachments.isEmpty())) {
            return
        }

        viewModelScope.launch {
            messages.sendMessage(
                OutgoingMessage(
                    conversationId = conversation.value,
                    body = text,
                    subId = selectedSubId.value ?: DEFAULT_SUB_ID,
                    attachments = pendingAttachments,
                ),
            )
            draftText.value = ""
            attachments.value = emptyList()
            messages.saveDraft(conversation.value, "")
        }
    }

    override fun onAttachmentAdded(uri: String, contentType: String) {
        userEdited = true
        attachments.update { current -> current + OutgoingAttachment(uri = uri, contentType = contentType) }
    }

    override fun onRemoveAttachment(uri: String) {
        userEdited = true
        attachments.update { current -> current.filterNot { it.uri == uri } }
    }

    override fun onSelectSim(subId: Int?) {
        selectedSubId.value = subId
    }

    private fun buildScaffoldUiState(
        metadata: ConversationMetadataUiState,
        messages: ConversationMessagesUiState,
        selection: ConversationMessageSelectionUiState,
        isDeleteConfirmationVisible: Boolean,
        composer: ConversationComposerUiState,
    ): ConversationScreenScaffoldUiState {
        val present = metadata as? ConversationMetadataUiState.Present

        return ConversationScreenScaffoldUiState(
            canAddPeople = present?.avatar is ConversationMetadataUiState.Avatar.Group,
            canCall = present?.otherParticipantPhoneNumber != null,
            canArchive = present != null && !present.isArchived,
            canUnarchive = present?.isArchived == true,
            canAddContact = present?.otherParticipantPhoneNumber != null &&
                present.otherParticipantContactLookupKey == null,
            canDeleteConversation = present != null,
            isBlocked = present?.isBlocked == true,
            isDeleteConversationConfirmationVisible = isDeleteConfirmationVisible,
            metadata = metadata,
            messages = messages,
            composer = composer,
            selection = selection,
        )
    }

    @AssistedFactory
    interface Factory {
        fun create(
            @Assisted("conversationId") conversationId: String,
            @Assisted("focusMessageId") focusMessageId: String?,
            @Assisted("initialText") initialText: String?,
        ): PortConversationViewModel
    }

    private companion object {
        const val SUBSCRIPTION_TIMEOUT_MILLIS = 5_000L

        /** 旧 `DEFAULT_SELF_SUB_ID`:系统默认订阅。 */
        const val DEFAULT_SUB_ID = -1
    }
}
