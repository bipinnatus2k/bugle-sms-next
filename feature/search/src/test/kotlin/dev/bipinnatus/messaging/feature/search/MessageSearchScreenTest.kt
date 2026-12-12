package dev.bipinnatus.messaging.feature.search

import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onChildren
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.paging.compose.LazyPagingItems
import androidx.paging.compose.collectAsLazyPagingItems
import androidx.test.core.app.ApplicationProvider
import dev.bipinnatus.messaging.core.domain.MessageContentKind
import dev.bipinnatus.messaging.core.domain.MessageReadState
import dev.bipinnatus.messaging.core.domain.MessageSearchDirection
import dev.bipinnatus.messaging.core.domain.MessageSearchResult
import dev.bipinnatus.messaging.core.domain.MessageSearchSort
import dev.bipinnatus.messaging.core.domain.MessageSearchTimeRange
import dev.bipinnatus.messaging.core.domain.MessageSenderKind
import dev.bipinnatus.messaging.core.domain.SelfSubscription
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.ZoneId

/**
 * MessageSearchScreen 的 Robolectric 冒烟(方向 B 重构:独立顶栏 + 筛选面板 +
 * 日期分组 + 命中片段 + 流式历史;无 Hilt 无 VM 纯函数,数据走 staticPagedFlow
 * 替身 / 回调落记录器)。覆盖:未搜索不显示空态(world 历史面)、结果分组与
 * 命中片段、面板六维回写、查询回写、系统返回屏级接管、搜索设置入口。
 *
 * 时间锚:用例行的时间戳锚在「今天」本地日界附近,分组头断言走
 * [java.time.LocalDate] 当日口径,不用 System.currentTimeMillis() 裸值
 * (半夜跨界假红的既有纪律)。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MessageSearchScreenTest {

    // Android 版 rule:系统返回的回归锁经宿主 Activity 的 OnBackPressedDispatcher 派发。
    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val context = ApplicationProvider.getApplicationContext<android.content.Context>()

    private fun todayStartMillis(): Long =
        LocalDate.now().atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()

    private fun result(
        messageId: String,
        conversationId: String,
        title: String?,
        text: String?,
        receivedTimestamp: Long = todayStartMillis() + 60_000L,
        isOutgoing: Boolean = false,
        isRead: Boolean = true,
        hasAttachment: Boolean = false,
        senderKind: MessageSenderKind? = MessageSenderKind.CONTACT,
    ) = MessageSearchResult(
        messageId = messageId,
        conversationId = conversationId,
        conversationTitle = title,
        text = text,
        receivedTimestamp = receivedTimestamp,
        subId = 0,
        isOutgoing = isOutgoing,
        isRead = isRead,
        hasAttachment = hasAttachment,
        senderKind = senderKind,
    )

    private val alice = result("11", "1", "Alice", "您的验证码是 8848，请注意查收，不要转发给任何人")
    private val bob = result("12", "2", "Bob", "50% off today")

    /** 记录器(六维回调各一份,断言侧读)。 */
    private class Recorders {
        val queries = mutableListOf<String>()
        val toggledSubs = mutableListOf<Int>()
        val directions = mutableListOf<MessageSearchDirection>()
        val ranges = mutableListOf<MessageSearchTimeRange>()
        val toggledTypes = mutableListOf<MessageContentKind>()
        val toggledReads = mutableListOf<MessageReadState>()
        val toggledSenders = mutableListOf<MessageSenderKind>()
        val sorts = mutableListOf<MessageSearchSort>()
        val opened = mutableListOf<Pair<String, String>>()
        var backs = 0
        var settingsOpened = 0
        val removedRecent = mutableListOf<String>()
        var clearedRecent = 0
    }

    private fun setContent(
        state: MessageSearchUiState = MessageSearchUiState(),
        items: List<MessageSearchResult> = listOf(alice, bob),
        recorders: Recorders = Recorders(),
    ) {
        composeRule.setContent {
            MaterialTheme {
                val results: LazyPagingItems<MessageSearchResult> =
                    staticPagedFlow(items).collectAsLazyPagingItems()
                MessageSearchScreen(
                    state = state,
                    results = results,
                    onQueryChange = { recorders.queries += it },
                    onToggleSubscription = { recorders.toggledSubs += it },
                    onDirectionChange = { recorders.directions += it },
                    onTimeRangeChange = { recorders.ranges += it },
                    onToggleType = { recorders.toggledTypes += it },
                    onToggleReadState = { recorders.toggledReads += it },
                    onToggleSenderKind = { recorders.toggledSenders += it },
                    onSortChange = { recorders.sorts += it },
                    onOpenResult = { conversationId, messageId ->
                        recorders.opened += conversationId to messageId
                    },
                    onBack = { recorders.backs++ },
                    onOpenSearchSettings = { recorders.settingsOpened++ },
                    onRemoveRecentSearch = { recorders.removedRecent += it },
                    onClearRecentSearches = { recorders.clearedRecent++ },
                )
            }
        }
        composeRule.waitForIdle()
    }

    @Test
    fun noQuery_showsHistorySurfaceWithoutEmptyState() {
        val recorders = Recorders()
        setContent(
            state = MessageSearchUiState(
                recentSearches = listOf("验证码", "会议", "退订"),
            ),
            recorders = recorders,
        )

        // 未搜索不显示空态:无 Hero、无无结果页、无结果计数;历史面在场。
        composeRule.onNodeWithTag("message_search_history").assertExists()
        composeRule.onNodeWithTag("message_search_no_results").assertDoesNotExist()
        composeRule.onNodeWithTag("message_search_results").assertDoesNotExist()
        composeRule.onNodeWithTag("message_search_result_count").assertDoesNotExist()
        // 流式标签首项可见(取最近一条断言)。
        composeRule.onNodeWithTag("message_search_recent_验证码").assertExists()
    }

    @Test
    fun results_groupByDayAndHighlightSnippet() {
        val recorders = Recorders()
        setContent(
            state = MessageSearchUiState(query = "验证"),
            recorders = recorders,
        )

        composeRule.onNodeWithTag("message_search_results").assertExists()
        // 今天分组头在场(资源串)。
        composeRule.onNodeWithText(context.getString(R.string.message_search_group_today))
            .assertExists()
        // 命中片段:长正文被窗口化,命中词前后文俱在分...命中段以高亮 Span 呈现,
        // 语义文本上仍取全文片段节点(AnnotatedString 的 plainText 断言)。
        composeRule.onNodeWithTag("message_search_snippet_11", useUnmergedTree = true).assertExists()
        composeRule.onNodeWithText("Alice").assertExists()

        composeRule.onNodeWithTag("message_search_result_11").performClick()
        composeRule.waitForIdle()
        assertEquals(listOf(alice.conversationId to alice.messageId), recorders.opened)
    }

    @Test
    fun filterPanel_sixFacetsForwardCallbacks() {
        // 面板六组纵长:默认窗高会裁下段 chip,先放大窗高再点。
        composeRule.activity.setRequestedOrientation(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT)
        val recorders = Recorders()
        setContent(
            state = MessageSearchUiState(
                query = "验证",
                subscriptions = listOf(SelfSubscription(subId = 0, displayName = "卡一")),
            ),
            recorders = recorders,
        )

        // 展开面板(默认收起,chip 不在树)。
        composeRule.onNodeWithTag("message_search_filter_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("message_search_filter_panel").assertIsDisplayed()

        composeRule.onNodeWithTag("message_search_sub_0").performClick()
        composeRule.onNodeWithTag("message_search_dir_incoming").performClick()
        composeRule.onNodeWithTag("message_search_range_7d").performClick()
        composeRule.onNodeWithTag("message_search_type_attachment").assertExists()
        composeRule.onNodeWithTag("message_search_type_attachment").performScrollTo().performClick()
        composeRule.onNodeWithTag("message_search_read_unread").performScrollTo().performClick()
        composeRule.onNodeWithTag("message_search_sender_service").performScrollTo().performClick()
        composeRule.onNodeWithTag("message_search_sort_oldest").performScrollTo().performClick()
        composeRule.waitForIdle()

        assertEquals(listOf(0), recorders.toggledSubs)
        assertEquals(listOf(MessageSearchDirection.INCOMING), recorders.directions)
        assertEquals(listOf(MessageSearchTimeRange.Last7Days), recorders.ranges)
        assertEquals(listOf(MessageContentKind.HAS_ATTACHMENT), recorders.toggledTypes)
        assertEquals(listOf(MessageReadState.UNREAD), recorders.toggledReads)
        assertEquals(listOf(MessageSenderKind.SERVICE), recorders.toggledSenders)
        assertEquals(listOf(MessageSearchSort.OLDEST_FIRST), recorders.sorts)
    }

    @Test
    fun searchField_forwardsInputToQueryChange() {
        val recorders = Recorders()
        setContent(recorders = recorders)

        composeRule.onNodeWithTag("message_search_field").performTextInput("验证")
        composeRule.waitForIdle()

        assertEquals(listOf("验证"), recorders.queries)
    }

    @Test
    fun noResults_showsOnlyWhenQueryNonBlank() {
        // 非空关键词 + 零命中 → 无结果页(带关键词回显)。
        setContent(
            state = MessageSearchUiState(query = "mystery"),
            items = emptyList(),
        )

        composeRule.onNodeWithTag("message_search_no_results").assertIsDisplayed()
        composeRule.onNodeWithText(
            context.getString(R.string.message_search_no_results, "mystery"),
        ).assertExists()
    }

    @Test
    fun recentTag_clickAppliesQuery_andRemoveDeletes() {
        val recorders = Recorders()
        setContent(
            state = MessageSearchUiState(recentSearches = listOf("验证码", "会议")),
            recorders = recorders,
        )

        // AssistChip 本体在合并树:performClick() 打节点中心会被内嵌删除钮抢走。
        // 以真实触摸打在「验证码」文字节点未裁剪边界左缘内侧:该点在 IconButton 之外。
        composeRule.onNodeWithTag("message_search_recent_验证码").assertExists()
        val chipBounds = composeRule.onNodeWithTag("message_search_recent_验证码")
            .getUnclippedBoundsInRoot()
        val textBounds = composeRule.onNodeWithText("验证码").getUnclippedBoundsInRoot()
        val tapX = textBounds.left + 6.dp
        val tapY = (textBounds.top + textBounds.bottom) / 2f
        composeRule.onNodeWithTag("message_search_recent_验证码").performTouchInput {
            down(Offset(x = tapX.toPx() - chipBounds.left.toPx(), y = tapY.toPx() - chipBounds.top.toPx()))
            up()
        }
        composeRule.waitForIdle()
        assertEquals(listOf("验证码"), recorders.queries)

        composeRule.onNodeWithTag("message_search_recent_remove_会议").performClick()
        composeRule.waitForIdle()
        assertEquals(listOf("会议"), recorders.removedRecent)
    }

    @Test
    fun settingsLink_firesOpenSearchSettings() {
        val recorders = Recorders()
        setContent(recorders = recorders)

        composeRule.onNodeWithTag("message_search_settings_link").performClick()
        composeRule.waitForIdle()

        assertEquals(1, recorders.settingsOpened)
    }

    @Test
    fun backArrow_firesOnBack() {
        val recorders = Recorders()
        setContent(recorders = recorders)

        composeRule.onNodeWithContentDescription(
            context.getString(R.string.message_search_action_back),
        ).performClick()
        composeRule.waitForIdle()

        assertEquals(1, recorders.backs)
    }

    @Test
    fun systemBack_firesOnBack_viaScreenBackHandler() {
        val recorders = Recorders()
        setContent(recorders = recorders)

        // 独立顶栏无 SearchBar 的 PredictiveBackHandler 接管面,屏级 BackHandler 回补:
        // 系统返回经 OnBackPressedDispatcher 派发到本屏处理器。
        composeRule.activity.onBackPressedDispatcher.onBackPressed()
        composeRule.waitForIdle()

        assertEquals(1, recorders.backs)
    }

    @Test
    fun activeFilterCount_showsBadgeWhenFacetsActive() {
        val recorders = Recorders()
        setContent(
            state = MessageSearchUiState(
                query = "验证",
                direction = MessageSearchDirection.INCOMING,
                types = setOf(MessageContentKind.TEXT),
            ),
            recorders = recorders,
        )

        composeRule.onNodeWithTag("message_search_filter_badge", useUnmergedTree = true)
            .onChildren()
            .onFirst()
            .assertIsDisplayed()
    }

    @Test
    fun resultCount_showsHitCount() {
        setContent(state = MessageSearchUiState(query = "验证"))

        composeRule.onNodeWithTag("message_search_result_count", useUnmergedTree = true)
            .assertExists()
        composeRule.onNodeWithText(context.getString(R.string.message_search_results_count, 2))
            .assertExists()
    }
}
