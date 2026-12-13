package dev.bipinnatus.messaging.feature.spambox

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import dev.bipinnatus.messaging.core.domain.SpamMessage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * SpamboxScreen 的 Robolectric 冒烟(u9 T4;无 Hilt 无 VM——Screen 是无状态 + 全回调
 * 纯函数,行集直接喂静态列表,动作落记录器。MessageSearchScreenTest 同款支架)。
 * 覆盖:空态提示位、行渲染(发件者/摘要/未知发件人回退)、「不是垃圾」/删除/返回
 * 三回调路由。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SpamboxScreenTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    /** 资源串的取值面(Robolectric 默认 en;断言一律取资源,不重打文案)。 */
    private val context = ApplicationProvider.getApplicationContext<android.content.Context>()

    private fun row(messageId: String, sender: String?, snippet: String?) = SpamMessage(
        messageId = messageId,
        conversationId = "50",
        senderDestination = sender,
        snippet = snippet,
        receivedTimestamp = 1_000L,
    )

    /** 测试用状态装配(2026-12-12 重设计后 Screen 吃 [SpamboxUiState] 全回调形态)。 */
    private fun uiState(messages: List<SpamMessage>) = SpamboxUiState(
        loading = false,
        messages = messages,
    )

    private fun androidx.compose.ui.test.junit4.AndroidComposeTestRule<
        androidx.test.ext.junit.rules.ActivityScenarioRule<ComponentActivity>,
        ComponentActivity,
    >.setSpamboxContent(
        state: SpamboxUiState,
        onMarkNotSpam: (String, Boolean) -> Unit = { _, _ -> },
        onDelete: (String) -> Unit = {},
        onBack: () -> Unit = {},
    ) {
        setContent {
            SpamboxScreen(
                state = state,
                onQueryChange = {},
                onTierChange = {},
                onRowLongPress = {},
                onToggleSelected = {},
                onSelectAll = {},
                onExitSelection = {},
                onMarkNotSpam = onMarkNotSpam,
                onDelete = onDelete,
                onBatchRestore = {},
                onBatchDelete = {},
                onRetry = {},
                onBack = onBack,
            )
        }
    }

    @Test
    fun emptyState_showsHint() {
        composeRule.setSpamboxContent(state = uiState(emptyList()))

        composeRule.onNodeWithTag(SPAMBOX_EMPTY_TAG).assertIsDisplayed()
        composeRule.onNodeWithText(context.getString(R.string.spambox_empty))
            .assertIsDisplayed()
        composeRule.onNodeWithTag(SPAMBOX_LIST_TAG).assertDoesNotExist()
    }

    @Test
    fun rowsRender_andActionsRoute() {
        val notSpamClicks = mutableListOf<Pair<String, Boolean>>()
        composeRule.setSpamboxContent(
            state = uiState(
                listOf(
                    row("51", "15557654321", "促销回T退订"),
                    row("52", null, null),
                ),
            ),
            onMarkNotSpam = { id, allowSender -> notSpamClicks.add(id to allowSender) },
        )

        composeRule.onNodeWithText("15557654321").assertIsDisplayed()
        composeRule.onNodeWithText("促销回T退订").assertIsDisplayed()
        // 未知发件人回退行。
        composeRule.onNodeWithText(context.getString(R.string.spambox_unknown_sender))
            .assertIsDisplayed()

        // u10:「不是垃圾」先开确认框,确认(默认不勾白)才路由。
        composeRule.onAllNodesWithTag(SPAMBOX_NOT_SPAM_TAG)[0].performClick()
        composeRule.onNodeWithTag(SPAMBOX_CONFIRM_TAG).performClick()
        assertEquals(listOf("51" to false), notSpamClicks)
    }

    @Test
    fun rowDelete_opensConfirmDialog_thenRoutes() {
        val deleteClicks = mutableListOf<String>()
        // 单行(新行面较高,双行时第二行删除钮可落小窗可视区外,performClick
        // 按语义中心真实触摸会被裁——与旧版矮行不同)。
        composeRule.setSpamboxContent(
            state = uiState(listOf(row("52", null, null))),
            onDelete = deleteClicks::add,
        )

        // 删除二次确认:行删除按钮只开框,框确认才路由 onDelete。
        composeRule.onNodeWithTag(SPAMBOX_DELETE_TAG).performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(SPAMBOX_DELETE_CONFIRM_TAG).assertIsDisplayed()
        composeRule.onNodeWithTag(SPAMBOX_DELETE_CONFIRM_TAG).performClick()
        assertEquals(listOf("52"), deleteClicks)
    }

    @Test
    fun backButton_routes() {
        var back = 0
        composeRule.setSpamboxContent(
            state = uiState(emptyList()),
            onBack = { back++ },
        )

        composeRule.onNodeWithContentDescription(BACK_CONTENT_DESCRIPTION).performClick()
        assertEquals(1, back)
        assertTrue(formatReceived(1_000L).isNotBlank())
    }
}
