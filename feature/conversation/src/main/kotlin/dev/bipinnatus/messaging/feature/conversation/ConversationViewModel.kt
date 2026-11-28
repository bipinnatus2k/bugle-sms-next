package dev.bipinnatus.messaging.feature.conversation

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.paging.PagingData
import androidx.paging.cachedIn
import androidx.paging.insertSeparators
import androidx.paging.map
import dagger.assisted.Assisted
import dagger.assisted.AssistedFactory
import dagger.assisted.AssistedInject
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.bipinnatus.messaging.core.domain.ConversationDeletion
import dev.bipinnatus.messaging.core.domain.ConversationOptions
import dev.bipinnatus.messaging.core.domain.ConversationRepository
import dev.bipinnatus.messaging.core.domain.DefaultSmsAppGate
import dev.bipinnatus.messaging.core.domain.Message
import dev.bipinnatus.messaging.core.domain.MessageRepository
import dev.bipinnatus.messaging.core.domain.OutgoingAttachment
import dev.bipinnatus.messaging.core.domain.OutgoingMessage
import dev.bipinnatus.messaging.core.domain.Participant
import dev.bipinnatus.messaging.core.domain.SelfSubscription
import dev.bipinnatus.messaging.core.domain.SpamboxRepository
import kotlinx.coroutines.flow.Flow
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
 * 委托缝后是旧的 Action(零漂移),见 phase-5 U2 票面。
 */
@HiltViewModel(assistedFactory = ConversationViewModel.Factory::class)
class ConversationViewModel @AssistedInject constructor(
    private val conversationRepository: ConversationRepository,
    private val messageRepository: MessageRepository,
    /** u10:标为垃圾动作的落点(域接口,:core:data DataModule 绑定)。 */
    private val spamboxRepository: SpamboxRepository,
    /** 双 String assisted 参数须带标识符区分(Dagger 校验;factory 同名对应)。 */
    @Assisted("conversationId")
    val conversationId: String,
    /**
     * U7-b(2026-11-09):搜索跳转锚——要定位的那条消息(或 null = 普通打开)。
     * 由 :app 从 Intent extra 经 [Factory.create] 注入;进场一次性换算成行位
     * (见 [jumpTargetRow]),消费后丢弃。
     */
    @Assisted("focusMessageId")
    val focusMessageId: String? = null,
    /**
     * 默认短信应用门(S11/T11.3):非默认 → 发送面禁用(legacy sendEnabledPreferences
     * 同语义);onResume 现查(身份可在系统设置中途变更)。缺省恒 true(测试零改)。
     */
    private val defaultSmsAppGate: DefaultSmsAppGate =
        DefaultSmsAppGate { true },
    /**
     * u8:转发/分享进会话的草稿种子(draft_data extra 的域投影,null = 普通打开)。
     * init 即顶替进 composer 全量并置 userEdited 挡 DB 草稿流覆盖——种子必须压过
     * 目标会话既有草稿;离开时 [persistDraft] 按既有语义落成会话草稿。VM 每 fresh
     * 实例播种一次:配置变更 VM 存活不重播,进程死亡/Activity 重建(CLEAR_TOP)时
     * intent extra 重读(legacy 同语义),会话页离开时 DB 草稿腿兜底。附件 = 消息
     * 部件源 uri(同应用可读;外部分享链的授权由 intent ClipData 携带)。
     */
    @Assisted("initialSeed")
    val initialSeed: ConversationDraftSeed? = null,
) : ViewModel() {

    /**
     * 消息流行(S10/T10.2):分页读面 → 会话行派生(消息行 + 跨日日期分隔行)。
     *
     * 数据契约为 DESC(messages 表 received_timestamp DESC 新→旧,ConversationMessageData
     * .java:791-794),屏幕的 LazyColumn 用 reverseLayout=true——index 0 停靠底部,故
     * 最新消息必须在 index 0,分页流保持 DESC 直喂(B1 修复:不得再翻转;旧码的游标
     * 翻转 ConversationMessageData.java:789-790 由 reverseLayout 承载同一语义)。
     * 跨日分隔行经 PagingData.insertSeparators 派生,判定与 deriveConversationRows
     * 共用 [dateSeparatorBetween](单一语义源:before=null 流首不插,after=null 流尾
     * 锚最旧一组);cachedIn 把分页代际定驻 VM 作用域(配置变更/重组不重载)。
     */
    internal val pagedRows: Flow<PagingData<ConversationRow>> =
        conversationRepository.observeMessagesPaged(conversationId)
            .map { data ->
                data
                    // 先把条目升到 ConversationRow 超类型再 insertSeparators:日期分隔行
                    // (DateSeparator)与消息行(MessageRow)是同一密封类的兄弟,而
                    // insertSeparators 要求分隔类型与条目类型相容(T : R)。条目停留在
                    // MessageRow 时该流只能是 PagingData<MessageRow>,装不下 DateSeparator
                    // (旧签名 `R : T` 下更是直接报 DateSeparator 不是 MessageRow 的子类);
                    // 显式升型后与 insertSeparators 的签名版本无关地稳定。
                    .map<Message, ConversationRow> { ConversationRow.MessageRow(it) }
                    .insertSeparators { before, after ->
                        dateSeparatorBetween(
                            (before as? ConversationRow.MessageRow)?.message,
                            (after as? ConversationRow.MessageRow)?.message,
                        )
                    }
            }
            .cachedIn(viewModelScope)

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

    /** 发送面是否可用(默认应用现查;false = 输入区禁用 + 提示文案)。 */
    private val _sendAllowed = MutableStateFlow(true)
    val sendAllowed: StateFlow<Boolean> = _sendAllowed.asStateFlow()

    private fun refreshSendAllowed() {
        viewModelScope.launch {
            _sendAllowed.value = runCatching { defaultSmsAppGate.isDefaultSmsApp() }.getOrDefault(true)
        }
    }

    /**
     * 跳转锚的展示行位置(U7-b):锚消息在 `pagedRows` 行序列(消息行 + 日期分隔行,
     * DESC)中的行位 = reverseLayout LazyColumn 的 items index。null = 无锚 / 锚不可解析
     * (已删除或未知 id)——普通打开同路径。**一次性消费**:屏幕 apply 后经
     * [jumpApplied] 置 null,分页失效刷新不再回跳。
     */
    private val _jumpTargetRow = MutableStateFlow<Int?>(null)
    val jumpTargetRow: StateFlow<Int?> = _jumpTargetRow.asStateFlow()

    /**
     * 锚的进场换算(U7-b):序事实一次快照([ConversationRepository
     * .readMessageStreamOrder] 的 DESC 同构序)→ 行位换算([jumpRowIndexForMessage],
     * 分隔插入语义归本模块——行模型所有者)。trace 读后才有新消息落库的竞态落点差
     * 登记在 U7-b 票篇;锚已删除则 null,不跳。
     */
    private fun computeJumpTarget() {
        val anchor = focusMessageId ?: return
        viewModelScope.launch {
            val trace = conversationRepository.readMessageStreamOrder(conversationId)
            _jumpTargetRow.value = jumpRowIndexForMessage(trace, anchor)
        }
    }

    /** 屏幕 apply 锚跳转后的消费回执(见 [jumpTargetRow])。 */
    fun jumpApplied() {
        _jumpTargetRow.value = null
    }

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
        // u8:种子先于一切落位(顶替 composer 全量;userEdited 挡后续 DB 草稿流覆盖)。
        initialSeed?.let { seed ->
            _draftText.value = seed.text.orEmpty()
            _attachments.value = seed.attachments
            userEdited = true
        }
        computeJumpTarget()
        // 进入即聚焦(抑制本会话通知,旧 setConversationFocus 语义;内存态,零成本)。
        // 自动已读**不在 init 发**:首个 ON_RESUME 必经 onResumedUi 承担同一语义——
        // 原先 init + ON_RESUME 双发会让 markConversationRead(telephony 两腿 + Room
        // 全会话 UPDATE + 失效)在分页初始载完成前把首载打断重启,进场"加载中"被
        // 成倍拉长(2026-10-27 真机反馈排查,ConvEntryPerf 测量桩可复核)。
        // (本 VM 不打桩:相关测试是纯 JVM,android.util.Log 未 mock——时间线由
        // screen.firstComposition 与 markRead.begin 两桩夹出。)
        viewModelScope.launch {
            conversationRepository.setConversationFocus(conversationId)
        }
        refreshSendAllowed()
        viewModelScope.launch {
            conversationRepository.observeDraft(conversationId).collect { draft ->
                if (!userEdited) _draftText.value = draft?.text.orEmpty()
            }
        }
    }

    /** 重回前台(旧 onWindowFocus → setConversationFocus:重入重标已读)。 */
    fun onResumedUi() {
        viewModelScope.launch { conversationRepository.markConversationRead(conversationId) }
        refreshSendAllowed()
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

    /**
     * u10:标为垃圾(手动拦截,per-message + 可选发件人黑;仓库事务 + 通知刷新)。
     * 标后消息从会话流/通知消失(移入垃圾箱)。
     */
    fun markAsSpam(messageId: String, blockSender: Boolean) {
        viewModelScope.launch { spamboxRepository.markAsSpam(messageId, blockSender) }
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

    /**
     * 组合内 hiltViewModel 的 assisted 入口(S14/T14.2;conversationId / focusMessageId
     * 是运行期参数,照 PerSubscriptionSettingsViewModel 先例;宿主 = :app 的
     * @AndroidEntryPoint 壳)。focusMessageId null = 普通打开(无锚);initialSeed null =
     * 无转发/分享草稿(u8)。
     */
    @AssistedFactory
    interface Factory {
        fun create(
            @Assisted("conversationId") conversationId: String,
            @Assisted("focusMessageId") focusMessageId: String?,
            @Assisted("initialSeed") initialSeed: ConversationDraftSeed?,
        ): ConversationViewModel
    }
}

/**
 * u8:转发/分享链的草稿种子(域投影;:app 侧由 DraftMessage 映射——载体因 @Parcelize
 * 留 :app,见其 KDoc)。文本可空(纯附件转发),附件 = 消息部件 (uri, 类型) 对。
 */
data class ConversationDraftSeed(
    val text: String?,
    val attachments: List<OutgoingAttachment>,
)
