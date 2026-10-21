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
import androidx.paging.PagingData
import androidx.paging.cachedIn
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.bipinnatus.messaging.core.domain.ArchiveMode
import dev.bipinnatus.messaging.core.domain.ConversationDeletion
import dev.bipinnatus.messaging.core.domain.ConversationListItem
import dev.bipinnatus.messaging.core.domain.ConversationRepository
import dev.bipinnatus.messaging.core.domain.SettingsRepository
import dev.bipinnatus.messaging.core.domain.SyncService
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * 会话列表 UI 状态(无渲染字段,纯数据;S10/T10.1 起行数据面迁往分页流——行列表由
 * [ConversationListViewModel.pagedItems] 的 LazyPagingItems 承载,本状态只留选中/同步位)。
 *
 * @property selectedIds 多选选中集(空 = 非多选态)。
 * @property initialSyncPending 首次同步仍未完成(last_sync_time 仍为哨兵)——空态显示
 *                       "正在加载对话…"占位而非"没有会话"(S6 真机修复:legacy
 *                       ConversationListFragment.updateEmptyListUi:351-368 的首同步分支,
 *                       首启大历史量下其缺席表现为无提示白屏)。
 * @property removedIds 乐观移除集(见 [ConversationListViewModel] 的 `_removedIds`):
 *                       已发起归档/取消归档/删除、但分页失效尚未落地的行,Screen 立即过滤,
 *                       不等异步刷新。
 */
data class ConversationListUiState(
    val selectedIds: Set<String> = emptySet(),
    val initialSyncPending: Boolean = false,
    val removedIds: Set<String> = emptySet(),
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
 *
 * **分页(S10/T10.1)**:列表行走 [ConversationRepository.observeConversationListItemsPaged]
 * (conversation_list_view 同查询,页窗口在 DAO 层 LIMIT/OFFSET),[cachedIn] 保证
 * 配置/重订阅不重置分页;行全量在分页下不可得,故多选动作的行参数(删除 cutoff、拉黑
 * destination)改为**选中时刻快照**采集(见 [_selectedRows])。
 */
@HiltViewModel
class ConversationListViewModel @Inject constructor(
    private val repository: ConversationRepository,
    syncService: SyncService,
    private val settings: SettingsRepository,
) : ViewModel() {

    /** 归档过滤(entry 内容组合期经 [bind] 注入,一次成型)。 */
    private val archiveMode = MutableStateFlow(ArchiveMode.ACTIVE)

    /**
     * 多选选中行快照:id → 选中时刻的行尾迹。分页后列表全量不可得(旧行缓存
     * latestItems 依赖全量 Flow,已不可行),故动作所需字段在**选中时刻**捕获:
     * timestamp = 删除 cutoff(零漂移锚点),destination = 拉黑目标(单选)。
     */
    private data class SelectionSnapshot(
        val timestamp: Long,
        val destination: String?,
    )

    private val _selectedRows = MutableStateFlow<Map<String, SelectionSnapshot>>(emptyMap())

    /**
     * 乐观移除集(归档/取消归档/删除已发起、分页失效尚未落地的行 id)。兜住两个事实:
     *  (a) 写库是异步的,`pagedItems` 失效重放存在延迟(见
     *      `RoomConversationRepository.archiveConversation` 的事务修复注);
     *  (b) 手势 `reset()`/snackbar 只改手势位,不会让行消失——必须经由可观测状态驱动重组。
     * Screen 据此立即过滤行;undo 从本集移除(行回归);[bind](重入目的地)清空,避免
     * 跨目的地的陈旧隐藏(如归档页取消归档后回主列表仍被隐藏)。
     */
    private val _removedIds = MutableStateFlow<Set<String>>(emptySet())

    /** 多选选中集(StateFlow 面暴露供测试/顶栏直读)。 */
    val selectedIds: StateFlow<Set<String>> = _selectedRows
        .map { it.keys }
        .stateIn(scope = viewModelScope, started = SharingStarted.Eagerly, initialValue = emptySet())

    /**
     * 列表行分页流:归档过滤 → 仓库分页 Flow(X3 同查询 + LIMIT/OFFSET 窗口)。
     * [cachedIn](viewModelScope)使 UI 重订阅/旋转不重置分页游标。
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    val pagedItems: Flow<PagingData<ConversationListItem>> =
        archiveMode
            .flatMapLatest { mode -> repository.observeConversationListItemsPaged(mode) }
            .cachedIn(viewModelScope)

    /**
     * 右滑删除偏好活流(S10/T10.6):默认双滑 = 归档;开启 → 右滑 = 删除,左滑仍归档。
     * DataStore 活流,设置页切换即时生效。
     */
    val swipeToDelete: StateFlow<Boolean> = settings.observeSwipeToDelete()
        .stateIn(scope = viewModelScope, started = SharingStarted.Eagerly, initialValue = false)

    /** 首次同步未完成的活流(SyncService.observeInitialSyncPending;空态占位的真值源)。 */
    private val initialSyncPending = syncService.observeInitialSyncPending()
        .stateIn(scope = viewModelScope, started = SharingStarted.Eagerly, initialValue = false)

    /** 列表 UI 状态流:选中集 + 首同步位 + 乐观移除集合流(Eagerly,操作入口不依赖 UI 订阅)。 */
    val uiState: StateFlow<ConversationListUiState> = combine(
        selectedIds,
        initialSyncPending,
        _removedIds,
    ) { selection, syncPending, removed ->
        ConversationListUiState(
            selectedIds = selection,
            initialSyncPending = syncPending,
            removedIds = removed,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.Eagerly,
        initialValue = ConversationListUiState(),
    )

    /** entry 内容组合期注入归档过滤(幂等;只允许首组组合前调用)。重入目的地清乐观移除集。 */
    fun bind(mode: ArchiveMode) {
        archiveMode.value = mode
        _removedIds.value = emptySet()
    }

    /**
     * 翻转一个会话的选中位(长按/多选态点击统一入口;S10/T10.1 起携带整行——选中时刻
     * 捕获删除 cutoff 与拉黑 destination)。选中集变空即自然退出多选态。
     */
    fun toggleSelection(id: String,timestamp: Long,otherParticipantNormalizedDestination: String?) {
        val current = _selectedRows.value
        _selectedRows.value =
            if (id in current) {
                current - id
            } else {
                current + (
                    id to SelectionSnapshot(
                        timestamp = timestamp,
                        destination = otherParticipantNormalizedDestination,
                    )
                    )
            }
    }

    /** 退出多选态(清空选中;旧 onActionBarHome / onBackPressed 的对应物)。 */
    fun clearSelection() {
        _selectedRows.value = emptyMap()
    }

    /** 选中行的拉黑目标快照(S10/T10.5 拉黑动作接线;选中时刻捕获,非列表现查)。 */
    fun selectedDestination(conversationId: String): String? =
        _selectedRows.value[conversationId]?.destination

    /**
     * 归档/取消归档选中会话。旧码逐会话调 archive/unarchive
     * (AbstractConversationListActivity.onActionBarArchive:146-157 的循环,不做合并),
     * 语义照旧。[isToArchive] = true 归档,false 取消归档(归档页里即返回列表桶)。
     */
    fun archiveSelected(isToArchive: Boolean) {
        val ids = _selectedRows.value.keys
        if (ids.isNotEmpty()) {
            _removedIds.value = _removedIds.value + ids
        }
        viewModelScope.launch {
            ids.forEach { id ->
                if (isToArchive) repository.archiveConversation(id) else repository.unarchiveConversation(id)
            }
        }
        _selectedRows.value = emptyMap()
    }

    /**
     * 拉黑单选会话的目的地(S10/T10.5;旧 select_menu action_block 的多选工具条对应物):
     * 走 setDestinationBlocked(S12 起仓库 Room 直写,联动归档语义零漂移)。
     * 仅单选生效(选中数 ≠ 1 静默忽略,单选门同时在顶栏灰置);消费后清空选中。
     */
    fun blockSelected() {
        val single = _selectedRows.value.entries.singleOrNull() ?: return
        val destination = single.value.destination ?: return
        viewModelScope.launch {
            repository.setDestinationBlocked(
                destination = destination,
                blocked = true,
                conversationId = single.key,
            )
        }
        _selectedRows.value = emptyMap()
    }

    /** 单会话滑动归档(S10/T10.6;屏幕侧带 undo snackbar,撤销走 [undoArchiveSwiped])。
     *  记入乐观移除集:立刻把行从列表过滤掉,不等异步写+分页失效。 */
    fun archiveSwiped(conversationId: String) {
        _removedIds.value = _removedIds.value + conversationId
        viewModelScope.launch { repository.archiveConversation(conversationId) }
    }

    /** 滑动归档的撤销(undo snackbar 动作 → 旧 action_unarchive 同一委托面)。行回归列表。 */
    fun undoArchiveSwiped(conversationId: String) {
        _removedIds.value = _removedIds.value - conversationId
        viewModelScope.launch { repository.unarchiveConversation(conversationId) }
    }

    /**
     * 单会话滑动取消归档(归档页;滑动语义随归档桶翻转——旧 SwipeHelper 在归档桶里
     * 即 unarchive,屏幕侧带 undo snackbar,撤销走 [undoUnarchiveSwiped])。记入乐观移除集。
     */
    fun unarchiveSwiped(conversationId: String) {
        _removedIds.value = _removedIds.value + conversationId
        viewModelScope.launch { repository.unarchiveConversation(conversationId) }
    }

    /** 滑动取消归档的撤销(undo snackbar 动作 → 旧 action_archive 同一委托面)。行回归列表。 */
    fun undoUnarchiveSwiped(conversationId: String) {
        _removedIds.value = _removedIds.value - conversationId
        viewModelScope.launch { repository.archiveConversation(conversationId) }
    }

    /** 单会话滑动删除(S10/T10.6;cutoff = 行 timestamp,同多选删除口径)。记入乐观移除集。 */
    fun deleteSwiped(id: String, timestamp: Long) {
        _removedIds.value = _removedIds.value + id
        viewModelScope.launch {
            repository.deleteConversations(
                listOf(ConversationDeletion(id, timestamp)),
            )
        }
    }

    /**
     * 删除选中会话。cutoff 逐条目取**选中时刻的 sort_timestamp**(旧
     * AbstractConversationListActivity.onActionBarDelete:132-140;零漂移锚点,见
     * [ConversationDeletion])——分页下取自选中快照而非列表全量。
     */
    fun deleteSelected() {
        val selected = _selectedRows.value
        if (selected.isNotEmpty()) {
            _removedIds.value = _removedIds.value + selected.keys
        }
        viewModelScope.launch {
            repository.deleteConversations(
                selected.map { (id, snapshot) -> ConversationDeletion(id, snapshot.timestamp) },
            )
        }
        _selectedRows.value = emptyMap()
    }
}
