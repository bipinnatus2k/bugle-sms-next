package dev.bipinnatus.messaging.feature.contactpicker

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.paging.PagingData
import androidx.paging.cachedIn
import dev.bipinnatus.messaging.core.domain.ContactEntry
import dev.bipinnatus.messaging.core.domain.ContactRepository
import dev.bipinnatus.messaging.core.domain.ConversationRepository
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** 已选收件人 chip(名字 + 目的地;原始号码 = 名字即号码)。 */
data class RecipientChip(
    val displayName: String,
    val destination: String,
    /** 联系人照片(chip 头像;原始号码 chip 无)。 */
    val photoUri: String? = null,
)

/** 一次性事件(Toast 语义,同旧 UiUtils.showToast)。 */
sealed interface ContactPickerEvent {
    data object TooManyParticipants : ContactPickerEvent
    data class InvalidDestination(val raw: String) : ContactPickerEvent
    data class ConversationCreated(val conversationId: String) : ContactPickerEvent
    data object CreateFailed : ContactPickerEvent
}


data class ContactPickerUiState(
    val query: String = "",
    val frequent: List<ContactEntry> = emptyList(),
    val chips: List<RecipientChip> = emptyList(),
    val creating: Boolean = false,
)

/**
 * 新建会话选人 VM(S2/U3;S7a P4 扩展为双模式)。收件人 = chips(联系人行或原始号码);
 * 确认 = 取/建会话(旧 GetOrCreateConversationAction 语义,经 [ConversationRepository]
 * 委托)→ [ContactPickerEvent.ConversationCreated] 交宿主切到会话屏。
 *
 * **S7a P4 加参与者模式**:[initialChips] 非空 = People & Options 的"添加参与者"入口
 * (旧 ContactPickerFragment 的 MODE_PICK_MORE_CONTACTS / MODE_PICK_MAX_PARTICIPANTS,
 * ContactPickerFragment.java:94-97)——既有参与者先装进 chips(可移除,旧 chips 编辑语义),
 * 确认仍走 getOrCreateConversation(既有 + 新选全量):合并集的 threadId 不同于原 1:1
 * 线程 → 旧 `BugleDatabaseOperations.getOrCreateConversation` 建新群发会话并返回其 id
 * (GetOrCreateConversationAction.java:95-121);未变更时幂等返回原 id。上限判定沿用
 * chips 总数(含预载,旧 isTooManyParticipants 同一口径)。
 *
 * 与旧流的两处刻意差异(工单申报,S2 原样适用):① 旧码在**首个**收件人选中即后台建
 * 会话(hybrid 态再加人),本屏改为确认时一次建完——终态等价,少一次中间建会话;
 * ② 旧码建完仍在 hybrid 态预输正文,本屏确认后直接交宿主(正文预填不迁移)。
 */
class ContactPickerViewModel(
    private val contacts: ContactRepository,
    private val conversations: ConversationRepository,
    /** 加参与者模式的既有参与者 chips(空 = S2 新建会话模式)。 */
    initialChips: List<RecipientChip> = emptyList(),
) : ViewModel() {

    private val _state = MutableStateFlow(ContactPickerUiState(chips = initialChips))
    val state: StateFlow<ContactPickerUiState> = _state.asStateFlow()

    /**
     * 联系人行分页面(S10/T10.3):query 空白 = 全表分页,非空 = 搜索分页。
     * flatMapLatest 切代——新查询立即取消旧查询的装载,"结果只对当前 query 生效"
     * (旧 chips 下拉同款语义)由代际切换承载;cachedIn 定驻 VM 作用域。
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    internal val contactRows: Flow<PagingData<ContactEntry>> =
        _state
            .map { it.query }
            .distinctUntilChanged()
            .flatMapLatest { query ->
                if (query.isBlank()) contacts.allContactsPaged()
                else contacts.searchContactsPaged(query)
            }
            .cachedIn(viewModelScope)

    private val _events = MutableSharedFlow<ContactPickerEvent>(extraBufferCapacity = 8)
    val events: SharedFlow<ContactPickerEvent> = _events.asSharedFlow()

    init {
        refresh()
    }

    fun refresh() {
        viewModelScope.launch {
            // frequent 是 strequent 小集合,保持全量读;全表/搜索走 [contactRows] 分页。
            _state.update { it.copy(frequent = contacts.frequentContacts()) }
        }
    }

    fun onQueryChange(query: String) {
        // 搜索结果经 [contactRows] 的 flatMapLatest 随 query 自动切代,无需手动装载。
        _state.update { it.copy(query = query) }
    }

    /** 点选联系人行(重复目的地幂等忽略;满员拒绝并提示,同旧 isTooManyParticipants)。 */
    fun addContact(entry: ContactEntry) {
        addChip(RecipientChip(entry.displayName, entry.destination, entry.photoUri))
    }

    /** 输入框确认(IME Done):可能的目的地(号码/邮件)直接成 chip,否则提示无效。 */
    fun onQueryConfirm() {
        val raw = _state.value.query.trim()
        if (raw.isEmpty()) return
        if (contacts.isPossibleDestination(raw)) {
            addChip(RecipientChip(raw, raw))
            _state.update { it.copy(query = "") }
        } else {
            _events.tryEmit(ContactPickerEvent.InvalidDestination(raw))
        }
    }

    fun removeChip(destination: String) {
        _state.update { it.copy(chips = it.chips.filterNot { c -> c.destination == destination }) }
    }

    fun confirmCreate() {
        val chips = _state.value.chips
        if (chips.isEmpty() || _state.value.creating) return
        if (chips.size > contacts.recipientLimit()) {
            _events.tryEmit(ContactPickerEvent.TooManyParticipants)
            return
        }
        _state.update { it.copy(creating = true) }
        viewModelScope.launch {
            try {
                val conversationId =
                    conversations.getOrCreateConversation(chips.map { it.destination })
                _events.tryEmit(ContactPickerEvent.ConversationCreated(conversationId))
            } catch (_: Exception) {
                ensureActive()
                _state.update { it.copy(creating = false) }
                _events.tryEmit(ContactPickerEvent.CreateFailed)
            }
        }
    }

    private fun addChip(chip: RecipientChip) {
        val current = _state.value.chips
        if (current.any { it.destination == chip.destination }) return
        if (current.size >= contacts.recipientLimit()) {
            _events.tryEmit(ContactPickerEvent.TooManyParticipants)
            return
        }
        _state.update { it.copy(chips = current + chip) }
    }

    companion object {
        fun factory(
            contacts: ContactRepository,
            conversations: ConversationRepository,
            initialChips: List<RecipientChip> = emptyList(),
        ) = ViewModelFactory(contacts, conversations, initialChips)
    }

    class ViewModelFactory(
        private val contacts: ContactRepository,
        private val conversations: ConversationRepository,
        private val initialChips: List<RecipientChip> = emptyList(),
    ) : androidx.lifecycle.ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T =
            ContactPickerViewModel(contacts, conversations, initialChips) as T
    }
}
