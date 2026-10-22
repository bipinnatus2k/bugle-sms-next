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

import android.text.format.DateUtils
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Archive
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Create
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.Unarchive
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxDefaults
import androidx.compose.material3.SwipeToDismissBoxState
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.paging.LoadState
import androidx.paging.compose.LazyPagingItems
import androidx.paging.compose.itemKey
import dev.bipinnatus.messaging.core.chatui.AvatarStack
import dev.bipinnatus.messaging.core.chatui.ChatAvatarSpec
import dev.bipinnatus.messaging.core.designsystem.BugleTheme
import dev.bipinnatus.messaging.core.designsystem.MessagingAvatarSize
import dev.bipinnatus.messaging.core.domain.ArchiveMode
import dev.bipinnatus.messaging.core.domain.ArchiveMode.ACTIVE
import dev.bipinnatus.messaging.core.domain.ArchiveMode.ARCHIVED
import dev.bipinnatus.messaging.core.domain.AvatarTile
import dev.bipinnatus.messaging.core.domain.ConversationListItem
import dev.bipinnatus.messaging.core.domain.avatarTilesOf
import kotlinx.coroutines.launch

/** 滑动触发阈值(56dp;同 m3 SwipeToDismissBoxDefaults.positionalThreshold 的默认)。 */
private val SwipeThreshold = 56.dp

/** dispatchSwipe 方向哨兵:1 = 右滑(StartToEnd),-1 = 左滑(EndToStart)。 */
private const val SwipeStartToEnd = 1
private const val SwipeEndToStart = -1

/** 滑动链路真机诊断日志 tag(`adb logcat -s ConvListSwipe`)。 */
internal const val SwipeLogTag = "ConvListSwipe"

/**
 * 会话列表屏(U1;U2-U6 的 Screen 模式样板:**无状态 + 全回调**——数据经 [state] 进,
 * 导航/操作经回调出,ViewModel 与 Nav3 都在 entryProvider 装配层,本文件零依赖,纯
 * Compose 测试友好)。
 *
 * **行为对齐 legacy(锚点见各处)**;UX 允许 M3 重设计,非像素复刻:
 *  - 列表 = LazyColumn 卡片(旧 RecyclerView + ConversationListItemView);
 *  - 行内:头像(名字首字)/ 标题(会话名,缺省落号码)/ 摘要(草稿优先替换,
 *    旧 ConversationListItemView.java:97-106/237-238 取数分支)/ 时间 / 未读点
 *    (!isRead && !showDraft,旧 :194)/ 失败图标(isFailed 四态,旧 getIsFailedStatus);
 *  - 长按进多选、多选态点击翻选、顶栏归档/取消归档/删除
 *    (AbstractConversationListActivity.java:229-252 + MultiSelectActionModeCallback);
 *  - FAB 仅未归档模式且非多选态(旧 ConversationListFragment.java:223-229);
 *  - 空态文案三分支:首同步未完 → "正在加载对话…"(旧 updateEmptyListUi :351-368;
 *    S6 真机修复——首启大历史量下缺席该占位表现为无提示白屏)/归档/普通;
 *    S10/T10.1 起加载/空判定取分页 loadState(refresh Loading 且无行 = 加载位;
 *    refresh NotLoading 且无行 = 真空态——分页代际切换期间旧行持续可见,不闪空态)。
 *  - 滑动删除/归档手势(S10/T10.6;2026-10-10 起 hand-rolled 自绘,见 ConversationListEntry 注)。
 */
@Composable
fun ConversationListScreen(
    modifier: Modifier = Modifier,
    state: ConversationListUiState,
    /** 列表行分页数据(S10/T10.1;由 VM 的 pagedItems 经 collectAsLazyPagingItems 送入)。 */
    listItems: LazyPagingItems<ConversationListItem>,
    archiveMode: ArchiveMode,
    onConversationClick: (String) -> Unit,
    onCreateConversation: () -> Unit,
    onBack: () -> Unit,
    onOpenSettings: () -> Unit = {},
    onOpenArchived: () -> Unit = {},
    onOpenBlocked: () -> Unit = {},
    /** 翻选回调携带整行(VM 在选中时刻捕获 cutoff/destination 快照,分页下全量不可得)。 */
    onToggleSelection: (String, Long, String?) -> Unit,
    onArchiveSelection: (Boolean) -> Unit,
    onDeleteSelection: () -> Unit,
    onClearSelection: () -> Unit,
    /** 拉黑选中(S10/T10.5;单选门,VM blockSelected → setDestinationBlocked)。 */
    onBlockSelection: () -> Unit = {},
    /** 给单选会话的目的地加联系人(S10/T10.5;:app 经 UIIntents.launchAddContactActivity)。 */
    onAddContactSelection: (String) -> Unit = {},
    /** 单选会话的拉黑/加联系人目的地(选中快照;null = 非单选或行无目的地 → 动作灰置)。 */
    singleSelectedDestination: String? = null,
    /** 右滑删除偏好(S10/T10.6;默认双滑 = 归档,开启 → 右滑 = 删除)。 */
    swipeToDelete: Boolean = false,
    /** 单行滑动手势(已绕过 selectionMode 门):归档 / 取消归档 / 删除 / 撤销。
     * 归档对、取消归档对分别按 [archiveMode] 生效(ACTIVE 页滑 = 归档,ARCHIVED 页滑 =
     * 取消归档,undo 反向);删除仅在 swipeToDelete 偏好开启的右滑生效。 */
    onSwipeArchive: (id: String) -> Unit = {},
    onSwipeUnarchive: (id: String) -> Unit = {},
    onSwipeDelete: (id: String, timestamp: Long) -> Unit,
    onUndoSwipeArchive: (String) -> Unit = {},
    onUndoSwipeUnarchive: (String) -> Unit = {},
    /** 列表是否停在最新(旧 ConversationListData.setScrolledToNewestConversation;S4 对齐修复)。 */
    onScrolledToNewestChanged: (Boolean) -> Unit = {},
) {
    // S6 真机修复:离开列表(宿主 onPause,如进调试页/切走)必须复位"停在最新"标志——
    // 旧 ConversationListFragment.onPause(:262-266)逐次复位;缺席时标志滞留 true,
    // 通知守卫 isNewMessageObservable 恒真,后续消息的系统通知被吞。
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE) {
                onScrolledToNewestChanged(false)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    BackHandler {
        if (state.selectionMode) {
            onClearSelection.invoke()
        } else {
            onBack.invoke()
        }
    }

    // S10/T10.6:滑动归档/取消归档的 undo snackbar(旧 SwipeConversationUndo 的
    // SnackbarManager 语义,Material3 Snackbar 承载)。挂屏幕级 scope——归档后行会被
    // 分页移除,行级 scope 随行销毁,undo 窗口会被连带取消。
    val snackbarHostState = remember { SnackbarHostState() }
    val snackbarScope = rememberCoroutineScope()
    val swipeArchivedText = stringResource(R.string.conversation_list_swipe_archived)
    val swipeUnarchivedText = stringResource(R.string.conversation_list_swipe_unarchived)
    val undoText = stringResource(R.string.conversation_list_action_undo)

    fun showSwipeFeedback(
        id: String,
        message: String,
        actionText: String = undoText,
        duration: SnackbarDuration = SnackbarDuration.Short,
        onUndo: (String) -> Unit = {},
        onExecute: (String) -> Unit = {},
    ) {
        snackbarScope.launch {
            val result = snackbarHostState.showSnackbar(
                message = message,
                actionLabel = actionText,
                duration = duration,
            )
            if (result == SnackbarResult.ActionPerformed) {
                onUndo(id)
            } else {
                onExecute(id)
            }
        }
    }

    val listState = rememberLazyListState()
    val scrolledToNewestState = remember { derivedStateOf { listState.firstVisibleItemIndex == 0 } }
    Scaffold(
        modifier = modifier.testTag("conversation_list_root"),
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            // S10/T10.5:补上被注释的选择模式 guard——多选态 = 选择工具条(归档/删除/
            // 拉黑/加联系人,旧 res/menu/conversation_list_fragment_select_menu.xml 的
            // action 全集);常态 = 标题 + 归档/屏蔽/设置溢出菜单。
            AnimatedVisibility(state.selectionMode) {
                SelectionTopBar(
                    archiveMode = archiveMode,
                    selectedCount = state.selectedIds.size,
                    onArchive = onArchiveSelection,
                    onDelete = onDeleteSelection,
                    onBlock = onBlockSelection,
                    onAddContact = onAddContactSelection,
                    onClear = onClearSelection,
                    singleSelectedDestination = singleSelectedDestination,
                )
            }
            AnimatedVisibility(!state.selectionMode) {
                ListTopBar(
                    archiveMode = archiveMode,
                    onBack = onBack,
                    onOpenArchived = onOpenArchived,
                    onOpenBlocked = onOpenBlocked,
                    onOpenSettings = onOpenSettings,
                )
            }
        },
        floatingActionButton = {

            if (archiveMode == ArchiveMode.ACTIVE) {
                if (state.selectionMode) {


                } else {
                    ExtendedFloatingActionButton(
                        onClick = onCreateConversation,
                        modifier = Modifier.testTag("conversation_list_fab"),
                        text = { Text(stringResource(R.string.conversation_list_new_conversation)) },
                        icon = {
                            Icon(
                                Icons.Filled.Create,
                                stringResource(R.string.conversation_list_new_conversation)
                            )
                        },
                        expanded = scrolledToNewestState.value
                    )
                }

            }
        },
    ) { padding ->
        val refreshLoading = listItems.loadState.refresh is LoadState.Loading
        when {
            // 分页代际切换(refresh Loading)期间旧行持续可见(paging presenter 行为),
            // 只在"无行可画"时才落空态/加载位,避免每次库写闪空。
            listItems.itemCount == 0 -> EmptyList(
                archiveMode = archiveMode,
                initialSyncPending = state.initialSyncPending || refreshLoading,
                modifier = Modifier.padding(padding),
            )

            else -> {
                // S4 对齐修复:旧列表经 ConversationListData.setScrolledToNewestConversation
                // (:200-209)持续维护"停在最新"标志(DESC 列表 index 0 可见 = 最新),
                // 通知守卫 isNewMessageObservable 与接收自动 seen 都依赖它;置 true 时
                // 旧码顺带 handleMessagesSeen(可见即已见),由 :app 接线方负责。
                LaunchedEffect(scrolledToNewestState.value) {
                    onScrolledToNewestChanged(scrolledToNewestState.value)
                }
                    LazyColumn(
                        state = listState,
                        modifier = Modifier
                            .padding(padding)
                            .fillMaxSize()
                            .testTag("conversation_list"),
                    ) {
                        items(
                            count = listItems.itemCount,
                            key = listItems.itemKey { it.id },
                        ) { index ->
                            // 占位符已关闭,行瞬时空窗(refresh 代际切换)时跳过渲染。
                            val item = listItems[index] ?: return@items
                            // 乐观移除(VM removedIds):已发起归档/取消归档/删除、但分页
                            // 失效尚未落地的行立即不渲染——滑动/多选动作即时可见,不等异步刷新
                            // (见 ConversationListViewModel._removedIds)。
                            if (item.id in state.removedIds) return@items
                            ConversationListEntry(
                                item = item,
                                selected = item.id in state.selectedIds,
                                swipeable = !state.selectionMode,
                                startToEndAction = SwipeAction.Delete(),
                                endToStartAction = if (archiveMode == ARCHIVED) SwipeAction.Unarchive() else SwipeAction.Archive(),
                                onSwipeLeftToRight = { id, timestamp ->
                                    showSwipeFeedback(
                                        id = id,
                                        message = "你要删除对话 $id 吗？该操作不可撤销！",
                                        duration = SnackbarDuration.Indefinite,
                                        actionText = undoText,
                                        onExecute = {
                                            onSwipeDelete(id, timestamp)
                                        })
                                },
                                onSwipeRightToLeft = { id ->
                                    when (archiveMode) {
                                        ACTIVE -> {
                                            onSwipeArchive(id)
                                            showSwipeFeedback(
                                                id,
                                                swipeArchivedText,
                                                onUndo = onUndoSwipeArchive
                                            )
                                        }

                                        ARCHIVED -> {
                                            onSwipeUnarchive(id)
                                            showSwipeFeedback(
                                                id,
                                                swipeUnarchivedText,
                                                onUndo = onUndoSwipeUnarchive
                                            )
                                        }
                                    }

                                },
                                onClick = {
                                    // 点击路由语义照旧(AbstractConversationListActivity.java:229-252):
                                    // 多选态点击 = 翻选;否则 = 打开会话(回调导航,旧 UIIntents
                                    // .launchConversationActivity 的落点,由 :app 接)。
                                    if (state.selectionMode) {
                                        onToggleSelection(
                                            item.id,
                                            item.timestamp,
                                            item.otherParticipantNormalizedDestination
                                        )
                                    } else {
                                        onConversationClick(item.id)
                                    }
                                },
                                onLongClick = {
                                    onToggleSelection(
                                        item.id,
                                        item.timestamp,
                                        item.otherParticipantNormalizedDestination
                                    )
                                },
                            )
                        }
                    } // LazyColumn
            } // else ->(块)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ListTopBar(
    archiveMode: ArchiveMode,
    onBack: () -> Unit,
    onOpenArchived: () -> Unit,
    onOpenBlocked: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    TopAppBar(
        title = {
            when (archiveMode) {
                ACTIVE -> Text("Messaging")
                ARCHIVED -> Text(stringResource(R.string.archived_list_title))
            }
        },
        navigationIcon = {
            // 归档页是子屏(旧 ArchivedConversationListFragment 有 up 导航):给返回箭头。
            if (archiveMode == ARCHIVED) {
                IconButton(onClick = onBack) {
                    Icon(
                        Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = stringResource(
                            R.string.conversation_list_action_back,
                        ),
                    )
                }
            }
        },
        actions = {
            // 归档页无 action 菜单(查看归档/屏蔽/设置是主列表的入口,子屏不重复挂;
            // 返回即回主列表)。
            if (archiveMode == ACTIVE) {
                var menuOpen by remember { mutableStateOf(false) }
                IconButton(
                    onClick = { menuOpen = true },
                    modifier = Modifier.testTag("conversation_list_overflow_menu"),
                ) {
                    Icon(imageVector = Icons.Default.MoreVert, contentDescription = "更多选项")
                }
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    DropdownMenuItem(
                        text = {
                            Text(
                                stringResource(
                                    R.string.conversation_list_action_show_archived,
                                )
                            )
                        },
                        onClick = { menuOpen = false; onOpenArchived() },
                    )
                    DropdownMenuItem(
                        text = {
                            Text(
                                stringResource(
                                    R.string.conversation_list_action_show_blocked_contacts,
                                )
                            )
                        },
                        onClick = { menuOpen = false; onOpenBlocked() },
                    )
                    DropdownMenuItem(
                        text = {
                            Text(
                                stringResource(
                                    R.string.conversation_list_action_settings,
                                )
                            )
                        },
                        onClick = { menuOpen = false; onOpenSettings() },
                    )
                }
            }
        },
    )
}

/**
 * 多选态顶栏(S10/T10.5 对照旧 select_menu 全集):归档(ACTIVE)/取消归档(ARCHIVED)/
 * 删除对任意选中集生效;拉黑/加联系人为**单选启用**(选中数 = 1 且行有目的地,旧
 * MultiSelectActionModeCallback 的 onPrepareActionMode 同门槛)。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SelectionTopBar(
    archiveMode: ArchiveMode,
    selectedCount: Int,
    onArchive: (Boolean) -> Unit,
    onDelete: () -> Unit,
    onBlock: () -> Unit,
    onAddContact: (String) -> Unit,
    onClear: () -> Unit,
    singleSelectedDestination: String?,
) {
    TopAppBar(
        title = {
            Text(stringResource(R.string.conversation_list_selection_title, selectedCount))
        },
        navigationIcon = {
            IconButton(onClick = onClear) {
                Icon(
                    Icons.Filled.Close,
                    contentDescription = stringResource(R.string.conversation_list_action_clear_selection),
                )
            }
        },
        actions = {
            // 归档(ACTIVE)/取消归档(ARCHIVED)/删除:对任意选中集生效(旧
            // onActionBarArchive/onActionBarDelete)。
            if (archiveMode == ArchiveMode.ACTIVE) {
                IconButton(
                    onClick = { onArchive(true) },
                    modifier = Modifier.testTag("conversation_list_action_archive"),
                ) {
                    Icon(
                        Icons.Filled.Archive,
                        contentDescription = stringResource(R.string.conversation_list_action_archive),
                    )
                }
            } else {
                IconButton(
                    onClick = { onArchive(false) },
                    modifier = Modifier.testTag("conversation_list_action_unarchive"),
                ) {
                    Icon(
                        Icons.Filled.Unarchive,
                        contentDescription = stringResource(R.string.conversation_list_action_unarchive),
                    )
                }
            }
            IconButton(
                onClick = onDelete,
                modifier = Modifier.testTag("conversation_list_action_delete"),
            ) {
                Icon(
                    Icons.Filled.Delete,
                    contentDescription = stringResource(R.string.conversation_list_action_delete),
                )
            }
            // 单选启用(旧 select_menu action_add_contact / action_block;
            // MultiSelectActionModeCallback 的"恰好一条"门槛,顶栏灰置同语义)。
            IconButton(
                onClick = {
                    singleSelectedDestination?.let(onAddContact)
                },
                enabled = singleSelectedDestination != null,
                modifier = Modifier.testTag("conversation_list_action_add_contact"),
            ) {
                Icon(
                    Icons.Filled.PersonAdd,
                    contentDescription = stringResource(R.string.conversation_list_action_add_contact),
                )
            }
            IconButton(
                onClick = onBlock,
                enabled = singleSelectedDestination != null,
                modifier = Modifier.testTag("conversation_list_action_block"),
            ) {
                Icon(
                    Icons.Filled.Block,
                    contentDescription = stringResource(R.string.conversation_list_action_block),
                )
            }
        }
    )
}

sealed class SwipeAction {
    abstract val icon: ImageVector

    abstract val color: Color

    data class Archive(
        override val icon: ImageVector = Icons.Default.Archive,
        override val color: Color = Color.Unspecified
    ) : SwipeAction()

    data class Unarchive(
        override val icon: ImageVector = Icons.Default.Unarchive,
        override val color: Color = Color.Unspecified
    ) : SwipeAction()

    data class Delete(
        override val icon: ImageVector = Icons.Default.Delete,
        override val color: Color = Color.Red
    ) : SwipeAction()
}

@Composable
private fun ConversationListEntry(
    dismissState: SwipeToDismissBoxState = rememberSwipeToDismissBoxState(
        initialValue = SwipeToDismissBoxValue.Settled,
        positionalThreshold = SwipeToDismissBoxDefaults.positionalThreshold
    ),
    item: ConversationListItem,
    selected: Boolean,
    swipeable: Boolean,
    startToEndAction: SwipeAction,
    endToStartAction: SwipeAction,
    onSwipeLeftToRight: (id: String, timestamp: Long) -> Unit,
    onSwipeRightToLeft: (id: String) -> Unit,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    // S10/T10.6:滑动行(旧 ConversationListItemView 的 swipe 手势)。默认双滑 = 归档;
    // swipeToDelete 偏好开启 → 右滑 = 删除、左滑仍归档(旧 SwipeHelper 的 SetSwipeToDelete
    // 语义)。多选态停用手势(与 selectMode 互斥)。归档页滑动 = 取消归档(旧 SwipeHelper
    // 在归档桶里即 unarchive 同语义)。
    //
    // 触发方式迭代(m3 SwipeToDismissBox 三连败后 hand-rolled,勿回退):
    //  - v1 SwipeToDismissBox onDismiss 不重置 → 行停在滑开位等分页移除,观感"卡住";
    //  - v2 confirmValueChange 恒 false → 该构造 m3 1.4.0 已弃用,V2 anchored draggable
    //    下动作不触发,且行 settle 在滑开位后 settledValue != Settled 直接禁手势(真机
    //    "划不掉");v3 onDismiss + reset() 回弹仍真机复现。
    //  - v4(本版)= Animatable + detectHorizontalDragGestures 自绘:跟手平移,松手过
    //    阈值(56dp,同 m3 默认 positionalThreshold)即发动作并弹簧回弹。无 settle/
    //    anchor 语义可失联,回调必发;横向手势不与列表纵滚打架。

//    val swipeResetScope = rememberCoroutineScope()
    // 提供标准的（非弹簧）动效方案

        SwipeToDismissBox(
            modifier = Modifier,
            state = dismissState,
            gesturesEnabled = swipeable,
            onDismiss = { value ->
                when (value) {
                    SwipeToDismissBoxValue.StartToEnd -> onSwipeLeftToRight(item.id, item.timestamp)
                    SwipeToDismissBoxValue.EndToStart -> onSwipeRightToLeft(item.id)
                    else -> {}
                }
//            if (value != SwipeToDismissBoxValue.Settled) {
//                // 动作已发,立即动画回弹;行移除仍由分页数据失效驱动。回弹结束
//                // (settledValue 归位 Settled)手势即恢复,连续滑动可用。
//                swipeResetScope.launch { dismissState.reset() }
//            }
            },
            backgroundContent = {
                val (color, icon, alignment) =
                    when (dismissState.dismissDirection) {
                        SwipeToDismissBoxValue.StartToEnd -> Triple(startToEndAction.color,startToEndAction.icon, Alignment.CenterStart)
                        SwipeToDismissBoxValue.EndToStart -> Triple(endToStartAction.color,endToStartAction.icon, Alignment.CenterEnd)
                        SwipeToDismissBoxValue.Settled -> Triple(startToEndAction.color,startToEndAction.icon, Alignment.CenterEnd)
                    }
                val swipeArchiveColor = MaterialTheme.colorScheme.secondaryContainer
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(if (color == Color.Unspecified) swipeArchiveColor else color)
                        .padding(horizontal = 24.dp),
                    contentAlignment = alignment,
                ) {
                    Icon(icon, contentDescription = null)
                }
            },
            content = {
                dev.bipinnatus.messaging.core.components.ListItem(
                    modifier = Modifier
                        .fillMaxWidth()
                        .indication(
                            indication = null,
                            interactionSource = remember { MutableInteractionSource() }
                        )
                        .testTag("conversation_list_item_${item.id}"),
                    selected = selected,
                    onClick = onClick,
                    onLongClick = onLongClick,
                    content = {
                        Text(
                            text = item.name
                                ?: item.otherParticipantNormalizedDestination.orEmpty(),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = if (item.isRead) FontWeight.Normal else FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    leadingContent = {
                        // 规格 ②b:`icon` 列的协议串先投影成成员列表再叠层显示。
                        // 1:1 行(单个裸照片 / 无 icon)解析出 1 格,AvatarStack 直接委托
                        // ChatAvatar 且尺寸就是这一档 → 像素级不变;群聊行才是 ≤3 层 + `+N`。
                        AvatarStack(
                            layers = avatarTilesOf(icon = item.icon, fallbackName = item.name)
                                .map(::toChatAvatarSpec),
                            totalParticipantCount = item.participantCount,
                            size = MessagingAvatarSize.list,
                        )
                    },
                    supportingContent = {
                        item.displaySnippet?.let { snippet ->
                            val text = if (item.showDraft) {
                                stringResource(R.string.conversation_list_draft_prefix, snippet)
                            } else {
                                snippet
                            }
                            Text(
                                text = text,
                                style = MaterialTheme.typography.bodyMedium,
                                color = if (item.showDraft) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                                maxLines = if (item.isRead) 1 else 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    },
                    trailingContent = {
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text = DateUtils.getRelativeTimeSpanString(item.timestamp)
                                    .toString(),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            if (item.isFailed) {
                                Icon(
                                    Icons.Filled.ErrorOutline,
                                    contentDescription = stringResource(R.string.conversation_list_error_badge),
                                    tint = MaterialTheme.colorScheme.error,
                                    modifier = Modifier
                                        .size(18.dp)
                                        .testTag("conversation_list_error_${item.id}"),
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                            }
                            if (!item.isRead && !item.showDraft) {
                                Box(
                                    modifier = Modifier
                                        .size(10.dp)
                                        .testTag("conversation_list_unread_${item.id}")
                                        .border(2.dp, Color.Transparent, CircleShape),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(8.dp)
                                            .background(
                                                MaterialTheme.colorScheme.primary,
                                                CircleShape
                                            ),
                                    )
                                }
                                Spacer(modifier = Modifier.width(6.dp))
                            }

                        }
                    }
                )
            },
        )
}

/**
 * 域形状 → 原语形状的一行映射(规格 ②b D4:`:core:chatui` 不依赖 `:core:domain`,
 * 所以 `AvatarTile` 与 `ChatAvatarSpec` 是两个形状相同的小类,由调用点负责换算)。
 * file-private:两个列表族调用点各写一份,不抽公共 util,也不放进 chatui。
 */
private fun toChatAvatarSpec(tile: AvatarTile): ChatAvatarSpec =
    ChatAvatarSpec(name = tile.name, photoUri = tile.photoUri)

@Composable
private fun EmptyList(
    archiveMode: ArchiveMode,
    initialSyncPending: Boolean,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .testTag("conversation_list_empty"),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = stringResource(
                when {
                    // 首同步占位优先(旧 updateEmptyListUi :353-355 的第一分支)。
                    initialSyncPending -> R.string.conversation_list_first_sync_text
                    archiveMode == ArchiveMode.ARCHIVED -> R.string.archived_conversation_list_empty_text
                    else -> R.string.conversation_list_empty_text
                },
            ),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

// ---------------------------------------------------------------------------
// 调试预览(@Preview;仅上面 build.gradle.kts 的 debugImplementation ui-tooling
// 参与,release 不编入)。[ConversationListEntry] 是 private,预览宿主必须留在
// 本文件。
//
// **演示"列表中移除"**:真机语义里行移除由分页数据失效驱动(滑动只发动作、不自己
// 出队,见 ConversationListEntry 注)——预览拿不到分页层,故用 mutableStateList 做
// "数据层替身":swipe 回调 → 从列表删掉该行,剩余行经 Modifier.animateItem() 弹簧
// 补位合拢。看实际滑动交互须在 Studio 预览面板开 Interactive Mode(▶ 按钮)。
// ---------------------------------------------------------------------------

/** 预览样例:读/未读+草稿/未读/裸号码四种行形态(语义同 ConversationListScreenTest)。 */
private fun sampleEntryItems(): List<ConversationListItem> = listOf(
    ConversationListItem(
        id = "1",
        name = "Alice",
        snippetText = "hello there",
        timestamp = System.currentTimeMillis(),
        isRead = true,
        participantCount = 1,
    ),
    ConversationListItem(
        id = "2",
        name = "Bob",
        showDraft = true,
        draftSnippetText = "unfinished",
        timestamp = System.currentTimeMillis(),
        isRead = false,
        messageStatus = 8, // OUTGOING_FAILED → 错误徽标
    ),
    ConversationListItem(
        id = "3",
        name = "Carol",
        snippetText = "not read yet",
        timestamp = System.currentTimeMillis(),
        isRead = false,
    ),
    ConversationListItem(
        id = "4",
        name = null,
        otherParticipantNormalizedDestination = "+1 555 0100",
        snippetText = "plain number row",
        timestamp = System.currentTimeMillis(),
        isRead = true,
        participantCount = 1,
    ),
)

/**
 * 移除效果预览壳:滑动任一行 → 该行即从本地列表出队(等价真机里分页把行作废),
 * 下面的行以 animateItem 的默认弹簧平移补位。archiveMode/swipeToDelete 三种组合
 * 恰好覆盖 ConversationListEntry 全部滑动语义分派(归档/取消归档/删除)。
 */
@Composable
private fun SwipeRemovePreviewContent(
    archiveMode: ArchiveMode = ArchiveMode.ACTIVE,
    swipeToDelete: Boolean = false,
) {
    BugleTheme {
        Surface {
            val items = remember {
                mutableStateListOf<ConversationListItem>().apply { addAll(sampleEntryItems()) }
            }
            Scaffold(modifier = Modifier.fillMaxSize()) { paddingValues ->
                LazyColumn(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(paddingValues)
                ) {
                    items(items, key = { it.id }) { item ->

                        ConversationListEntry(
                            item = item,
                            selected = false,
                            // 滑动与多选互斥(gesturesEnabled 门),预览恒非多选才看得到手势。
                            onClick = {},
                            onLongClick = {},
                            swipeable = true,
                            startToEndAction = SwipeAction.Delete(),
                            endToStartAction = SwipeAction.Archive(),
                            onSwipeLeftToRight = { id, _ ->
                                items.removeIf { it.id == id }
                            },
                            onSwipeRightToLeft = { id ->
                                items.removeIf { it.id == id }
                            },
                        )

                    }
                }
            }
        }
    }
}

@Preview(name = "移除效果 · 双滑=归档(默认)", widthDp = 400, heightDp = 440, showBackground = true)
@Composable
internal fun SwipeArchiveRemovalPreview() {
    SwipeRemovePreviewContent()
}

@Preview(
    name = "移除效果 · swipeToDelete(右滑=删除/左滑=归档)",
    widthDp = 400,
    heightDp = 440,
    showBackground = true,
)
@Composable
internal fun SwipeDeleteRemovalPreview() {
    SwipeRemovePreviewContent(swipeToDelete = true)
}

@Preview(
    name = "移除效果 · 归档页(双滑=取消归档)",
    widthDp = 400,
    heightDp = 440,
    showBackground = true
)
@Composable
internal fun SwipeUnarchiveRemovalPreview() {
    SwipeRemovePreviewContent(archiveMode = ArchiveMode.ARCHIVED)
}
