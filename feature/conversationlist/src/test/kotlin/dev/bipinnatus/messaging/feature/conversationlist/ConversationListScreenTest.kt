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

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.paging.compose.collectAsLazyPagingItems
import dev.bipinnatus.messaging.core.domain.ArchiveMode
import dev.bipinnatus.messaging.core.domain.ConversationListItem
import org.junit.Assert.assertEquals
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
        onToggleSelection: (String, Long, String?) -> Unit = { _, _, _ -> },
        onArchiveSelection: (Boolean) -> Unit = {},
        onDeleteSelection: () -> Unit = {},
        onClearSelection: () -> Unit = {},
        onScrolledToNewestChanged: (Boolean) -> Unit = {},
        onSwipeArchive: (String) -> Unit = {},
        onSwipeUnarchive: (String) -> Unit = {},
        onSwipeDelete: (String, Long) -> Unit = { _, _ -> },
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
                    onToggleSelection = onToggleSelection,
                    onArchiveSelection = onArchiveSelection,
                    onDeleteSelection = onDeleteSelection,
                    onClearSelection = onClearSelection,
                    onScrolledToNewestChanged = onScrolledToNewestChanged,
                    onSwipeArchive = onSwipeArchive,
                    onSwipeUnarchive = onSwipeUnarchive,
                    onSwipeDelete = onSwipeDelete,
                )
            }
        }
        composeRule.waitForIdle()
    }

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

    @Test
    fun longClickTogglesSelection() {
        var toggled: String? = null
        setContent(
            items = listOf(alice),
            onToggleSelection = { id, _, _ -> toggled = id },
        )

        composeRule.onNodeWithTag("conversation_list_item_1").performTouchInput { longClick() }

        assertEquals("1", toggled)
    }

    @Test
    fun archivedMode_hasBackArrowAndNoOverflowMenu() {
        // 归档页是子屏:返回箭头承载 up 导航;查看归档/屏蔽/设置是主列表入口,不重复挂。
        setContent(items = listOf(alice), archiveMode = ArchiveMode.ARCHIVED)

        composeRule.onNodeWithTag("conversation_list_overflow_menu").assertDoesNotExist()
        composeRule.onNodeWithContentDescription("Back").assertExists()
    }

    @Test
    fun swipeLeftInActiveMode_invokesSwipeArchive() {
        // 左滑过阈值即触发归档回调;confirmValueChange 恒回弹,行不落 dismissed 位
        // (行移除由数据失效驱动,静态替身里行保留在列表)。
        var archivedId: String? = null
        setContent(items = listOf(alice), onSwipeArchive = { archivedId = it })

        composeRule.onNodeWithTag("conversation_list_item_1").performTouchInput { swipeLeft() }
        composeRule.waitUntil("swipe archive callback must fire") { archivedId != null }

        assertEquals("1", archivedId)
    }

    @Test
    fun swipeInArchivedMode_invokesSwipeUnarchive() {
        // 归档页滑动语义翻转:同为左滑,回调落取消归档(VM 委托面由
        // ConversationListViewModelTest.swipeUnarchive_undoSwipeUnarchive 裁判)。
        var unarchivedId: String? = null
        setContent(
            items = listOf(alice),
            archiveMode = ArchiveMode.ARCHIVED,
            onSwipeUnarchive = { unarchivedId = it },
        )

        composeRule.onNodeWithTag("conversation_list_item_1").performTouchInput { swipeLeft() }
        composeRule.waitUntil("swipe unarchive callback must fire") { unarchivedId != null }

        assertEquals("1", unarchivedId)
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
}
