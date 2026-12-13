/*
 * Copyright (C) 2026 The Android Open Source Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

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
            onQueryChange = viewModel::onQueryChange,
            onTierChange = viewModel::onTierChange,
            onRowLongPress = viewModel::onRowLongPress,
            onToggleSelected = viewModel::toggleSelected,
            onSelectAll = viewModel::selectAllVisible,
            onExitSelection = viewModel::exitSelection,
            onMarkNotSpam = viewModel::markNotSpam,
            onDelete = viewModel::deleteSpamMessage,
            onBatchRestore = viewModel::markNotSpamBatch,
            onBatchDelete = viewModel::deleteSpamBatch,
            onRetry = viewModel::retry,
            onBack = onBack,
        )
    }
}
