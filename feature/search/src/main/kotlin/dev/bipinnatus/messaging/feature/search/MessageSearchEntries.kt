package dev.bipinnatus.messaging.feature.search

import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation3.runtime.EntryProviderScope
import androidx.navigation3.runtime.NavKey
import androidx.paging.compose.collectAsLazyPagingItems
import androidx.compose.runtime.getValue

/**
 * U7 的 feature 模块 Nav3 接法(U1 三件套的同构追加;feature 不自建返回栈,跨模块
 * 出参全走回调参数——feature 不知道 :app 的存在):
 *
 *  - `:app` 在 entryProvider 里拼 [messageSearchEntries](AppNavHost 同款聚合点),
 *    [onOpenResult] 落会话页 Activity 拉起 + 锚消息定位(U7-b:携锚消息 extra,
 *    ADR-0004 document task),不在本栈 push;
 *  - ViewModel 作用域:nav3 1.2.0 无 per-entry ViewModelStore,hiltViewModel(key) 以
 *    键区分实例(ConversationListEntries KDoc 的同一条接缝);搜索屏无 bind 形态参数,
 *    VM 即开即用。
 *
 * @param onOpenResult 打开一条命中消息所属的会话并锚定该消息(两参 = 会话 id + 锚消
 *                     息 id;:app → UIIntents 拉起会话 Activity,返回手势仍回搜索结果)。
 * @param onBack       离开搜索屏(返回栈 pop 由 :app 的宿主接线完成)。
 */
fun EntryProviderScope<NavKey>.messageSearchEntries(
    onOpenResult: (conversationId: String, messageId: String) -> Unit,
    onBack: () -> Unit,
    /** 空态底部「搜索设置」入口落点(:app 拉起设置页搜索分组;默认空转,旧接线零改动)。 */
    onOpenSearchSettings: () -> Unit = {},
) {
    entry<MessageSearchKey> {
        val viewModel: MessageSearchViewModel =
            hiltViewModel(key = "messagesearch/${MessageSearchKey}")
        val state by viewModel.uiState.collectAsStateWithLifecycle()
        val results = viewModel.results.collectAsLazyPagingItems()
        MessageSearchScreen(
            state = state,
            results = results,
            onQueryChange = viewModel::onQueryChange,
            onToggleSubscription = viewModel::toggleSubscription,
            onDirectionChange = viewModel::setDirection,
            onTimeRangeChange = viewModel::setTimeRange,
            onToggleType = viewModel::toggleType,
            onToggleReadState = viewModel::toggleReadState,
            onToggleSenderKind = viewModel::toggleSenderKind,
            onSortChange = viewModel::setSort,
            onOpenResult = onOpenResult,
            onBack = onBack,
            onOpenSearchSettings = onOpenSearchSettings,
            onRemoveRecentSearch = viewModel::removeRecentSearch,
            onClearRecentSearches = viewModel::clearRecentSearches,
        )
    }
}
