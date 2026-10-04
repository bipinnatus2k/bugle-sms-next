package dev.bipinnatus.messaging.feature.conversation

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.bipinnatus.messaging.core.domain.ConversationDeletion
import dev.bipinnatus.messaging.core.domain.ConversationOptions
import dev.bipinnatus.messaging.core.domain.ConversationRepository
import dev.bipinnatus.messaging.core.domain.Message
import dev.bipinnatus.messaging.core.domain.MessageRepository
import dev.bipinnatus.messaging.core.domain.OutgoingAttachment
import dev.bipinnatus.messaging.core.domain.OutgoingMessage
import dev.bipinnatus.messaging.core.domain.Participant
import dev.bipinnatus.messaging.core.domain.SelfSubscription
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * 会话页 ViewModel(U2):消息流(展示层翻转旧→新)、草稿(加载/编辑/离开持久化)、
 * 已读标记、发送。全部经 [ConversationRepository]/[MessageRepository]——写路径在
 * 委托缝后是旧 Action(零漂移),见 phase-5 U2 票面。
 */
class ConversationViewModel(
    private val conversationRepository: ConversationRepository,
    private val messageRepository: MessageRepository,
    val conversationId: String,
) : ViewModel() {

    /**
     * 消息流:**新→旧原样**输出(DB 契约 received_timestamp DESC,ConversationMessageData
     * .java:791-794)。屏幕的 LazyColumn 用 reverseLayout=true——index 0 停靠底部,故
     * 最新消息必须在 index 0,列表保持 DESC 直喂(B1 修复:此前 VM 又做了一次 asReversed
     * 旧→新,双重翻转导致最旧消息在底部、整体颠倒)。旧码的游标翻转
     * (ConversationMessageData.java:789-790)由 reverseLayout 承载同一语义。
     */
    val messages: StateFlow<List<Message>> =
        conversationRepository.observeMessages(conversationId)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /**
     * 会话标题(参与者名三级回退 fullName→display→normalized,群聊逗号拼接;
     * null/未加载时回退 conversationId,替代顶栏裸 id——B0 设备反馈修复)。
     */
    val title: StateFlow<String> =
        conversationRepository.observeConversationTitle(conversationId)
            .map { it ?: conversationId }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), conversationId)

    /** 可用 SIM(全局活动 self,B1 修复:不再按会话过滤;size ≥ 2 时显示选择行)。 */
    val selfSubscriptions: StateFlow<List<SelfSubscription>> =
        conversationRepository.observeActiveSelfSubscriptions()
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** 用户手动选择的发送订阅;null = 系统默认(旧 DEFAULT_SELF_SUB_ID 语义)。 */
    private val _selectedSubId = MutableStateFlow<Int?>(null)
    val selectedSubId: StateFlow<Int?> = _selectedSubId.asStateFlow()

    /**
     * 会话元数据(S7a.5 P-A 顶栏菜单数据面;与 PeopleAndOptionsViewModel 同源):归档态
     * 决定归档/取消归档菜单二选一,sortTimestamp 是删除的 cutoff 锚。行缺失 = null。
     */
    val options: StateFlow<ConversationOptions?> =
        conversationRepository.observeConversationOptions(conversationId)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** 一对一对方(打电话/添加联系人的号码面;群聊 = null,两菜单项隐藏——旧
     *  getOtherParticipant 判定,ConversationFragment.java:747-750/758-760)。 */
    val otherParticipant: StateFlow<Participant?> =
        conversationRepository.observeConversationParticipants(conversationId)
            .map { participants -> participants.singleOrNull() }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** 会话非自身参与者全列(消息详情对话框的 From/To 解析;S7a.5 P-B)。 */
    val participants: StateFlow<List<Participant>> =
        conversationRepository.observeConversationParticipants(conversationId)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** 会话自身参与者全列(S7a.5 P-C:message.selfId → 卡名解析;详情 SIM 行同源)。 */
    val selfParticipants: StateFlow<List<Participant>> =
        conversationRepository.observeConversationSelfParticipants(conversationId)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** 点选/取消 SIM chip(null = 回到自动)。 */
    fun selectSubId(subId: Int?) {
        _selectedSubId.value = subId
    }

    private val _draftText = MutableStateFlow("")
    val draftText: StateFlow<String> = _draftText.asStateFlow()

    /** 待发附件(U4-lite:系统选择器产出的 uri+类型)。 */
    private val _attachments = MutableStateFlow<List<OutgoingAttachment>>(emptyList())
    val attachments: StateFlow<List<OutgoingAttachment>> = _attachments.asStateFlow()

    /** 用户是否已编辑:草稿 DB 流的首个加载不得覆盖用户输入(竞态防护)。 */
    private var userEdited = false

    init {
        // 进入即聚焦(抑制本会话通知,旧 setConversationFocus 语义)+ 自动已读。
        viewModelScope.launch {
            conversationRepository.setConversationFocus(conversationId)
            conversationRepository.markConversationRead(conversationId)
        }
        viewModelScope.launch {
            conversationRepository.observeDraft(conversationId).collect { draft ->
                if (!userEdited) _draftText.value = draft?.text.orEmpty()
            }
        }
    }

    /** 重回前台(旧 onWindowFocus → setConversationFocus:重入重标已读)。 */
    fun onResumedUi() {
        viewModelScope.launch { conversationRepository.markConversationRead(conversationId) }
    }

    /** 转后台/离开(旧 onPause unsetFocus + flush draft)。 */
    fun onPausedUi() {
        viewModelScope.launch {
            persistDraft()
            conversationRepository.unsetConversationFocus()
        }
    }

    fun onDraftTextChange(text: String) {
        userEdited = true
        _draftText.value = text
    }

    /** 进入会话自动已读(旧 setConversationFocus → MarkAsReadAction 链,零漂移委托)。 */
    fun markRead() {
        viewModelScope.launch { conversationRepository.markConversationRead(conversationId) }
    }

    /** 发送(有附件走 MMS;空文本且无附件静默忽略;发送后输入区清空)。 */
    fun send() {
        val text = _draftText.value.trim()
        val attachments = _attachments.value
        if (text.isEmpty() && attachments.isEmpty()) return
        viewModelScope.launch {
            messageRepository.sendMessage(
                OutgoingMessage(
                    conversationId = conversationId,
                    body = text,
                    subId = _selectedSubId.value ?: -1,
                    attachments = attachments,
                ),
            )
            _draftText.value = ""
            _attachments.value = emptyList()
        }
    }

    /** 附加一个待发附件(系统选择器回调)。 */
    fun addAttachment(uri: String, contentType: String) {
        _attachments.value += OutgoingAttachment(uri, contentType)
    }

    /** 移除一个待发附件(预览 chip 的 ×)。 */
    fun removeAttachment(uri: String) {
        _attachments.value = _attachments.value.filterNot { it.uri == uri }
    }

    /** 归档会话(旧 ConversationFragment action_archive:802-805 的入队分支;关屏由屏幕负责)。 */
    fun archiveConversation() {
        viewModelScope.launch { conversationRepository.archiveConversation(conversationId) }
    }

    /** 取消归档会话(旧 action_unarchive:806-808,留守本屏)。 */
    fun unarchiveConversation() {
        viewModelScope.launch { conversationRepository.unarchiveConversation(conversationId) }
    }

    /**
     * 删除会话(旧 action_delete 确认后的 deleteConversation:1130-1136):cutoff =
     * 元数据行 sort_timestamp(ConversationData.java:624-632 同语义),行缺失回退当前时刻。
     */
    fun deleteConversation() {
        viewModelScope.launch {
            val cutoff = options.value?.sortTimestamp ?: System.currentTimeMillis()
            conversationRepository.deleteConversations(
                listOf(ConversationDeletion(conversationId, cutoff)),
            )
        }
    }

    /** 离开会话页时持久化草稿(空文本 = 清除草稿,旧 CLEAR 语义)。 */
    fun persistDraft() {
        viewModelScope.launch { messageRepository.saveDraft(conversationId, _draftText.value) }
    }

    // ------------------------------------------------------- S7a.5 P-B 消息操作

    /** 删除一条消息(屏幕侧负责确认框;旧 ConversationFragment.java:1112-1128 分工)。 */
    fun deleteMessage(messageId: String) {
        viewModelScope.launch { messageRepository.deleteMessage(messageId) }
    }

    /** 批量删除选中消息(多选动作条;逐条入队,同会话列表多选删除的循环形态)。 */
    fun deleteMessages(messageIds: Collection<String>) {
        viewModelScope.launch { messageIds.forEach { messageRepository.deleteMessage(it) } }
    }

    /** 重发失败消息(状态门槛在委托缝的 action 体内,零漂移)。 */
    fun resendMessage(messageId: String) {
        viewModelScope.launch { messageRepository.resendMessage(messageId) }
    }

    /** 手动下载彩信(同上,门槛在 action 体内)。 */
    fun redownloadMms(messageId: String) {
        viewModelScope.launch { messageRepository.redownloadMms(messageId) }
    }

    companion object {
        /** :app 的 ConversationAccess 桥构造(legacy Activity 无 @AndroidEntryPoint)。 */
        fun factory(
            conversationRepository: ConversationRepository,
            messageRepository: MessageRepository,
            conversationId: String,
        ): ViewModelFactory = ViewModelFactory(conversationRepository, messageRepository, conversationId)
    }

    /** 简单工厂(避免为单 VM 引入 hilt-viewmodel 的 key 机制)。 */
    class ViewModelFactory(
        private val conversationRepository: ConversationRepository,
        private val messageRepository: MessageRepository,
        private val conversationId: String,
    ) : androidx.lifecycle.ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T =
            ConversationViewModel(conversationRepository, messageRepository, conversationId) as T
    }
}
