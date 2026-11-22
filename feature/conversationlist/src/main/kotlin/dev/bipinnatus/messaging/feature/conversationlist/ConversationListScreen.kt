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
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Archive
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.Checklist
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Create
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Unarchive
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.paging.LoadState
import androidx.paging.compose.LazyPagingItems
import androidx.paging.compose.itemKey
import dev.bipinnatus.messaging.core.chatui.AvatarStack
import dev.bipinnatus.messaging.core.chatui.ChatAvatarSpec
import dev.bipinnatus.messaging.core.chatui.ChatListRow
import dev.bipinnatus.messaging.core.chatui.ChatSwipeAction
import dev.bipinnatus.messaging.core.chatui.ChatSwipeDirection
import dev.bipinnatus.messaging.core.chatui.ChatSwipeToReveal
import dev.bipinnatus.messaging.core.designsystem.BugleTheme
import dev.bipinnatus.messaging.core.designsystem.MessagingAvatarSize
import dev.bipinnatus.messaging.core.designsystem.MessagingRowBadge
import dev.bipinnatus.messaging.core.designsystem.MessagingSpacing
import dev.bipinnatus.messaging.core.designsystem.MessagingSwipe
import dev.bipinnatus.messaging.core.domain.ArchiveMode
import dev.bipinnatus.messaging.core.domain.ArchiveMode.ACTIVE
import dev.bipinnatus.messaging.core.domain.ArchiveMode.ARCHIVED
import dev.bipinnatus.messaging.core.domain.AvatarTile
import dev.bipinnatus.messaging.core.domain.ConversationListItem
import dev.bipinnatus.messaging.core.domain.avatarTilesOf
import kotlinx.coroutines.launch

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
 *  - 长按弹行操作浮层(⑦ D7,浮层首项接多选;legacy 的"长按直接进多选"已作废)、
 *    多选态点击翻选、顶栏归档/取消归档/删除
 *    (AbstractConversationListActivity.java:229-252 + MultiSelectActionModeCallback);
 *  - FAB 仅未归档模式且非多选态(旧 ConversationListFragment.java:223-229);
 *  - 空态文案三分支:首同步未完 → "正在加载对话…"(旧 updateEmptyListUi :351-368;
 *    S6 真机修复——首启大历史量下缺席该占位表现为无提示白屏)/归档/普通;
 *    S10/T10.1 起加载/空判定取分页 loadState(refresh Loading 且无行 = 加载位;
 *    refresh NotLoading 且无行 = 真空态——分页代际切换期间旧行持续可见,不闪空态)。
 *  - 侧滑手势(规格 ⑦-r3):**reveal-in-place + reveal-then-tap** —— 行最多让出
 *    `MessagingSwipe.revealLimit` 并**停在那里**,松手不执行任何东西;动作在让出的那一格上,
 *    点图标才执行(契约见 [ChatSwipeToReveal],接线见 LazyColumn 里那一处调用点)。
 *    同屏至多一行开着,真相在 [revealedRow];方向 → 动作的映射是 §8.2 的 8 格真值表,
 *    右滑是否 = 删除由 `swipeToDelete` 偏好决定;
 *  - 长按行弹动作浮层(⑦ D7/W1),首项接多选(旧"长按直接翻选"作废)。
 */
@OptIn(ExperimentalMaterial3Api::class)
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
    /** U7(message_search):全局消息搜索入口(两模式同挂;搜索不按归档桶过滤)。 */
    onOpenSearch: () -> Unit = {},
    onOpenBlocked: () -> Unit = {},
    /** u9 T4:垃圾箱入口(溢出菜单;仅未归档模式挂——归档页菜单本就极简)。 */
    onOpenSpambox: () -> Unit = {},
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
    /** **⑦ D14**:snackbar 宿主外提成带默认值的形参。生产调用点不传(与今天逐字等价),
     *  只有测试传 —— 藏在组合内部的 host 从外部**划不走**(⑦ §3.9-3 四条路全红),
     *  而"放着不动 = 执行"这条半边必须由测试直接 `dismiss()` 才观测得到(T14)。 */
    snackbarHostState: SnackbarHostState = remember { SnackbarHostState() },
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
    // 分页移除,行级 scope 随行销毁,undo 窗口会被连带取消。宿主本身是 D14 的形参。
    val snackbarScope = rememberCoroutineScope()
    val swipeArchivedText = stringResource(R.string.conversation_list_swipe_archived)
    val swipeUnarchivedText = stringResource(R.string.conversation_list_swipe_unarchived)
    val undoText = stringResource(R.string.conversation_list_action_undo)
    val cancelText = stringResource(R.string.conversation_list_action_cancel)
    val deleteConfirmText = stringResource(R.string.conversation_list_swipe_delete_confirm)

    // ⑦ §8.5:原 showSwipeFeedback 一个函数背了两种语义(靠调用方给不给 onExecute 区分),
    // 拆成两个具名动作。分支语义逐字保留现网(§12 W3),只是把空分支写进函数体——
    // "哪一格什么都不做"是用户可见行为,由 T14 第 4、5 步锁死。
    /** 可撤销动作(归档/取消归档):Short + 键"撤销"。 */
    fun announceReversible(id: String, message: String, onUndo: (String) -> Unit) {
        snackbarScope.launch {
            val result = snackbarHostState.showSnackbar(
                message = message,
                actionLabel = undoText,
                duration = SnackbarDuration.Short,
            )
            if (result == SnackbarResult.ActionPerformed) {
                onUndo(id)
            } // Dismissed = 超时/被划走 = 认可这次归档/取消归档,什么都不做。
        }
    }

    /** 不可撤销动作(删除):Indefinite + 键"取消"(⑦ D13:措辞按行为写,放着不动即执行)。 */
    fun confirmDestructive(id: String, message: String, onExecute: (String) -> Unit) {
        snackbarScope.launch {
            val result = snackbarHostState.showSnackbar(
                message = message,
                actionLabel = cancelText,
                duration = SnackbarDuration.Indefinite,
            )
            if (result == SnackbarResult.Dismissed) {
                onExecute(id)
            } // ActionPerformed = 按了"取消" = 放弃这次删除。
        }
    }

    /** 归档侧动作。侧滑与长按浮层**共用**这一条链路(⑦ §8.4),不存在第二条 snackbar 路径。 */
    fun performArchiveSide(id: String) {
        when (archiveMode) {
            ACTIVE -> {
                onSwipeArchive(id)
                announceReversible(id, swipeArchivedText, onUndoSwipeArchive)
            }

            ARCHIVED -> {
                onSwipeUnarchive(id)
                announceReversible(id, swipeUnarchivedText, onUndoSwipeUnarchive)
            }
        }
    }

    /** 删除侧动作:只浮出确认,真删除在"放着不动"那半边(§8.5 矩阵)。 */
    fun performDelete(id: String, timestamp: Long) {
        confirmDestructive(id, deleteConfirmText) { onSwipeDelete(id, timestamp) }
    }

    // ⑦ D7/W1:长按行 = 打开动作浮层(标题 = 会话名 + 多选/归档/删除),不再直接翻选。
    // 所有权在 Screen:浮层是 Screen 级的,行只负责把被长按的那一行交上来。
    var sheetRow by remember { mutableStateOf<ConversationListItem?>(null) }

    // ⑦-r5 §19.3:滚动真相上移到揭示态之前——三只门(禁侧滑 / 收回 / 吞点击)共用它一个派生值。
    // `rememberLazyListState()` 因此从下面 Scaffold 之前挪到这里(纯声明挪动,不改语义)。
    val listState = rememberLazyListState()
    val scrolling = listState.isScrollInProgress
    // ⑦-r3 D17/W14:揭示态的所有权在 Screen —— (哪一行, 往哪边开着) 是同屏唯一的真相,
    // 组件只推这个值、只被这个值拉。进多选态立刻清空(与 §8.6 的 `enabled` 门同构:
    // 多选工具条不该挂着一行还开着侧滑)。
    var revealedRow by remember { mutableStateOf<Pair<String, ChatSwipeDirection>?>(null) }
    // ⑦-r5:多选态与滚动是**同一件事的两个来源**,所以仍是一只 Effect、一个写者(§19.3)。
    // 这里的 `null` 是无条件写:D25 规定调用点自己发起的整屏收回不许按行 id 过滤。
    val suppressReveal = state.selectionMode || scrolling
    LaunchedEffect(suppressReveal) {
        if (suppressReveal) revealedRow = null
    }

    // ⑦ §8.2:两侧的揭示外观。图标由 feature 传(chatui 不引图标集,D5);
    // Delete 用 colorScheme.error 替掉 Color.Red(W4/D10),归档侧留 Unspecified
    // 让 ChatSwipeToReveal 落 secondaryContainer(§6.2)。
    // ⑦-r3 D16:动作现在**按行构造**,因为它自己的 `onClick` 要知道收尾的是哪一行。
    // 执行链路仍复用 performArchiveSide/performDelete(§8.4:浮层与侧滑共用,不新开),
    // 只是末尾多写一笔 `revealedRow = null`——少这一笔行就永远开着(§17.5)。
    val archiveActionLabel = archiveSideLabel(archiveMode)
    val deleteActionLabel = stringResource(R.string.conversation_list_action_delete)
    // 取色必须在 composable 作用域里:下面两个动作工厂是普通局部函数(它们只组装数据 +
    // 捕获回调),不掺 @Composable —— `MaterialTheme.colorScheme` / `stringResource` 都在这里读定。
    val deleteActionColor = MaterialTheme.colorScheme.error

    fun archiveAction(item: ConversationListItem) = ChatSwipeAction(
        icon = archiveIcon(archiveMode),
        onClick = {
            performArchiveSide(item.id)
            revealedRow = null
        },
        backgroundColor = Color.Unspecified,
        contentDescription = archiveActionLabel,
    )

    fun deleteAction(item: ConversationListItem) = ChatSwipeAction(
        icon = Icons.Default.Delete,
        onClick = {
            performDelete(item.id, item.timestamp)
            revealedRow = null
        },
        backgroundColor = deleteActionColor,
        contentDescription = deleteActionLabel,
    )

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
                    onOpenSearch = onOpenSearch,
                    onOpenSpambox = onOpenSpambox,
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
                            // ⑦ §17.5:侧滑在**调用点**包住行——组件不持揭示态,真相是上面那格
                            // `revealedRow`(同屏至多一行开着,W14)。
                            // 多选态停用手势(与 selectMode 互斥,W5);⑦-r5 §19.3 再加上滚动态。
                            // 两者是同一件事的两个来源,共用上面那只 `suppressReveal`,所以这里不再读第二遍条件。
                            val swipeable = !suppressReveal
                            ChatSwipeToReveal(
                                // §8.2 真值表:偏好开 → 右滑那一格 = 删除确认,关 → = 归档侧(W2);
                                // 左滑那一格恒 = 归档侧(归档页即取消归档)。
                                // 每侧现在是**列表**(D18:1–2 格),现网每侧仍只有一格。
                                startToEndActions = listOf(
                                    if (swipeToDelete) deleteAction(item) else archiveAction(item),
                                ),
                                endToStartActions = listOf(archiveAction(item)),
                                revealLimit = MessagingSwipe.revealLimit,
                                threshold = MessagingSwipe.threshold,
                                revealed = revealedRow?.takeIf { it.first == item.id }?.second,
                                // 写回是闭环的一半:不写回则"点正文收回"只改报告、行永远开着(D17)。
                                // `null` 必须**按行 id 过滤**再写:被挤回静置位的那一行也推 `null`,
                                // 无条件写会把刚开的下一行一起抹掉(⑦ §18 两行探针:开第二行必然两行同关)。
                                onRevealedChange = { dir ->
                                    revealedRow = when {
                                        dir != null -> item.id to dir
                                        revealedRow?.first == item.id -> null
                                        else -> revealedRow
                                    }
                                },
                                modifier = Modifier.testTag("conversation_list_reveal_${item.id}"),
                                enabled = swipeable,
                            ) {
                                ConversationListRowContent(
                                    item = item,
                                    selected = item.id in state.selectedIds,
                                    onClick = {
                                        // 点击路由语义照旧:多选态点击 = 翻选;否则 = 打开会话
                                        // (回调导航,旧 `UIIntents.launchConversationActivity` 的落点,由 :app 接)。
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
                                    // ⑦ D7:长按交给 Screen 的浮层(旧形状在这里直接翻选,
                                    // 而那条路径从来没能真的送达——⑦ §3.1 的 selectable 吞长按)。
                                    // ⑦-r3 W12:行开着的时候这一下归 shield,浮层不弹。
                                    onLongClick = { sheetRow = item },
                                    // ⑦-r5 §19.3-③:滚动期间整行不吃点击(多选态**照旧**要能吃——
                                    // 翻选是它的主语义,所以这里只读 `scrolling`,不读 `suppressReveal`)。
                                    clicksEnabled = !scrolling,
                                )
                            }
                        }
                    } // LazyColumn
            } // else ->(块)
        }
    }

    // ⑦ §8.4:长按动作浮层是 Screen 级的(sheetRow 归 Screen),行只上交被长按的那一行。
    // 归档/删除两项**复用**上面那对 performArchiveSide/performDelete,不新写第二条链路。
    val sheetItem = sheetRow
    if (sheetItem != null) {
        ModalBottomSheet(onDismissRequest = { sheetRow = null }) {
            Text(
                text = sheetItem.rowTitle(),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier
                    .testTag("conversation_list_sheet_title")
                    .padding(horizontal = MessagingSpacing.l, vertical = MessagingSpacing.s),
            )
            SheetItem(
                testTag = "conversation_list_sheet_select",
                icon = Icons.Default.Checklist,
                label = stringResource(
                    if (sheetItem.id in state.selectedIds) {
                        R.string.conversation_list_action_deselect
                    } else {
                        R.string.conversation_list_action_select
                    },
                ),
                onClick = {
                    onToggleSelection(
                        sheetItem.id,
                        sheetItem.timestamp,
                        sheetItem.otherParticipantNormalizedDestination,
                    )
                    sheetRow = null
                },
            )
            SheetItem(
                testTag = "conversation_list_sheet_archive",
                icon = archiveIcon(archiveMode),
                label = archiveSideLabel(archiveMode),
                onClick = {
                    performArchiveSide(sheetItem.id)
                    sheetRow = null
                },
            )
            SheetItem(
                testTag = "conversation_list_sheet_delete",
                icon = Icons.Default.Delete,
                label = stringResource(R.string.conversation_list_action_delete),
                onClick = {
                    performDelete(sheetItem.id, sheetItem.timestamp)
                    sheetRow = null
                },
            )
        }
    }
}

/**
 * 归档侧的图标:归档页说"取消归档",列表页说"归档"(⑦ §8.2 两侧同动作,行内、浮层、
 * 预览三处共用一份,不各写一遍三元)。
 */
private fun archiveIcon(archiveMode: ArchiveMode): ImageVector =
    if (archiveMode == ARCHIVED) Icons.Default.Unarchive else Icons.Default.Archive

/**
 * 归档侧这一格叫什么:归档页说"取消归档",列表页说"归档"。与 [archiveIcon] 同一条纪律——
 * 侧滑动作格、长按浮层、预览三处共用一份,不各写一遍三元(⑦ §8.2)。
 * 动作格的这份是 `contentDescription`(⑦ §17.2:揭示层不给 testTag,命中面与朗读都走它)。
 */
@Composable
private fun archiveSideLabel(archiveMode: ArchiveMode): String = stringResource(
    if (archiveMode == ARCHIVED) {
        R.string.conversation_list_action_unarchive
    } else {
        R.string.conversation_list_action_archive
    },
)

/** 浮层里的一项:整项可点、图标 + 文案,自带 §10.3 断言用的 testTag(⑦ §8.4)。 */
@Composable
private fun SheetItem(
    testTag: String,
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .testTag(testTag)
            .padding(horizontal = MessagingSpacing.l, vertical = MessagingSpacing.m),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(imageVector = icon, contentDescription = null)
        Text(
            text = label,
            style = MaterialTheme.typography.bodyLarge,
            modifier = Modifier.padding(start = MessagingSpacing.m),
        )
    }
}

/**
 * 行标题的既有表达式(会话名,缺省落到对方号码)。行内标题与浮层标题共用一份,
 * 不复制两遍(⑦ §8.4)。
 */
private fun ConversationListItem.rowTitle(): String =
    name ?: otherParticipantNormalizedDestination.orEmpty()

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ListTopBar(
    archiveMode: ArchiveMode,
    onBack: () -> Unit,
    onOpenArchived: () -> Unit,
    onOpenBlocked: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenSearch: () -> Unit,
    onOpenSpambox: () -> Unit = {},
) {
    TopAppBar(
        title = {
            when (archiveMode) {
                ACTIVE -> Text(stringResource(R.string.conversation_list_title))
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
            // U7(message_search):全局搜索入口(两模式同挂;搜索覆盖归档,不按桶过滤)。
            IconButton(
                onClick = onOpenSearch,
                modifier = Modifier.testTag("conversation_list_search"),
            ) {
                Icon(
                    imageVector = Icons.Filled.Search,
                    contentDescription = stringResource(
                        R.string.conversation_list_action_search,
                    ),
                )
            }
            // 归档页无 action 菜单(查看归档/屏蔽/设置是主列表的入口,子屏不重复挂;
            // 返回即回主列表)。
            if (archiveMode == ACTIVE) {
                var menuOpen by remember { mutableStateOf(false) }
                IconButton(
                    onClick = { menuOpen = true },
                    modifier = Modifier.testTag("conversation_list_overflow_menu"),
                ) {
                    Icon(
                        imageVector = Icons.Default.MoreVert,
                        contentDescription = stringResource(
                            R.string.conversation_list_action_more_options,
                        ),
                    )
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
                    if (archiveMode == ArchiveMode.ACTIVE) {
                        DropdownMenuItem(
                            text = {
                                Text(
                                    stringResource(
                                        R.string.conversation_list_action_spambox,
                                    ),
                                )
                            },
                            onClick = {
                                menuOpen = false
                                onOpenSpambox()
                            },
                        )
                    }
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

/**
 * 会话列表的一行本体(规格 ⑦ §8.1,⑦-r3 §17.5):一只 [ChatListRow]。
 *
 * ⑦-r3 之前这个函数自己包着 `ChatSwipeToReveal`;现在侧滑提到**调用点**,因为揭示态是 Screen
 * 持有的外部权威(D17),留一层包装就得多背一次 `(行 id, 方向)` 的往返。
 *
 * 取代旧的 `SwipeToDismissBox` + `core.components.ListItem`(该模块已由 ⑦ §9 删除)组合:
 * 后者在 `combinedClickable` 之后又叠了一层 `selectable`,长按永远到不了行(⑦ §3.1 的 2×2 探针);
 * 前者把整行划出屏,行必须等分页数据失效才撤走(⑦ D2)。现在行最多让出
 * `MessagingSwipe.revealLimit` 并**停在那里**(§17 的驻留),出队仍由数据失效驱动(VM 的 removedIds)。
 */
@Composable
private fun ConversationListRowContent(
    item: ConversationListItem,
    selected: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    clicksEnabled: Boolean = true,
) {
    // 测试标签留在行节点上:点选与长按那两条(`performClick` / `longClick()`)打的都是它。
    // 滑动与揭示改打调用点的 `conversation_list_reveal_*`:行坐在会偏移的那一层里,
    // 恒满宽的命中面是外面那只容器(⑦ §3.6-2:`swipeLeft()` 的位移 = 命中节点宽度的 80%)。
    ChatListRow(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("conversation_list_item_${item.id}"),
        onClick = onClick,
        onLongClick = onLongClick,
        selected = selected,
        headlineContent = {
            Text(
                text = item.rowTitle(),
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
            // HEAD 这里还有 `Modifier.weight(1f)`:weight 写的 parent data 行的自定义
            // Layout 从不读,它只是外层 `SwipeToDismissBox` 的 RowScope 残留
            // (⑦ §3.11 全图像素锁,T18 仍锁着)。删掉是等价改动,不是几何调整。
            // ⑦ §16.3:行现在把**整个内容高**给这一列,所以时间戳置顶、徽标置底真的摊得开;
            // 列宽 = 最宽那格,短的时间戳要靠 End 对齐贴右边缘。
            Column(
                verticalArrangement = Arrangement.SpaceBetween,
                horizontalAlignment = Alignment.End,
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
                            .size(MessagingRowBadge.failureIcon)
                            .testTag("conversation_list_error_${item.id}"),
                    )
                }
                if (!item.isRead && !item.showDraft) {
                    Box(
                        modifier = Modifier
                            .size(MessagingRowBadge.unreadOuter)
                            .testTag("conversation_list_unread_${item.id}")
                            .border(
                                MessagingRowBadge.unreadRing,
                                Color.Transparent,
                                CircleShape,
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(
                            modifier = Modifier
                                .size(MessagingRowBadge.unreadDot)
                                .background(
                                    MaterialTheme.colorScheme.primary,
                                    CircleShape
                                ),
                        )
                    }
                }
            }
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
// 参与,release 不编入)。[ConversationListRowContent] 是 private,预览宿主必须留在
// 本文件。
//
// **演示"列表中移除"**:真机语义里行移除由分页数据失效驱动(滑动只发动作、不自己
// 出队,见 [ConversationListRowContent] 注)——预览拿不到分页层,故用 mutableStateList
// 做"数据层替身":滑动停稳 → 从列表删掉该行,剩余行随即重排补位。看实际滑动交互须在
// Studio 预览面板开 Interactive Mode(▶ 按钮)。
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
 * 移除效果预览壳:**滑开驻留 → 点动作图标**该行即从本地列表出队(等价真机里分页把行作废)。
 * archiveMode × swipeToDelete 的**四格**正好是 ⑦ §8.2 真值表的全部行,每格的名字
 * 按那一格里左右滑各自动作写(⑦ §8.7:"右滑=删除"只在偏好开的那两格是真的)。
 * 与 Screen 同构的只有**写回按行 id 过滤**那两处(⑦ §18);⑦-r5 §19.3 的三只滚动门**不接**在
 * 这里——预览壳看的是静态形状,`enabled = true` 与"恒非多选"是同一条既定取舍。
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
            var revealedRow by remember { mutableStateOf<Pair<String, ChatSwipeDirection>?>(null) }
            val archiveLabel = archiveSideLabel(archiveMode)
            val deleteLabel = stringResource(R.string.conversation_list_action_delete)
            val deleteColor = MaterialTheme.colorScheme.error

            fun archiveAction(item: ConversationListItem) = ChatSwipeAction(
                icon = archiveIcon(archiveMode),
                onClick = {
                    items.removeIf { it.id == item.id }
                    revealedRow = null
                },
                backgroundColor = Color.Unspecified,
                contentDescription = archiveLabel,
            )

            fun deleteAction(item: ConversationListItem) = ChatSwipeAction(
                icon = Icons.Default.Delete,
                onClick = {
                    items.removeIf { it.id == item.id }
                    revealedRow = null
                },
                backgroundColor = deleteColor,
                contentDescription = deleteLabel,
            )
            Scaffold(modifier = Modifier.fillMaxSize()) { paddingValues ->
                LazyColumn(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(paddingValues)
                ) {
                    items(items, key = { it.id }) { item ->
                        ChatSwipeToReveal(
                            startToEndActions = listOf(
                                if (swipeToDelete) deleteAction(item) else archiveAction(item),
                            ),
                            endToStartActions = listOf(archiveAction(item)),
                            revealLimit = MessagingSwipe.revealLimit,
                            threshold = MessagingSwipe.threshold,
                            revealed = revealedRow?.takeIf { it.first == item.id }?.second,
                            // 与 Screen 那一处逐字同形(⑦ §18):`null` 只有来自当前权威那一行才生效。
                            onRevealedChange = { dir ->
                                revealedRow = when {
                                    dir != null -> item.id to dir
                                    revealedRow?.first == item.id -> null
                                    else -> revealedRow
                                }
                            },
                            modifier = Modifier.testTag("conversation_list_reveal_${item.id}"),
                            // 滑动与多选互斥(enabled 门),预览恒非多选才看得到手势。
                            enabled = true,
                        ) {
                            ConversationListRowContent(
                                item = item,
                                selected = false,
                                onClick = {},
                                onLongClick = {},
                            )
                        }
                    }
                }
            }
        }
    }
}

@Preview(
    name = "ACTIVE · 偏好关(右滑=归档 / 左滑=归档)",
    widthDp = 400,
    heightDp = 440,
    showBackground = true,
)
@Composable
internal fun SwipeArchiveRemovalPreview() {
    SwipeRemovePreviewContent()
}

@Preview(
    name = "ACTIVE · 偏好开(右滑=删除确认 / 左滑=归档)",
    widthDp = 400,
    heightDp = 440,
    showBackground = true,
)
@Composable
internal fun SwipeDeleteRemovalPreview() {
    SwipeRemovePreviewContent(swipeToDelete = true)
}

@Preview(
    name = "ARCHIVED · 偏好关(右滑=取消归档 / 左滑=取消归档)",
    widthDp = 400,
    heightDp = 440,
    showBackground = true
)
@Composable
internal fun SwipeUnarchiveRemovalPreview() {
    SwipeRemovePreviewContent(archiveMode = ArchiveMode.ARCHIVED)
}

@Preview(
    name = "ARCHIVED · 偏好开(右滑=删除确认 / 左滑=取消归档)",
    widthDp = 400,
    heightDp = 440,
    showBackground = true,
)
@Composable
internal fun SwipeUnarchiveWithDeleteRemovalPreview() {
    SwipeRemovePreviewContent(archiveMode = ArchiveMode.ARCHIVED, swipeToDelete = true)
}
