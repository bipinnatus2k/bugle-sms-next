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

import android.content.Context
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.getValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.paging.compose.collectAsLazyPagingItems
import androidx.test.core.app.ApplicationProvider
import dev.bipinnatus.messaging.core.chatui.ChatSwipeDirection
import dev.bipinnatus.messaging.core.designsystem.MessagingSwipe
import dev.bipinnatus.messaging.core.domain.ArchiveMode
import dev.bipinnatus.messaging.core.domain.ConversationListItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * ConversationListScreen 的 Compose 冒烟测试(U1;S10/T10.1 迁移为分页数据源,
 * 静态 Pager 替身喂 LazyPagingItems):渲染(行/草稿前缀/未读点/失败图标/空态/FAB)/
 * 点击回调 / 长按进多选 + 归档/删除动作——屏是无状态纯函数,不涉 Hilt/Nav3(VM 语义由
 * ConversationListViewModelTest 裁判)。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ConversationListScreenTest {

    @get:Rule
    val composeRule = createComposeRule()

    /** 资源串的取值面(Robolectric 默认 en;断言一律取资源,不重打文案)。 */
    private val context = ApplicationProvider.getApplicationContext<Context>()

    private val alice = ConversationListItem(
        id = "1",
        name = "Alice",
        snippetText = "hello there",
        timestamp = System.currentTimeMillis(),
        isRead = true,
        participantCount = 1,
    )

    private val bob = ConversationListItem(
        id = "2",
        name = "Bob",
        showDraft = true,
        draftSnippetText = "unfinished",
        timestamp = System.currentTimeMillis(),
        isRead = false,
        messageStatus = 8, // OUTGOING_FAILED → 错误徽标
    )

    private val carol = ConversationListItem(
        id = "3",
        name = "Carol",
        snippetText = "not read yet",
        timestamp = System.currentTimeMillis(),
        isRead = false,
    )

    private fun setContent(
        items: List<ConversationListItem> = emptyList(),
        state: ConversationListUiState = ConversationListUiState(),
        archiveMode: ArchiveMode = ArchiveMode.ACTIVE,
        onConversationClick: (String) -> Unit = {},
        onCreateConversation: () -> Unit = {},
        onOpenSearch: () -> Unit = {},
        onToggleSelection: (String, Long, String?) -> Unit = { _, _, _ -> },
        onArchiveSelection: (Boolean) -> Unit = {},
        onDeleteSelection: () -> Unit = {},
        onClearSelection: () -> Unit = {},
        onScrolledToNewestChanged: (Boolean) -> Unit = {},
        onSwipeArchive: (String) -> Unit = {},
        onSwipeUnarchive: (String) -> Unit = {},
        onSwipeDelete: (String, Long) -> Unit = { _, _ -> },
        swipeToDelete: Boolean = false,
        snackbarHostState: SnackbarHostState = SnackbarHostState(),
    ) {
        composeRule.setContent {
            MaterialTheme {
                val listItems = staticPagedFlow(items).collectAsLazyPagingItems()
                ConversationListScreen(
                    state = state,
                    listItems = listItems,
                    archiveMode = archiveMode,
                    onConversationClick = onConversationClick,
                    onCreateConversation = onCreateConversation,
                    onBack = {},
                    onOpenSearch = onOpenSearch,
                    onToggleSelection = onToggleSelection,
                    onArchiveSelection = onArchiveSelection,
                    onDeleteSelection = onDeleteSelection,
                    onClearSelection = onClearSelection,
                    onScrolledToNewestChanged = onScrolledToNewestChanged,
                    onSwipeArchive = onSwipeArchive,
                    onSwipeUnarchive = onSwipeUnarchive,
                    onSwipeDelete = onSwipeDelete,
                    swipeToDelete = swipeToDelete,
                    snackbarHostState = snackbarHostState,
                )
            }
        }
        composeRule.waitForIdle()
    }

    /**
     * ⑦-r3 §17.5 的两段式第一段:把 [rowId] 那一行滑到揭示位并**驻留**(松手不执行任何东西,D16/W11)。
     *
     * 手势目标是 `conversation_list_reveal_*` 而不是行节点:揭示容器自己 `fillMaxWidth()`,
     * 所以它才是那个稳定的**满宽**命中面(`swipeLeft()` 走命中节点宽度的 80%,过得了 56dp 阈值),
     * 而行现在坐在会偏移的那一层里。
     */
    private fun revealRow(rowId: String, direction: ChatSwipeDirection) {
        composeRule.onNodeWithTag("conversation_list_reveal_$rowId").performTouchInput {
            when (direction) {
                ChatSwipeDirection.StartToEnd -> swipeRight()
                ChatSwipeDirection.EndToStart -> swipeLeft()
            }
        }
        composeRule.waitForIdle()
    }

    /**
     * 第二段:点让出来的那一格,动作才执行。
     *
     * 打点走**坐标**,不用 `onNodeWithContentDescription(…).performClick()`:CD 挂在揭示层的
     * `Icon` 上,Icon 是 `clickable` 那层的子节点,语义合并后命中面变成**整只格子**,它的中心
     * 正落在正文那一片 shield 底下 —— performClick() 于是只把行收回、不执行(⑦-r3 在
     * `:core:chatui` T26 上实测到同一件事)。
     *
     * 取 `backgroundPadding + iconSize/2` = 距行缘 36dp 那一列(图标自己的中心列,`:core:chatui`
     * T23 采样的也是它):它既在 clickable 的范围内(那一格两侧各让出 24dp),也在 shield 之外
     * (shield 只覆盖 `revealLimit` 以内的正文区)。
     *
     * 同一列打在**关着**的那一行上落的是正文而不是动作格——这一条反过来就是"这一行确实收回了"
     * 的读数面(⑦ §18 的双行锁用它)。
     */
    private fun tapRevealedCell(rowId: String, direction: ChatSwipeDirection) {
        val iconColumn = MessagingSwipe.backgroundPadding + MessagingSwipe.iconSize / 2
        // `TouchInjectionScope : Density`,所以 dp→px 就在注入作用域里做,不用读 LocalDensity
        // (那是 composition 的东西,在这里根本取不到)。
        composeRule.onNodeWithTag("conversation_list_reveal_$rowId").performTouchInput {
            val x = iconColumn.toPx()
            when (direction) {
                ChatSwipeDirection.EndToStart -> {
                    down(Offset(centerRight.x - x, centerRight.y))
                    up()
                }

                ChatSwipeDirection.StartToEnd -> {
                    down(Offset(centerLeft.x + x, centerLeft.y))
                    up()
                }
            }
        }
        composeRule.waitForIdle()
    }

    /**
     * 行的**未裁剪**布局位:`left` 在揭示位是 `-revealLimit`、静置时是 `0`(⑦-r5 T21 的读数),
     * `top` 用来证明那一步拖拽真的滚动了列表。裁剪版 `getBoundsInRoot()` 在这里恒读 `left = 0`
     * (父容器把越界的那一条裁掉,实测),所以取未裁剪的那只。
     */
    private fun bodyLeft(rowId: String): Dp =
        composeRule.onNodeWithTag("conversation_list_item_$rowId")
            .getUnclippedBoundsInRoot()
            .left

    private fun bodyTop(rowId: String): Dp =
        composeRule.onNodeWithTag("conversation_list_item_$rowId")
            .getUnclippedBoundsInRoot()
            .top

    @Test
    fun scrolledToNewest_signal_firesTrueForPagedList() {
        // S10/T10.1 特征测试锁定(票面"scroll-to-newest 信号在 LazyPagingItems 下等价"):
        // reverseLayout 列表停在顶部 = firstVisibleItemIndex == 0 = DESC 最新;分页读面
        // 不改变信号语义(LazyColumn 的 firstVisibleItemIndex 对 items(count) 计数一致)。
        var latest: Boolean? = null
        setContent(
            items = listOf(alice, bob, carol),
            onScrolledToNewestChanged = { latest = it },
        )
        composeRule.waitUntil { latest != null }
        assertEquals(true, latest)
    }

    @Test
    fun rendersItemsWithDraftPrefixAndBadges() {
        setContent(items = listOf(alice, bob, carol))

        composeRule.onNodeWithTag("conversation_list_item_1").assertIsDisplayed()
        composeRule.onNodeWithTag("conversation_list_item_2").assertIsDisplayed()
        // 草稿优先替换摘要并带前缀(showDraft → displaySnippet,旧 ConversationListItemView:237-238)。
        composeRule.onNodeWithText("Draft: unfinished").assertExists()
        // 未读点:!isRead && !showDraft(旧 :194 —— 草稿抑制未读指示,bob 无未读点)。
        // 徽标在可点击卡片内,语义被合并树收编,断言走 unmerged 树。
        composeRule.onAllNodesWithTag("conversation_list_unread_2", useUnmergedTree = true)
            .fetchSemanticsNodes().let { assertTrue("bob must not show unread dot", it.isEmpty()) }
        composeRule.onAllNodesWithTag("conversation_list_unread_3", useUnmergedTree = true)
            .fetchSemanticsNodes().let { assertTrue("carol must show unread dot", it.isNotEmpty()) }
        composeRule.onAllNodesWithTag("conversation_list_error_2", useUnmergedTree = true)
            .fetchSemanticsNodes().let { assertTrue("bob must show error icon", it.isNotEmpty()) }
        composeRule.onNodeWithTag("conversation_list_fab").assertIsDisplayed() // FAB 仅主列表
    }

    @Test
    fun emptyStateAndNoFabWhenArchivedMode() {
        setContent(items = emptyList(), archiveMode = ArchiveMode.ARCHIVED)

        composeRule.onNodeWithTag("conversation_list_empty").assertIsDisplayed()
        // 归档模式无新建 FAB(旧 ConversationListFragment.java:223-224)。
        composeRule.onNodeWithTag("conversation_list_fab").assertDoesNotExist()
    }

    @Test
    fun clickInvokesOpenCallbackWhenNotInSelectionMode() {
        var opened: String? = null
        setContent(
            items = listOf(alice),
            onConversationClick = { opened = it },
        )

        composeRule.onNodeWithTag("conversation_list_item_1").performClick()

        assertEquals("1", opened)
    }

    @Test
    fun selectionModeClicksAndActions() {
        var toggled: String? = null
        var archived: Boolean? = null
        var deleted = false
        setContent(
            items = listOf(alice),
            state = ConversationListUiState(
                selectedIds = setOf("1"), // 已处于多选态
            ),
            onToggleSelection = { id, _, _ -> toggled = id },
            onArchiveSelection = { archived = it },
            onDeleteSelection = { deleted = true },
        )

        // 多选态普通点击 = 翻选,不触发打开(AbstractConversationListActivity:237-241)。
        composeRule.onNodeWithTag("conversation_list_item_1").performClick()
        assertEquals("1", toggled)

        // 非归档模式顶栏:归档 + 删除。
        composeRule.onNodeWithTag("conversation_list_action_archive").performClick()
        assertEquals(true, archived)
        composeRule.onNodeWithTag("conversation_list_action_delete").performClick()
        assertEquals(true, deleted)
    }

    /**
     * 规格 ⑦ D7/W1:长按行不再直接翻选,而是弹动作浮层(标题 = 会话名 + 多选/归档/删除
     * 三项)。此前这条断言是 `longClickTogglesSelection`,它的"唯一允许的既有失败"例外
     * 随本票作废(⑦ §11 G10 措辞变更)。
     */
    @Test
    fun longClickOpensActionSheet() {
        setContent(items = listOf(alice))

        composeRule.onNodeWithTag("conversation_list_item_1").performTouchInput { longClick() }

        composeRule.onNodeWithTag("conversation_list_sheet_title").assertExists()
        composeRule.onNodeWithTag("conversation_list_sheet_select").assertExists()
        composeRule.onNodeWithTag("conversation_list_sheet_archive").assertExists()
        composeRule.onNodeWithTag("conversation_list_sheet_delete").assertExists()
    }

    /** 浮层首项接多选,且三个实参都取自被长按的那一行(⑦ §10.3)。 */
    @Test
    fun actionSheetSelectItemTogglesSelection() {
        val row = alice.copy(otherParticipantNormalizedDestination = "+1 555 0100")
        var toggled: Triple<String, Long, String?>? = null
        setContent(
            items = listOf(row),
            onToggleSelection = { id, timestamp, destination ->
                toggled = Triple(id, timestamp, destination)
            },
        )

        composeRule.onNodeWithTag("conversation_list_item_1").performTouchInput { longClick() }
        composeRule.onNodeWithTag("conversation_list_sheet_select").performClick()

        assertEquals(Triple("1", row.timestamp, "+1 555 0100"), toggled)
    }

    @Test
    fun archivedMode_hasBackArrowAndNoOverflowMenu() {
        // 归档页是子屏:返回箭头承载 up 导航;查看归档/屏蔽/设置是主列表入口,不重复挂。
        setContent(items = listOf(alice), archiveMode = ArchiveMode.ARCHIVED)

        composeRule.onNodeWithTag("conversation_list_overflow_menu").assertDoesNotExist()
        composeRule.onNodeWithContentDescription("Back").assertExists()
    }

    /** U7(message_search):顶栏搜索入口两模式同挂(搜索覆盖归档,不按桶过滤)。 */
    @Test
    fun searchEntry_activeModeForwardsOnOpenSearch() {
        var opened = false
        setContent(items = listOf(alice), onOpenSearch = { opened = true })

        composeRule.onNodeWithTag("conversation_list_search").assertExists().performClick()
        composeRule.waitForIdle()
        assertTrue(opened)
    }

    @Test
    fun searchEntry_archivedModeVisible() {
        // 一次 setContent 一法(⑦ 纪律);归档模式的同 tag 入口存在即锁"两模式同挂"。
        setContent(items = listOf(alice), archiveMode = ArchiveMode.ARCHIVED)

        composeRule.onNodeWithTag("conversation_list_search").assertExists()
    }

    @Test
    fun swipeLeftInActiveMode_invokesSwipeArchive() {
        // ⑦-r3 两段式:左滑过阈值 → 行**驻留**在揭示位(什么都不执行),点那一格才归档。
        // confirmValueChange 只判阈值、不回弹(§17:回弹的旧契约随 D16 作废),
        // 行移除仍由数据失效驱动,静态替身里行保留在列表。
        var archivedId: String? = null
        setContent(items = listOf(alice), onSwipeArchive = { archivedId = it })

        revealRow(alice.id, ChatSwipeDirection.EndToStart)
        assertEquals("滑过线不执行任何事(D16)", null, archivedId)
        tapRevealedCell(alice.id, ChatSwipeDirection.EndToStart)

        assertEquals("1", archivedId)
    }

    @Test
    fun swipeInArchivedMode_invokesSwipeUnarchive() {
        // 归档页滑动语义翻转:同为左滑,动作格落取消归档(VM 委托面由
        // ConversationListViewModelTest.swipeUnarchive_undoSwipeUnarchive 裁判)。
        var unarchivedId: String? = null
        setContent(
            items = listOf(alice),
            archiveMode = ArchiveMode.ARCHIVED,
            onSwipeUnarchive = { unarchivedId = it },
        )

        revealRow(alice.id, ChatSwipeDirection.EndToStart)
        tapRevealedCell(alice.id, ChatSwipeDirection.EndToStart)

        assertEquals("1", unarchivedId)
    }

    /**
     * ⑦ §8.2 真值表第 1 行 + **W2**:偏好关闭时右滑 = 归档。
     * (今天右滑无条件 = 删除,`swipeToDelete` 形参根本没被分支读;本条就是那条变更的锁。)
     */
    @Test
    fun swipeRightWithoutPreference_archives() {
        var archivedId: String? = null
        var deletedId: String? = null
        setContent(
            items = listOf(alice),
            onSwipeArchive = { archivedId = it },
            onSwipeDelete = { id, _ -> deletedId = id },
        )

        revealRow(alice.id, ChatSwipeDirection.StartToEnd)
        tapRevealedCell(alice.id, ChatSwipeDirection.StartToEnd)

        assertEquals("1", archivedId)
        assertEquals(null, deletedId)
    }

    /** ⑦ §8.2 真值表第 2 行:偏好开启时右滑那一格 = 删除**确认**,删除本身留给"放着不动"那半边。 */
    @Test
    fun swipeRightWithPreference_defersDelete() {
        val confirmText = context.getString(R.string.conversation_list_swipe_delete_confirm)
        var archivedId: String? = null
        var deletedId: String? = null
        setContent(
            items = listOf(alice),
            swipeToDelete = true,
            onSwipeArchive = { archivedId = it },
            onSwipeDelete = { id, _ -> deletedId = id },
        )

        // 驻留的调用点证据:滑过线只是把格露出来,连确认条都不该浮出(D16)。
        revealRow(alice.id, ChatSwipeDirection.StartToEnd)
        composeRule.onNodeWithText(confirmText).assertDoesNotExist()

        tapRevealedCell(alice.id, ChatSwipeDirection.StartToEnd)

        // 精确匹配整条资源串:代码里再插一次行 id 就命中不了(D9)。
        composeRule.onNodeWithText(confirmText).assertExists()
        assertEquals(null, deletedId)
        assertEquals(null, archivedId)
    }

    /**
     * ⑦ §8.2 真值表第 2 行**左列**:偏好只改右滑那一格,左滑仍归档。
     * 锁的变异是"把 `swipeToDelete` 也读进 `endToStartActions`"——那条今天零覆盖。
     */
    @Test
    fun swipeLeftWithPreference_stillArchives() {
        var archivedId: String? = null
        var deletedId: String? = null
        setContent(
            items = listOf(alice),
            swipeToDelete = true,
            onSwipeArchive = { archivedId = it },
            onSwipeDelete = { id, _ -> deletedId = id },
        )

        revealRow(alice.id, ChatSwipeDirection.EndToStart)
        tapRevealedCell(alice.id, ChatSwipeDirection.EndToStart)

        assertEquals("1", archivedId)
        assertEquals(null, deletedId)
    }

    /** ⑦ §8.2 真值表第 3 行**右列**:归档页 + 偏好关 → 右滑那一格 = 取消归档(与左滑同动作)。 */
    @Test
    fun swipeRightInArchivedMode_unarchives() {
        var unarchivedId: String? = null
        var archivedId: String? = null
        setContent(
            items = listOf(alice),
            archiveMode = ArchiveMode.ARCHIVED,
            onSwipeArchive = { archivedId = it },
            onSwipeUnarchive = { unarchivedId = it },
        )

        revealRow(alice.id, ChatSwipeDirection.StartToEnd)
        tapRevealedCell(alice.id, ChatSwipeDirection.StartToEnd)

        assertEquals("1", unarchivedId)
        assertEquals(null, archivedId)
    }

    /** ⑦ §8.2 真值表第 4 行**右列**:归档页 + 偏好开 → 右滑那一格仍是删除确认(偏好跨页生效)。 */
    @Test
    fun swipeRightInArchivedModeWithPreference_defersDelete() {
        val confirmText = context.getString(R.string.conversation_list_swipe_delete_confirm)
        var unarchivedId: String? = null
        var deletedId: String? = null
        setContent(
            items = listOf(alice),
            archiveMode = ArchiveMode.ARCHIVED,
            swipeToDelete = true,
            onSwipeUnarchive = { unarchivedId = it },
            onSwipeDelete = { id, _ -> deletedId = id },
        )

        revealRow(alice.id, ChatSwipeDirection.StartToEnd)
        composeRule.onNodeWithText(confirmText).assertDoesNotExist()

        tapRevealedCell(alice.id, ChatSwipeDirection.StartToEnd)

        composeRule.onNodeWithText(confirmText).assertExists()
        assertEquals(null, deletedId)
        assertEquals(null, unarchivedId)
    }

    /** ⑦ §8.2 真值表第 4 行**左列**:归档页 + 偏好开 → 左滑仍取消归档,不触发删除。 */
    @Test
    fun swipeLeftInArchivedModeWithPreference_stillUnarchives() {
        var unarchivedId: String? = null
        var deletedId: String? = null
        setContent(
            items = listOf(alice),
            archiveMode = ArchiveMode.ARCHIVED,
            swipeToDelete = true,
            onSwipeUnarchive = { unarchivedId = it },
            onSwipeDelete = { id, _ -> deletedId = id },
        )

        revealRow(alice.id, ChatSwipeDirection.EndToStart)
        tapRevealedCell(alice.id, ChatSwipeDirection.EndToStart)

        assertEquals("1", unarchivedId)
        assertEquals(null, deletedId)
    }

    /**
     * ⑦ §18(W14 的跨行半边):同屏至多一行开着,而真相只有 Screen 那一格 `revealedRow`。
     *
     * 被这条杀掉的形状是"写回不过滤 `null`",以及"组件在首次组合那一帧就推当前值":两行探针实测
     * (⑦ §18)开第二行会把**两行一起**关回去,现象就是"永远开不到第二行"。全表其余手势条都是
     * 单行,看不见这一对缺陷,所以这条是本票唯一的双行面。
     *
     * "第一行确实收回"读**命中区**,不读节点计数(两行的动作格 `contentDescription` 是同一个串,
     * 数量分不出是谁):行关着时它右缘那一列坐的是正文,那一下因此落到 `onConversationClick`
     * 而不是 `onSwipeArchive`——与 `:core:chatui` T19/T21 同一手法。
     */
    @Test
    fun openingSecondRowKeepsTheSecondOpenAndClosesTheFirst() {
        var archivedId: String? = null
        var openedId: String? = null
        setContent(
            items = listOf(alice, bob),
            onSwipeArchive = { archivedId = it },
            onConversationClick = { openedId = it },
        )

        revealRow(alice.id, ChatSwipeDirection.EndToStart)
        assertEquals("a settled swipe must not execute", null, archivedId)

        // 第二行开出去的那一刻,第一行被挤回静置位(组件的 flingBehavior 只留一个锚点为当前值)。
        revealRow(bob.id, ChatSwipeDirection.EndToStart)

        // 正面锁:第二行还开着,点它让出来的那一格才收得到归档。写回不过滤 null 时两行在这一步
        // 之前就已经一起关上,这个回调永远不来。
        tapRevealedCell(bob.id, ChatSwipeDirection.EndToStart)
        assertEquals(bob.id, archivedId)

        // 反面锁:第一行右缘同一列现在归正文,那一下是"打开会话",不是归档。
        archivedId = null
        tapRevealedCell(alice.id, ChatSwipeDirection.EndToStart)
        assertEquals("a closed row must not expose its action cell", null, archivedId)
        assertEquals(alice.id, openedId)
    }

    /**
     * T14(⑦ §10.3):锁 **D9 + D13 + §8.5 矩阵**——删除确认的措辞与行为一致,
     * 且两条分支都可观测(第 5 步的 `Dismissed` 半边今天零覆盖,是本条的主要价值)。
     */
    @Test
    fun deleteConfirmWordingMatchesBehavior() {
        val host = SnackbarHostState()
        val confirmText = context.getString(R.string.conversation_list_swipe_delete_confirm)
        val cancelText = context.getString(R.string.conversation_list_action_cancel)
        val undoText = context.getString(R.string.conversation_list_action_undo)
        var deletedId: String? = null
        setContent(
            items = listOf(alice),
            swipeToDelete = true,
            snackbarHostState = host,
            onSwipeDelete = { id, _ -> deletedId = id },
        )

        // 2. 右滑驻留 + 点删除那一格 → 确认正文浮出,串里没有行 id(D9)。
        //    从**渲染出来的**那条正文里读(host 的实时 SnackbarData),不是拿资源串自己
        //    比自己 —— `assertFalse(confirmText.contains("1"))` 对常量断言,永远红不了。
        revealRow(alice.id, ChatSwipeDirection.StartToEnd)
        tapRevealedCell(alice.id, ChatSwipeDirection.StartToEnd)
        val rendered = checkNotNull(host.currentSnackbarData?.visuals?.message) {
            "the confirm snackbar must be live on the host"
        }
        composeRule.onNodeWithText(confirmText).assertExists()
        assertFalse("confirm wording must not embed the row id", rendered.contains(alice.id))

        // 3. 动作键 = "取消",不是"撤销"(D13:措辞按行为写)。
        composeRule.onNodeWithText(cancelText).assertExists()
        composeRule.onNodeWithText(undoText).assertDoesNotExist()

        // 4. 按"取消" = 放弃删除:ActionPerformed 那半边什么都不做。
        composeRule.onNodeWithText(cancelText).performClick()
        composeRule.waitForIdle()
        assertEquals(null, deletedId)

        // 5. 放着不动 = 执行删除:Dismissed 那半边(§3.9-3:只能由测试持有 host 来 dismiss)。
        //    第 2 步那一下点完已经把行收回(§17.5 的收尾),所以这里重新滑开一次再点。
        revealRow(alice.id, ChatSwipeDirection.StartToEnd)
        tapRevealedCell(alice.id, ChatSwipeDirection.StartToEnd)
        host.currentSnackbarData?.dismiss()
        composeRule.waitUntil("dismiss must execute the delete") { deletedId != null }

        assertEquals("1", deletedId)
    }

    @Test
    fun optimisticRemovedIds_hidesRowAndKeepsOthers() {
        // 乐观移除(VM removedIds):已发起归档/取消归档/删除、但分页失效尚未落地的行,
        // Screen 依 state 立即过滤——滑动/多选动作必须经由可观测状态驱动重组,单靠手势
        // reset 不够(屏无状态,行消失由 ConversationListViewModel._removedIds 驱动)。
        setContent(
            items = listOf(alice, bob),
            state = ConversationListUiState(removedIds = setOf("1")),
        )

        composeRule.onNodeWithTag("conversation_list_item_1").assertDoesNotExist()
        composeRule.onNodeWithTag("conversation_list_item_2").assertIsDisplayed()
    }

    /**
     * 规格 ②b §10.4(**只增不改**):群聊行的 `icon` 协议串必须投影成叠层,而不是把整串
     * 交给 Coil 失败后用**会话名**出一个首字母盘。两位成员 → `chat_avatar_stack_layer_0`
     * 与 `_1` 两个层节点(成员串的构造与写侧 `createAvatarUri` 的 `g` 分支同构)。
     */
    @Test
    fun groupConversationIconRendersStackInsteadOfSingleInitial() {
        val group = ConversationListItem(
            id = "4",
            name = "Alice, Bob",
            icon = "messaging://avatar/g" +
                "?p=messaging%3A%2F%2Favatar%2Fl%3Fn%3DAlice%26i%3Da" +
                "&p=messaging%3A%2F%2Favatar%2Fd%3Fi%3D%2B8613800002222",
            participantCount = 2,
            timestamp = System.currentTimeMillis(),
            isRead = true,
        )

        setContent(items = listOf(group))

        // 行是可点击的,子节点语义被合并树收编 —— 与同文件未读点/错误徽标同一手法走 unmerged 树。
        composeRule.onNodeWithTag("chat_avatar_stack_layer_0", useUnmergedTree = true).assertExists()
        composeRule.onNodeWithTag("chat_avatar_stack_layer_1", useUnmergedTree = true).assertExists()
    }

    /**
     * T21(⑦-r5 §19.4):滚动一发生,开着的那一行必须**当场收回**——三只门里"收回"这一只的唯一硬锁。
     *
     * 读数用**未裁剪**左缘:开着的行被 `Modifier.offset` 挪到 `-revealLimit`(实测 `-96.0.dp`),
     * 收回后回到 `0.0.dp`。裁剪版 `getBoundsInRoot()` 读不到这一位——父容器把越界的那一条裁掉,
     * 它恒返回 `left = 0.0.dp`(实测);而 [getUnclippedBoundsInRoot] 取的是子节点的布局位,
     * `offset` 挪得动它。这条比"点同一列看落到谁身上"更直白,后者留作反面读数(同文件 §18 的脸)。
     *
     * **滚动窗口必须是多事件拖拽**(§19.1 M-7 实测):同一段 60px 的路,`down → moveTo(一跳)→ up`
     * 让列表动了,但组合**从没提交过** `isScrollInProgress = true` 的那一帧,行原地不动;把路拆成
     * 三跳、四跳就观察到并收回了。这是注入事件与帧的节奏问题,不是产品缺陷,所以手势写成多跳——
     * 把它当契约失败去放宽组件,就退回 §3.1 那个被证死的形状。
     *
     * 前提两条,都不写死像素(同一段 60px 的路,三跳实测把行顶从 86 推到 416、四跳推到 304,
     * fling 距离随分步数变,写死数值只能靠运气绿):
     * ① 拖拽前 row8 不在组合里、`swipeUp()` 之后在(所以列表确实被手势驱动过);
     * ② 那一小步之后行顶**变大了**(列表真在动)且这一行还在屏里(所以"收回"不是"根本没滚"的假读数)。
     */
    @Test
    fun scrollingWhileARowIsOpenClosesThatRowBeforeTheCellCanBeTapped() {
        val rows = List(12) { index -> alice.copy(id = "row$index", name = "Row $index") }
        var clicked: String? = null
        var archives = 0
        setContent(
            items = rows,
            onConversationClick = { clicked = it },
            onSwipeArchive = { archives++ },
        )

        // 前提①:视口一开始只装得下 row0..row4(行高实测 96dp),row8 连组合都没有。
        composeRule.onNodeWithTag("conversation_list_item_row8").assertDoesNotExist()
        composeRule.onNodeWithTag("conversation_list").performTouchInput { swipeUp() }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("conversation_list_item_row8").assertIsDisplayed()

        // 取视口里靠上的那一行:下面还要往同侧再滚一步,靠底的行会被推出视口、节点被回收。
        revealRow("row8", ChatSwipeDirection.EndToStart)
        val topBeforeDrag = bodyTop("row8")
        assertEquals("揭示位 = 整行让出 revealLimit", -MessagingSwipe.revealLimit, bodyLeft("row8"))

        // 一小步纵向拖拽(多跳,见上面 M-7)。手指向下 = 列表往回滚,这一行不会顶出上缘。
        composeRule.onNodeWithTag("conversation_list").performTouchInput {
            down(center)
            moveTo(Offset(center.x, center.y + 15f))
            moveTo(Offset(center.x, center.y + 30f))
            moveTo(Offset(center.x, center.y + 45f))
            moveTo(Offset(center.x, center.y + 60f))
            up()
        }
        composeRule.waitForIdle()

        // 前提②:列表真在动,且这一行还在屏里。
        assertTrue(
            "the drag must actually scroll the list (top $topBeforeDrag -> ${bodyTop("row8")})",
            bodyTop("row8") > topBeforeDrag,
        )
        composeRule.onNodeWithTag("conversation_list_item_row8").assertIsDisplayed()
        // 正面锁:滚动一来就收回。调用点若还只读 `state.selectionMode`,这里仍是 -96dp,当场红。
        assertEquals("滚动必须已把开着的那一行收回", 0.dp, bodyLeft("row8"))

        // 反面读数:收回之后同一列那一下归正文(动作格不执行)。
        tapRevealedCell("row8", ChatSwipeDirection.EndToStart)
        assertEquals(0, archives)
        assertEquals("row8", clicked)
    }
}
