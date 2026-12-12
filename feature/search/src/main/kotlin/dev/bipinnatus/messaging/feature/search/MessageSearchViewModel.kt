package dev.bipinnatus.messaging.feature.search

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.paging.PagingData
import androidx.paging.cachedIn
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.bipinnatus.messaging.core.domain.ConversationRepository
import dev.bipinnatus.messaging.core.domain.MessageContentKind
import dev.bipinnatus.messaging.core.domain.MessageReadState
import dev.bipinnatus.messaging.core.domain.MessageSearchDirection
import dev.bipinnatus.messaging.core.domain.MessageSearchQuery
import dev.bipinnatus.messaging.core.domain.MessageSearchResult
import dev.bipinnatus.messaging.core.domain.MessageSearchSort
import dev.bipinnatus.messaging.core.domain.MessageSearchTimeRange
import dev.bipinnatus.messaging.core.domain.MessageSenderKind
import dev.bipinnatus.messaging.core.domain.SearchRepository
import dev.bipinnatus.messaging.core.domain.SearchSettings
import dev.bipinnatus.messaging.core.domain.SettingsRepository
import dev.bipinnatus.messaging.core.domain.SelfSubscription
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * 搜索屏 UI 状态(纯数据;结果行不经它,走 [results] 分页流——同会话列表的分工)。
 *
 * @property query          搜索框当前原文(VM 单向流回;不做转发义)。
 * @property subscriptions  卡号滤片的可选集(活动自身订阅;复用 [SelfSubscription])。
 * @property selectedSubIds 卡号维的选中集(空集 = 全部卡;与搜索框各维 AND 复合)。
 * @property direction      方向维(全部/收件/发件)。
 * @property timeRange      时间维(全部/近 7 天/近 30 天/自定义区间)。
 * @property types          类型维多选(空 = 全部)。
 * @property readStates     已读维多选(空 = 全部)。
 * @property senderKinds    来源维多选(空 = 全部)。
 * @property sort           当前排序(初值由搜索设置默认排序投影,见 VM 构造)。
 * @property recentSearchesEnabled 「保存最近搜索」开关投影(关时历史面整段隐藏)。
 * @property recentSearches 最近搜索词条(按最近使用逆序;开关关时恒空)。
 */
data class MessageSearchUiState(
    val query: String = "",
    val subscriptions: List<SelfSubscription> = emptyList(),
    val selectedSubIds: Set<Int> = emptySet(),
    val direction: MessageSearchDirection = MessageSearchDirection.ALL,
    val timeRange: MessageSearchTimeRange = MessageSearchTimeRange.AllTime,
    val types: Set<MessageContentKind> = emptySet(),
    val readStates: Set<MessageReadState> = emptySet(),
    val senderKinds: Set<MessageSenderKind> = emptySet(),
    val sort: MessageSearchSort = MessageSearchSort.NEWEST_FIRST,
    val recentSearchesEnabled: Boolean = true,
    val recentSearches: List<String> = emptyList(),
) {
    /** 是否已有任一可检维被激活(决定本体显示结果区还是历史面)。 */
    val facetActive: Boolean get() = toQuery().hasAnyFacet()

    /** 已生效的非默认维计数(筛选钮角标:卡/方向/时间/类型/已读/来源/排序,每维至多 1)。 */
    val activeFilterCount: Int
        get() = listOf(
            selectedSubIds.isNotEmpty(),
            direction != MessageSearchDirection.ALL,
            timeRange != MessageSearchTimeRange.AllTime,
            types.isNotEmpty(),
            readStates.isNotEmpty(),
            senderKinds.isNotEmpty(),
            sort != MessageSearchSort.NEWEST_FIRST,
        ).count { it }

    /** 当前各维合成的领域查询(与 VM 结果流同一合成点,UI 侧徽标/计数共用)。 */
    fun toQuery(): MessageSearchQuery = MessageSearchQuery(
        keywords = query,
        subIds = selectedSubIds,
        direction = direction,
        timeRange = timeRange,
        types = types,
        readStates = readStates,
        senderKinds = senderKinds,
        sort = sort,
    )
}

/**
 * 消息搜索 ViewModel(U7 + 方向 B 六维重构):六维流合流进 [SearchRepository],
 * 结果行分页流 [cachedIn] 定驻;搜索设置(保存开关/默认排序/历史词条)经
 * [SettingsRepository] 活流投影进 UI 状态。
 *
 * **流形**:
 *  - 六维状态流(query/current facet flows)+ 订阅集 + 搜索设置流合流进 uiState;
 *  - 结果流 = 六维合成 [MessageSearchQuery] → query 防抖 → 去重 →
 *    flatMapLatest 换代 → cachedIn。flatMapLatest 的"新查询立即取消旧装载"是
 *    "结果只对当前复合态生效"的承载面(ContactPickerViewModel.contactRows 同款);
 *  - 历史词条只在防抖落定的查询上记一次([recordRecentSearch] 经设置仓库落盘,
 *    保存开关关时静默跳过)——逐键不落盘,空词不落盘。
 *
 * 卡号维语义:选中集 = 该集 SIM 处理的消息(未解析 self 的历史行被排除);空集 = 全部卡。
 */
@OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
@HiltViewModel
class MessageSearchViewModel @Inject constructor(
    private val searchRepository: SearchRepository,
    conversationRepository: ConversationRepository,
    private val settingsRepository: SettingsRepository,
) : ViewModel() {

    private val query = MutableStateFlow("")

    /** 卡号维选中集(空集 = 不过滤;UI 的滤片走本方法的 toggle 语义)。 */
    private val selectedSubIds = MutableStateFlow<Set<Int>>(emptySet())

    private val direction = MutableStateFlow(MessageSearchDirection.ALL)
    private val timeRange = MutableStateFlow<MessageSearchTimeRange>(MessageSearchTimeRange.AllTime)
    private val types = MutableStateFlow<Set<MessageContentKind>>(emptySet())
    private val readStates = MutableStateFlow<Set<MessageReadState>>(emptySet())
    private val senderKinds = MutableStateFlow<Set<MessageSenderKind>>(emptySet())

    /**
     * 排序维:初值待搜索设置默认排序投影(见 init 的一次性播种);用户翻转后
     * 以用户值为准,设置流后续变化不再覆盖(显式操作优先于默认投影)。
     */
    private val sort = MutableStateFlow(MessageSearchSort.NEWEST_FIRST)
    private val sortTouched = MutableStateFlow(false)

    /** 活动卡号集(滤片条数据源;复用仓库的 B1 活动性过滤语义)。 */
    val subscriptions: StateFlow<List<SelfSubscription>> =
        conversationRepository.observeActiveSelfSubscriptions()
            .stateIn(scope = viewModelScope, started = SharingStarted.Eagerly, initialValue = emptyList())

    /** 搜索设置活流投影(保存开关/历史词条共读;默认排序只播种一次,见 [sortTouched])。 */
    private val searchSettings: StateFlow<SearchSettings> =
        settingsRepository.observeSearchSettings()
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.Eagerly,
                initialValue = SearchSettings(),
            )

    init {
        // 默认排序播种:设置流首值到达且用户未翻转排序时,投影一次。
        viewModelScope.launch {
            searchSettings.collect { settings ->
                if (!sortTouched.value) {
                    sort.value = if (settings.defaultSortDesc) {
                        MessageSearchSort.NEWEST_FIRST
                    } else {
                        MessageSearchSort.OLDEST_FIRST
                    }
                }
            }
        }
        // 历史记账:防抖落定且非空的查询记一次(与结果流同一防抖点,逐键不落盘)。
        viewModelScope.launch {
            query
                .debounce(QUERY_DEBOUNCE_MS)
                .distinctUntilChanged()
                .collect { debounced ->
                    val term = debounced.trim()
                    if (term.isNotEmpty() && searchSettings.value.saveRecentSearches) {
                        settingsRepository.recordRecentSearch(term)
                    }
                }
        }
    }

    /** 六维快照(合流中间形,逐层嵌套 combine 收口;五流以上重载只有数组形态,不走)。 */
    private data class FacetSnapshot(
        val direction: MessageSearchDirection,
        val timeRange: MessageSearchTimeRange,
        val types: Set<MessageContentKind>,
        val readStates: Set<MessageReadState>,
        val senderKinds: Set<MessageSenderKind>,
        val sort: MessageSearchSort,
    ) {
        fun toQuery(keywords: String, subIds: Set<Int>): MessageSearchQuery = MessageSearchQuery(
            keywords = keywords,
            subIds = subIds,
            direction = direction,
            timeRange = timeRange,
            types = types,
            readStates = readStates,
            senderKinds = senderKinds,
            sort = sort,
        )
    }

    private val facets: Flow<FacetSnapshot> = combine(
        direction.asStateFlow(),
        timeRange.asStateFlow(),
        types.asStateFlow(),
        readStates.asStateFlow(),
        senderKinds.asStateFlow(),
    ) { dir, range, typeSet, readSet, senderSet ->
        FacetSnapshot(dir, range, typeSet, readSet, senderSet, sort.value)
    }.let { five ->
        combine(five, sort.asStateFlow()) { snapshot, sortValue ->
            snapshot.copy(sort = sortValue)
        }
    }

    /** 搜索屏状态合流(Eagerly:滤片数据先于首帧,VM 可独立测)。 */
    val uiState: StateFlow<MessageSearchUiState> = combine(
        query.asStateFlow(),
        selectedSubIds.asStateFlow(),
        facets,
        subscriptions,
        searchSettings,
    ) { text, selected, facetSnapshot, subs, settings ->
        MessageSearchUiState(
            query = text,
            subscriptions = subs,
            selectedSubIds = selected,
            direction = facetSnapshot.direction,
            timeRange = facetSnapshot.timeRange,
            types = facetSnapshot.types,
            readStates = facetSnapshot.readStates,
            senderKinds = facetSnapshot.senderKinds,
            sort = facetSnapshot.sort,
            recentSearchesEnabled = settings.saveRecentSearches,
            recentSearches = if (settings.saveRecentSearches) settings.recentSearches else emptyList(),
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.Eagerly,
        initialValue = MessageSearchUiState(),
    )

    /**
     * 结果行分页流:六维合成 → query 防抖(仅关键词维参与防抖,空白立即放行) →
     * 去重 → 换代 → cachedIn。无可检维的组合落 [SearchRepository] 的空流契约
     * (UI 据 facetActive 显示历史面,不依赖此处两次发空)。
     */
    val results: Flow<PagingData<MessageSearchResult>> =
        combine(query.asStateFlow(), selectedSubIds.asStateFlow(), facets) { text, selected, facetSnapshot ->
            facetSnapshot.toQuery(keywords = text, subIds = selected)
        }
            .debounce { composed -> if (composed.keywords.isBlank()) 0L else QUERY_DEBOUNCE_MS }
            .distinctUntilChanged()
            .flatMapLatest { searchRepository.searchMessagesPaged(it) }
            .cachedIn(viewModelScope)

    /** 搜索框文本回写(防抖在结果流,输入显示零延迟)。 */
    fun onQueryChange(text: String) {
        query.value = text
    }

    /** 翻转一张卡号的滤片选中位(chip 语义:单片即单维,空集退回全部卡)。 */
    fun toggleSubscription(subId: Int) {
        selectedSubIds.value = selectedSubIds.value.toggle(subId)
    }

    fun setDirection(value: MessageSearchDirection) {
        direction.value = value
    }

    fun setTimeRange(value: MessageSearchTimeRange) {
        timeRange.value = value
    }

    fun toggleType(kind: MessageContentKind) {
        types.value = types.value.toggle(kind)
    }

    fun toggleReadState(state: MessageReadState) {
        readStates.value = readStates.value.toggle(state)
    }

    fun toggleSenderKind(kind: MessageSenderKind) {
        senderKinds.value = senderKinds.value.toggle(kind)
    }

    fun setSort(value: MessageSearchSort) {
        sortTouched.value = true
        sort.value = value
    }

    /** 删除一条历史词条(设置页与搜索屏共用同一落点)。 */
    fun removeRecentSearch(keyword: String) {
        viewModelScope.launch { settingsRepository.removeRecentSearch(keyword) }
    }

    /** 清空全部历史词条。 */
    fun clearRecentSearches() {
        viewModelScope.launch { settingsRepository.clearRecentSearches() }
    }

    /** 写「保存最近搜索」开关(关时设置层同步清历史,见 SettingsRepository 契约)。 */
    fun setSaveRecentSearches(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setSaveRecentSearches(enabled) }
    }

    private fun <T> Set<T>.toggle(item: T): Set<T> =
        if (item in this) this - item else this + item

    private companion object {
        /**
         * 输入防抖(LIKE 扫描以整词驱动;正文里逐键会翻倍扫描扇出,挡在源头)。
         * provenance = us,300ms 取"打破输入节拍、无感"的常见档。
         */
        const val QUERY_DEBOUNCE_MS: Long = 300L
    }
}
