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

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.bipinnatus.messaging.core.domain.ArchiveMode
import dev.bipinnatus.messaging.core.domain.ConversationDeletion
import dev.bipinnatus.messaging.core.domain.ConversationListItem
import dev.bipinnatus.messaging.core.domain.ConversationRepository
import dev.bipinnatus.messaging.core.domain.SyncService
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * 会话列表 UI 状态(无渲染字段,纯数据)。
 *
 * @property isLoading   首帧流未回(首订阅尚未发出)——列表显示加载位而非空态,
 *                       防止"库还在打开"被误画成"没有会话"。
 * @property items       列表行(数据库流,sort_timestamp DESC)。
 * @property selectedIds 多选选中集(空 = 非多选态)。
 * @property initialSyncPending 首次同步仍未完成(last_sync_time 仍为哨兵)——空态显示
 *                       "正在加载对话…"占位而非"没有会话"(S6 真机修复:legacy
 *                       ConversationListFragment.updateEmptyListUi:351-368 的首同步分支,
 *                       首启大历史量下其缺席表现为无提示白屏)。
 */
data class ConversationListUiState(
    val isLoading: Boolean = false,
    //TODO: 性能优化，应当使用paging懒加载
    val items: List<ConversationListItem> = emptyList(),
    val selectedIds: Set<String> = emptySet(),
    val initialSyncPending: Boolean = false,
) {
    /** 是否处于多选态(选中集非空;旧 isInConversationListSelectMode 的领域化)。 */
    val selectionMode: Boolean get() = selectedIds.isNotEmpty()
}

/**
 * 会话列表 ViewModel(U1;U2-U6 的 Hilt VM 模式样板:@HiltViewModel + StateFlow +
 * 操作落 [ConversationRepository])。
 *
 * **架构注记(接缝)**:本 VM 预期**每个 Nav3 目的地一个实例**——NavDisplay 的默认
 * ViewModelStore 装饰器为每个 entry 提供独立 ViewModelStoreOwner,hiltViewModel() 在
 * entry 内容里即作用域到该 entry(官方 Nav3 文档;u1-report §3 登记)。因此 ACTIVE 与
 * ARCHIVED 两个目的地各持一份 VM,归档模式在 entry 内容处以 [bind] 注入(组合期一次性)。
 *
 * **交互语义对齐 legacy**:点击/长按路由(AbstractConversationListActivity.onConversationClick,
 * AbstractConversationListActivity.java:229-252)——长按总是进/翻多选;非多选态的普通点击
 * = 打开会话(回调导航,不进 VM);多选态的普通点击 = 翻选中。多选动作 = 归档/取消归档/
 * 删除(旧 MultiSelectActionModeCallback 的 action_archive/action_unarchive/action_delete)。
 */
@HiltViewModel
class ConversationListViewModel @Inject constructor(
    private val repository: ConversationRepository,
    syncService: SyncService,
) : ViewModel() {

    /** 归档过滤(entry 内容组合期经 [bind] 注入,一次成型)。 */
    private val archiveMode = MutableStateFlow(ArchiveMode.ACTIVE)

    /** 多选选中集(U1 就地收放;导航栈级持久化可后置)。StateFlow 面暴露供测试/顶栏直读。 */
    private val _selectedIds = MutableStateFlow<Set<String>>(emptySet())
    val selectedIds: StateFlow<Set<String>> = _selectedIds

    /**
     * 最新一次发出的列表行(deleteSelected 的参数来源)。**必须与 UI 订阅解耦**:多选
     * 动作可能在 StateFlow 尚无订阅者(stateIn 初始值)时到达;Eagerly 启动 + 此缓存保证
     * 操作读到的 items 与屏幕一致。
     */
    private var latestItems: List<ConversationListItem> = emptyList()

    /**
     * 列表 UI 状态流:归档过滤 → 仓库列表 Flow(X3 Room,数据库提交自动重放)与选中集
     * 合流。**Eagerly**(非 WhileSubscribed):VM 的操作入口(deleteSelected)读取
     * [latestItems],不得依赖 UI 是否正在订阅([ConversationListUiState.isLoading] 的
     * 初始加载位仍按首帧语义工作)。
     */
    /** 首次同步未完成的活流(SyncService.observeInitialSyncPending;空态占位的真值源)。 */
    private val initialSyncPending = syncService.observeInitialSyncPending()
        .stateIn(scope = viewModelScope, started = SharingStarted.Eagerly, initialValue = false)

    @OptIn(ExperimentalCoroutinesApi::class)
    val uiState: StateFlow<ConversationListUiState> =
        combine(
            archiveMode.flatMapLatest { mode -> repository.observeConversationListItems(mode) },
            _selectedIds,
            initialSyncPending,
        ) { items, selection, syncPending ->
            latestItems = items
            ConversationListUiState(items = items, selectedIds = selection, initialSyncPending = syncPending)
        }.stateIn(
            scope = viewModelScope,
            started = SharingStarted.Eagerly,
            initialValue = ConversationListUiState(isLoading = true),
        )

    /** entry 内容组合期注入归档过滤(幂等;只允许首组组合前调用)。 */
    fun bind(mode: ArchiveMode) {
        archiveMode.value = mode
    }

    /**
     * 翻转一个会话的选中位(长按/多选态点击统一入口)。选中集变空即自然退出多选态
     * (旧 exitMultiSelectState 的语义收敛为"选中集为空 = 非多选")。
     */
    fun toggleSelection(conversationId: String) {
        val current = _selectedIds.value
        _selectedIds.value = if (conversationId in current) current - conversationId else current + conversationId
    }

    /** 退出多选态(清空选中;旧 onActionBarHome / onBackPressed 的对应物)。 */
    fun clearSelection() {
        _selectedIds.value = emptySet()
    }

    /**
     * 归档/取消归档选中会话。旧码逐会话调 archive/unarchive
     * (AbstractConversationListActivity.onActionBarArchive:146-157 的循环,不做合并),
     * 语义照旧。[isToArchive] = true 归档,false 取消归档(归档页里即返回列表桶)。
     */
    fun archiveSelected(isToArchive: Boolean) {
        val ids = _selectedIds.value
        viewModelScope.launch {
            ids.forEach { id ->
                if (isToArchive) repository.archiveConversation(id) else repository.unarchiveConversation(id)
            }
        }
        _selectedIds.value = emptySet()
    }

    /**
     * 删除选中会话。cutoff 逐条目取**选中时刻的 sort_timestamp**(旧
     * AbstractConversationListActivity.onActionBarDelete:132-140;零漂移锚点,见
     * [ConversationDeletion])。
     */
    fun deleteSelected() {
        val selected = latestItems.filter { it.id in _selectedIds.value }
        viewModelScope.launch {
            repository.deleteConversations(
                selected.map { ConversationDeletion(it.id, it.timestamp) },
            )
        }
        _selectedIds.value = emptySet()
    }
}
