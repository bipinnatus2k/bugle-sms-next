package dev.bipinnatus.messaging.feature.spambox

import androidx.compose.runtime.getValue
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation3.runtime.EntryProviderScope
import androidx.navigation3.runtime.NavKey

/**
 * u9 T4 的 feature 模块 Nav3 接法(messageSearchEntries 同构;feature 不自建返回栈,
 * 出参全走回调):[SpamboxScreen] 无形态参数,VM 即开即用(hiltViewModel(key) 以键
 * 区分实例,ConversationListEntries KDoc 的同一条接缝)。
 *
 * @param onBack 离开垃圾箱屏(返回栈 pop 由 :app 宿主接线完成)。
 */
fun EntryProviderScope<NavKey>.spamboxEntries(
    onBack: () -> Unit,
) {
    entry<SpamboxKey> {
        val viewModel: SpamboxViewModel =
            hiltViewModel(key = "spambox/$SpamboxKey")
        val state by viewModel.uiState.collectAsStateWithLifecycle()
        SpamboxScreen(
            state = state,
            onMarkNotSpam = viewModel::markNotSpam,
            onDelete = viewModel::deleteSpamMessage,
            onBack = onBack,
        )
    }
}
