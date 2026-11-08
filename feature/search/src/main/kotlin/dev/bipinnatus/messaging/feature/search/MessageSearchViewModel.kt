package dev.bipinnatus.messaging.feature.search

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.paging.PagingData
import androidx.paging.cachedIn
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.bipinnatus.messaging.core.domain.ConversationRepository
import dev.bipinnatus.messaging.core.domain.MessageSearchQuery
import dev.bipinnatus.messaging.core.domain.MessageSearchResult
import dev.bipinnatus.messaging.core.domain.SearchRepository
import dev.bipinnatus.messaging.core.domain.SelfSubscription
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import javax.inject.Inject

/**
 * 搜索屏 UI 状态(纯数据;结果行不经它,走 [results] 分页流——同会话列表的分工)。
 *
 * @property query          搜索框当前原文(VM 单向流回;不做转发义)。
 * @property subscriptions  卡号滤片的可选集(活动自身订阅;复用 [SelfSubscription])。
 * @property selectedSubIds 卡号维的选中集(空集 = 全部卡;与搜索框各维 AND 复合)。
 */
data class MessageSearchUiState(
    val query: String = "",
    val subscriptions: List<SelfSubscription> = emptyList(),
    val selectedSubIds: Set<Int> = emptySet(),
) {
    /** 是否已有任一复合维被激活(决定本体给出提示位还是结果区)。 */
    val facetActive: Boolean get() = query.isNotBlank() || selectedSubIds.isNotEmpty()
}

/**
 * 消息搜索 ViewModel(U7):复合维(query text × 卡号 chips)两流入 [SearchRepository],
 * 结果行分页流 [cachedIn] 定驻。
 *
 * **流形(接缝在 :core:domain SearchRepository)**:
 *  - query 文本流 + 卡号选集流 + 订阅集(标题滤片数据源,复用
 *    [ConversationRepository.observeActiveSelfSubscriptions] 的活动性过滤)合流进 uiState;
 *  - 结果流 = debounce([QUERY_DEBOUNCE_MS],挡下逐键 LIKE 扫描)→ 两维合成
 *    [MessageSearchQuery](去重,chip 位变不重查)→ flatMapLatest 换代 → cachedIn。
 *    flatMapLatest 的"新查询立即取消旧装载"是"结果只对当前复合态生效"的承载面
 *    (ContactPickerViewModel.contactRows 同款语义)。
 *
 * 卡号维语义:选中集 = 该集 SIM 处理的消息(未解析 self 的历史行被排除);空集 = 全部卡。
 */
@HiltViewModel
class MessageSearchViewModel @Inject constructor(
    private val searchRepository: SearchRepository,
    conversationRepository: ConversationRepository,
) : ViewModel() {

    private val query = MutableStateFlow("")

    /** 卡号维选中集(空集 = 不过滤;UI 的滤片走本方法的 toggle 语义)。 */
    private val selectedSubIds = MutableStateFlow<Set<Int>>(emptySet())

    /** 活动卡号集(滤片条数据源;复用仓库的 B1 活动性过滤语义)。 */
    val subscriptions: StateFlow<List<SelfSubscription>> =
        conversationRepository.observeActiveSelfSubscriptions()
            .stateIn(scope = viewModelScope, started = SharingStarted.Eagerly, initialValue = emptyList())

    /** 搜索屏状态合流(Eagerly:滤片数据先于首帧,VM 可独立测)。 */
    val uiState: StateFlow<MessageSearchUiState> = combine(
        query.asStateFlow(),
        selectedSubIds.asStateFlow(),
        subscriptions,
    ) { text, selected, subs ->
        MessageSearchUiState(query = text, selectedSubIds = selected, subscriptions = subs)
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.Eagerly,
        initialValue = MessageSearchUiState(),
    )

    /**
     * 结果行分页流:query 防抖 → 两维合成 → 去重 → 换代 → cachedIn。
     * 两维全空的组合落 [SearchRepository.searchMessagesPaged] 的空流契约(UI
     * 据 facetActive 显示提示位,不依赖此处两次发空)。
     */
    @OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
    val results: Flow<PagingData<MessageSearchResult>> =
        combine(
            query.debounce(QUERY_DEBOUNCE_MS).distinctUntilChanged(),
            selectedSubIds,
        ) { text, selected ->
            MessageSearchQuery(keywords = text, subIds = selected)
        }
            .distinctUntilChanged()
            .flatMapLatest { searchRepository.searchMessagesPaged(it) }
            .cachedIn(viewModelScope)

    /** 搜索框文本回写(防抖在结果流,输入显示零延迟)。 */
    fun onQueryChange(text: String) {
        query.value = text
    }

    /** 翻转一张卡号的滤片选中位(chip 语义:单片即单维 AND,空集退回全部卡)。 */
    fun toggleSubscription(subId: Int) {
        selectedSubIds.value = if (subId in selectedSubIds.value) {
            selectedSubIds.value - subId
        } else {
            selectedSubIds.value + subId
        }
    }

    private companion object {
        /**
         * 输入防抖(LIKE 扫描以整词驱动;正文里逐键会翻倍扫描扇出,挡在源头)。
         * provenance = us,300ms 取"打破输入节拍、无感"的常见档。
         */
        const val QUERY_DEBOUNCE_MS: Long = 300L
    }
}
