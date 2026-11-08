package dev.bipinnatus.messaging.feature.search

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.paging.compose.LazyPagingItems
import androidx.paging.compose.collectAsLazyPagingItems
import androidx.test.core.app.ApplicationProvider
import dev.bipinnatus.messaging.core.domain.MessageSearchResult
import dev.bipinnatus.messaging.core.domain.SelfSubscription
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * MessageSearchScreen 的 Robolectric 冒烟(U7;无 Hilt 无 VM——Screen 是无状态 + 全回调
 * 纯函数,数据走 staticPagedFlow 替身 / 回调落记录器。支架复刻 conversationlist 的
 * 静态分页样板)。覆盖:无复合维提示位、结果行渲染 + 点击路由、卡号滤片渲染与翻选回写、
 * 搜索框回写、无结果占位。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MessageSearchScreenTest {

    @get:Rule
    val composeRule = createComposeRule()

    /** 资源串的取值面(Robolectric 默认 en;断言一律取资源,不重打文案)。 */
    private val context = ApplicationProvider.getApplicationContext<android.content.Context>()

    private fun result(
        messageId: String,
        conversationId: String,
        title: String?,
        text: String?,
    ) = MessageSearchResult(
        messageId = messageId,
        conversationId = conversationId,
        conversationTitle = title,
        text = text,
        receivedTimestamp = System.currentTimeMillis(),
        subId = 0,
    )

    private val alice = result("11", "1", "Alice", "您的验证码是 8848")
    private val bob = result("12", "2", "Bob", "50% off today")

    private fun setMessageContent(
        state: MessageSearchUiState = MessageSearchUiState(),
        items: List<MessageSearchResult> = listOf(alice, bob),
        onQueryChange: (String) -> Unit = {},
        onToggleSubscription: (Int) -> Unit = {},
        onOpenResult: (conversationId: String, messageId: String) -> Unit = { _, _ -> },
    ) {
        setContent(state, items, onQueryChange, onToggleSubscription, onOpenResult)
        composeRule.waitForIdle()
    }

    private fun setContent(
        state: MessageSearchUiState,
        items: List<MessageSearchResult>,
        onQueryChange: (String) -> Unit,
        onToggleSubscription: (Int) -> Unit,
        onOpenResult: (conversationId: String, messageId: String) -> Unit,
    ) {
        composeRule.setContent {
            MaterialTheme {
                val results: LazyPagingItems<MessageSearchResult> =
                    staticPagedFlow(items).collectAsLazyPagingItems()
                MessageSearchScreen(
                    state = state,
                    results = results,
                    onQueryChange = onQueryChange,
                    onToggleSubscription = onToggleSubscription,
                    onOpenResult = onOpenResult,
                    onBack = {},
                )
            }
        }
    }

    @Test
    fun hint_showsWhenNoFacetActive() {
        setMessageContent()

        composeRule.onNodeWithTag("message_search_hint")
            .assertExists()
            .assertIsDisplayed()
        // 无复合维 = 无结果区。
        composeRule.onNodeWithTag("message_search_results").assertDoesNotExist()
    }

    @Test
    fun results_renderRows_andOpenConversationOnRowClick() {
        val opened = mutableListOf<Pair<String, String>>()
        // 结果区只在复合维激活时渲染(同 HintArea 三分支);给一个激活态的 query。
        // U7-b:点击落点 = (会话 id, 锚消息 id) 两参——会话页按 id 定位滚动。
        setMessageContent(
            state = MessageSearchUiState(query = "验证"),
            onOpenResult = { conversationId, messageId -> opened += conversationId to messageId },
        )

        composeRule.onNodeWithTag("message_search_results").assertExists()
        // 行标题与正文取资源内数据本串(标题/正文都随 result 传,不重打文案)。
        composeRule.onNodeWithText("Alice").assertExists()
        composeRule.onNodeWithText("Bob").assertExists()
        composeRule.onNodeWithText("您的验证码是 8848").assertExists()

        // 一处真实点击落全行(行内无嵌套可点,点击即行语义)。
        composeRule.onNodeWithTag("message_search_result_${alice.messageId}")
            .performClick()
        composeRule.waitForIdle()
        assertEquals(listOf(alice.conversationId to alice.messageId), opened)
    }

    @Test
    fun chips_renderForActiveSubscriptions_andForwardToggles() {
        val toggled = mutableListOf<Int>()
        setMessageContent(
            state = MessageSearchUiState(
                subscriptions = listOf(
                    SelfSubscription(subId = 0, displayName = "卡一"),
                    SelfSubscription(subId = 1, displayName = null), // 兜底名 SIM 1
                ),
                selectedSubIds = emptySet(),
            ),
            onToggleSubscription = { toggled += it },
        )

        composeRule.onNodeWithTag("message_search_sub_0").performClick()
        // 兜底名(可空 displayName → SIM n)同样可见:资源取值断言。
        composeRule.onNodeWithText(context.getString(R.string.message_search_sim_fallback, 1))
            .assertExists()
        composeRule.onNodeWithTag("message_search_sub_1").performClick()

        composeRule.waitForIdle()
        assertEquals(listOf(0, 1), toggled)
    }

    @Test
    fun searchField_forwardsInputToQueryChange() {
        val changed = mutableListOf<String>()
        setMessageContent(onQueryChange = { changed += it })

        composeRule.onNodeWithTag("message_search_field")
            .performTextInput("验证")

        composeRule.waitForIdle()
        assertEquals(listOf("验证"), changed)
    }

    @Test
    fun noResults_showsWhenFacetActiveAndListEmpty() {
        setMessageContent(
            state = MessageSearchUiState(query = "mystery"),
            items = emptyList(),
        )

        composeRule.onNodeWithTag("message_search_no_results")
            .assertExists()
            .assertIsDisplayed()
        composeRule.onNodeWithTag("message_search_results").assertDoesNotExist()
    }
}
