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
package dev.bipinnatus.messaging.feature.conversationlist

import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.paging.compose.collectAsLazyPagingItems
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation3.runtime.EntryProviderScope
import androidx.navigation3.runtime.NavKey
import dev.bipinnatus.messaging.core.domain.ArchiveMode

/**
 * U1(phase-5)确立的 **feature 模块 Nav3 接法**(U2-U6 照抄,ADR-0004 的多模块聚合面):
 *
 *  - feature 模块**不**自建 NavDisplay/返回栈;只暴露一个 [EntryProviderScope] 扩展
 *    (`xxxEntries`),把本模块的目的地以 `entry<NavKey>` 形态挂进 DSL(`entry` 是
 *    EntryProviderScope 的 DSL 成员,navigation3-runtime 1.2.0);
 *  - **跨模块导航出参全部走回调参数**(onConversationClick 等),feature 不持有返回栈、
 *    不知道 :app 的存在——会话页是 Activity(ADR-0004 document task),点击落
 *    `UIIntents`,由 :app 的宿主桥接;
 *  - :app 侧一个 `entryProvider { conversationListEntries(...) + u2Entries(...) }`
 *    聚合全部模块,再交给单一 NavDisplay(见 :app AppNavHost);
 *
 * **ViewModel 作用域(U1 实测确立的接缝)**:nav3 1.2.0 稳定线**没有** per-entry
 * ViewModelStore 装饰器(那在未达稳定线的 androidx.lifecycle:lifecycle-viewmodel-
 * navigation3 2.12.0-alpha 里,repo 拒收 alpha),entry 内容的
 * LocalViewModelStoreOwner = Activity 级。因此 `hiltViewModel(key = 键名)` 用**键区分
 * 实例**:每个目的地一个 VM,归档模式经 [ConversationListViewModel.bind] 组合期注入
 * (`remember { }` 幂等,VM 实例与键一一绑定后不串味)。代价:VM 寿命 = Activity(离开
 * 目的地不销毁),多选态跨"离开再进入"残留——可接受的 U1 最小实现,待稳定线
 * lifecycle-viewmodel-navigation3 后换 per-entry 作用域(u1-report §3 登记)。
 *
 * @param onConversationClick 打开一个会话(旧 UIIntents.launchConversationActivity 的落点;
 *                            U2 翻转后仍为 Activity 拉起,非 Nav3 push)。
 * @param onCreateConversation 新建会话(旧 UIIntents.launchCreateNewConversationActivity
 *                            的落点,U3 前保持 legacy Activity)。
 */
fun EntryProviderScope<NavKey>.conversationListEntries(
    onConversationClick: (String) -> Unit,
    onCreateConversation: () -> Unit,
    onBack: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenArchived: () -> Unit,
    onOpenBlocked: () -> Unit,
    /** U7(message_search):顶栏搜索入口(两模式同挂;:app 读到这里 push 搜索目的地)。 */
    onOpenSearch: () -> Unit,
    /** u9 T4:垃圾箱入口(溢出菜单;:app 读到这里 push 垃圾箱目的地)。 */
    onOpenSpambox: () -> Unit,
    /** 给单选会话目的地加联系人(S10/T10.5;:app 经 UIIntents.launchAddContactActivity)。 */
    onAddContact: (String) -> Unit,
    onScrolledToNewestChanged: (Boolean) -> Unit = {},
) {
    entry<ConversationListKey> {
        val viewModel: ConversationListViewModel =
            hiltViewModel(key = "conversationlist/${ConversationListKey}")
        LaunchedEffect(viewModel) {
            viewModel.bind(ArchiveMode.ACTIVE)
        }
        val state by viewModel.uiState.collectAsStateWithLifecycle()
        val listItems = viewModel.pagedItems.collectAsLazyPagingItems()
        val swipeToDelete by viewModel.swipeToDelete.collectAsStateWithLifecycle()
        ConversationListScreen(
            state = state,
            listItems = listItems,
            archiveMode = ArchiveMode.ACTIVE,
            swipeToDelete = swipeToDelete,
            onSwipeArchive = viewModel::archiveSwiped,
            onSwipeDelete = viewModel::deleteSwiped,
            onUndoSwipeArchive = viewModel::undoArchiveSwiped,
            onConversationClick = onConversationClick,
            onCreateConversation = onCreateConversation,
            onBack = onBack,
            onOpenSettings = onOpenSettings,
            onOpenArchived = onOpenArchived,
            onOpenSearch = onOpenSearch,
            onOpenBlocked = onOpenBlocked,
            onOpenSpambox = onOpenSpambox,
            onScrolledToNewestChanged = onScrolledToNewestChanged,
            onToggleSelection = viewModel::toggleSelection,
            onArchiveSelection = viewModel::archiveSelected,
            onDeleteSelection = viewModel::deleteSelected,
            onClearSelection = viewModel::clearSelection,
            onBlockSelection = viewModel::blockSelected,
            onAddContactSelection = onAddContact,
            singleSelectedDestination = state.selectedIds.singleOrNull()
                ?.let { viewModel.selectedDestination(it) },
        )
    }
    entry<ArchivedConversationListKey> {
        val viewModel: ConversationListViewModel =
            hiltViewModel(key = "conversationlist/${ArchivedConversationListKey}")
        LaunchedEffect(viewModel) {
            viewModel.bind(ArchiveMode.ARCHIVED)
        }
        val state by viewModel.uiState.collectAsStateWithLifecycle()
        val listItems = viewModel.pagedItems.collectAsLazyPagingItems()
        val swipeToDelete by viewModel.swipeToDelete.collectAsStateWithLifecycle()
        ConversationListScreen(
            state = state,
            listItems = listItems,
            archiveMode = ArchiveMode.ARCHIVED,
            swipeToDelete = swipeToDelete,
            // 归档页滑动 = 取消归档(旧 SwipeHelper 在归档桶里即 unarchive),undo 反向。
            onSwipeUnarchive = viewModel::unarchiveSwiped,
            onSwipeDelete = viewModel::deleteSwiped,
            onUndoSwipeUnarchive = viewModel::undoUnarchiveSwiped,
            onConversationClick = onConversationClick,
            // 归档页无新建 FAB(旧 ConversationListFragment.java:223-224 归档模式隐藏)。
            onCreateConversation = {},
            onBack = onBack,
            onOpenSearch = onOpenSearch,
            onToggleSelection = viewModel::toggleSelection,
            onArchiveSelection = viewModel::archiveSelected,
            onDeleteSelection = viewModel::deleteSelected,
            onClearSelection = viewModel::clearSelection,
            onBlockSelection = viewModel::blockSelected,
            onAddContactSelection = onAddContact,
            singleSelectedDestination = state.selectedIds.singleOrNull()
                ?.let { viewModel.selectedDestination(it) },
        )
    }
}
