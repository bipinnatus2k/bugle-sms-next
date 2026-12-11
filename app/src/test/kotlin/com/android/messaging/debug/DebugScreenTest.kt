package com.android.messaging.debug

import android.content.ComponentName
import android.content.Context
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.test.core.app.ApplicationProvider
import dev.bipinnatus.messaging.core.data.dao.ConversationNameRow
import dev.bipinnatus.messaging.core.data.dao.DebugConversationRow
import dev.bipinnatus.messaging.core.data.dao.DebugDao
import dev.bipinnatus.messaging.core.data.dao.DebugMessageRow
import dev.bipinnatus.messaging.core.data.dao.DebugParticipantRow
import dev.bipinnatus.messaging.core.data.dao.DebugPendingRow
import dev.bipinnatus.messaging.core.data.dao.FailedNotificationRow
import dev.bipinnatus.messaging.core.data.dao.NotificationDao
import dev.bipinnatus.messaging.core.data.dao.UnreadNotificationRow
import dev.bipinnatus.messaging.core.data.receive.ReceiveSmsUseCaseResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.rules.TestRule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import java.util.concurrent.atomic.AtomicInteger

/**
 * 调试屏 UI 契约(Robolectric + Compose,PermissionCheckScreenSmokeTest 同款宿主登记):
 * 响应式导航(窄屏底栏/宽屏侧栏)、滚动页签定页 + Pager 一页一面板、操作条置顶、
 * ⓘ Tooltip(无关闭钮、点外关闭)、强制写入二次确认、状态完整标签、注入走用例缝。
 *
 * 宽度档用 Robolectric qualifiers 控窗宽:本类 `w390dp` = 竖屏底栏档,
 * [DebugScreenLandscapeTest] `w844dp` = 横屏/大屏侧栏档(Robolectric 的 window 宽
 * 在 setContent 后不可靠,分两个 @Config 类各自定型)。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = com.android.messaging.CharacterizationTestApplication::class, qualifiers = "w390dp")
class DebugScreenTest {

    private val fakePending = listOf(
        DebugPendingRow(id = 42L, conversationId = 7L, status = 7, receivedTimestamp = 100L, retryStart = 200L),
        DebugPendingRow(id = 43L, conversationId = 7L, status = 5, receivedTimestamp = 101L, retryStart = null),
    )

    private val fakeDao = object : DebugDao {
        override suspend fun conversations(limit: Int) = listOf(
            DebugConversationRow(11L, "10086", 300L, 0, "您的验证码是 482913"),
        )

        override suspend fun recentMessages(limit: Int) = listOf(
            DebugMessageRow(
                id = 42L, conversationId = 7L, status = 8, protocol = null,
                receivedTimestamp = 100L, seen = 0, read = 0, smsUri = null, retryStart = null,
            ),
        )

        override suspend fun participants() = listOf(
            DebugParticipantRow(21L, 1, "+8613800138000", "138 0013 8000", "测试联系人", "13800138000", 881L, 0),
        )

        override suspend fun participantsCount() = 1
        override suspend fun pendingMessages() = fakePending
        override suspend fun forceMessageStatus(messageId: Long, status: Int) { forced += (messageId to status) }
    }

    private val fakeNotificationDao = object : NotificationDao {
        override suspend fun unreadMessages(cutoffMillis: Long) = emptyList<UnreadNotificationRow>()
        override suspend fun failedMessages() = listOf(
            FailedNotificationRow(
                messageId = 42L, conversationId = 7L, textParts = null,
                receivedTimestamp = 100L, isSendFailure = true,
            ),
        )
        override suspend fun conversationNames(conversationIds: List<Long>) = emptyList<ConversationNameRow>()
    }

    private val forced = mutableListOf<Pair<Long, Int>>()
    private val injectCalls = AtomicInteger(0)

    private val receiveSms: suspend (String, String, Int) -> ReceiveSmsUseCaseResult = { _, _, _ ->
        injectCalls.incrementAndGet()
        ReceiveSmsUseCaseResult(
            subId = -1, inserted = true,
            conversationId = "conv-7", messageId = "msg-42", spamVerdict = null,
        )
    }

    /**
     * :app 的本地测试 APK 按 AGP 现行为打包生产 merged manifest——createComposeRule
     * 的空 Activity 宿主解析不到,在 compose 规则之前补登记(RuleChain 先序)。
     */
    private val registerComposeHostActivity = TestRule { base, _ ->
        val context = ApplicationProvider.getApplicationContext<Context>()
        Shadows.shadowOf(context.packageManager).addActivityIfNotPresent(
            ComponentName(context.packageName, "androidx.activity.ComponentActivity"),
        )
        base
    }

    private val composeTestRule = createComposeRule()

    @get:Rule
    val composeRule: TestRule = RuleChain
        .outerRule(registerComposeHostActivity)
        .around(composeTestRule)

    private fun setContent() {
        composeTestRule.setContent {
            dev.bipinnatus.messaging.core.designsystem.BugleTheme {
                DebugScreen(
                    debugDao = fakeDao,
                    notificationDao = fakeNotificationDao,
                    receiveSms = receiveSms,
                    transportMode = { "DEFAULT" },
                    envInfo = { "环境信息" },
                    syncStatus = { "同步状态" },
                    activeNotifications = { "tag : id" },
                    analyzePreview = { "verdict=CLEAN" },
                    runUpdateErrors = {},
                    onBack = {},
                )
            }
        }
        composeTestRule.waitForIdle()
    }

    private fun clickInspectMessageTable() {
        composeTestRule.clickInspectMessageTable()
    }

    // ---- 响应式导航:窄屏 = 底栏 ----

    @Test
    fun narrowWidthShowsBottomNavigationBar() {
        setContent()
        composeTestRule.onNodeWithTag(DebugScreenTags.NAV_BAR, useUnmergedTree = true).assertExists()
        composeTestRule.onNodeWithTag(DebugScreenTags.NAV_RAIL, useUnmergedTree = true).assertDoesNotExist()
        composeTestRule.onAllNodesWithText("注入", useUnmergedTree = true).onFirst().assertIsDisplayed()
        composeTestRule.onAllNodesWithText("日志与环境", useUnmergedTree = true).onFirst().assertIsDisplayed()
    }

    // ---- 滚动页签定页 + Pager 一页一面板 ----

    @Test
    fun inspectSectionShowsPendingFirstAndSwitchesToConversationTable() {
        setContent()
        composeTestRule.onNodeWithTag(DebugScreenTags.NAV_INSPECT, useUnmergedTree = true).performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("引擎在途队列", useUnmergedTree = true).assertExists()
        composeTestRule.onNodeWithText("注入接收短信", useUnmergedTree = true).assertDoesNotExist()
        composeTestRule.onNodeWithText("会话表", useUnmergedTree = true).performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("10086", substring = true, useUnmergedTree = true).assertExists()
        composeTestRule.onNodeWithText("引擎在途队列", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun sectionSwitchLandsOnHomePage() {
        setContent()
        composeTestRule.onNodeWithTag(DebugScreenTags.NAV_LOGS, useUnmergedTree = true).performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag(DebugScreenTags.PAGE_TITLE, useUnmergedTree = true)
            .assertTextContains("环形日志")
    }

    // ---- 操作条置顶(页头下、列表上方) ----

    @Test
    fun messageTablePagePutsCopyActionAboveList() {
        setContent()
        clickInspectMessageTable()
        composeTestRule.onNodeWithText("复制本表", useUnmergedTree = true).assertIsDisplayed()
        composeTestRule.onNodeWithText("#42", substring = true, useUnmergedTree = true).assertExists()
    }

    // ---- ⓘ Tooltip:无关闭钮、点外关闭 ----

    @Test
    fun infoTooltipOpensWithoutCloseButtonAndDismissesOnOutsideTap() {
        setContent()
        composeTestRule.onNodeWithContentDescription("分析预览说明").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("分析预览说明", useUnmergedTree = true).assertExists()
        composeTestRule.onNodeWithText("知道了", useUnmergedTree = true).assertDoesNotExist()
        composeTestRule.onNodeWithText("不落库、不发通知", substring = true, useUnmergedTree = true).assertExists()
        // 点捕获层本身的右下角空白(matchParentSize 全覆盖面板;页头标题不在捕获层之上,
        // pointerInput 派发按 z 序,只有捕获层自身吃到这次触摸才触发 dismiss)
        composeTestRule.onNodeWithTag(DebugScreenTags.PANEL_INJECT_ANALYZE, useUnmergedTree = true)
            .performTouchInput {
                down(Offset(x = (width - 2).toFloat(), y = (height - 2).toFloat()))
                up()
            }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("分析预览说明", substring = true, useUnmergedTree = true).assertDoesNotExist()
    }

    // ---- 在途队列行点击带入强制页 ----

    @Test
    fun pendingRowClickBringsIdToForcePage() {
        setContent()
        composeTestRule.onNodeWithTag(DebugScreenTags.NAV_INSPECT, useUnmergedTree = true).performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("#42", substring = true, useUnmergedTree = true).performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("强制消息状态", useUnmergedTree = true).assertExists()
        composeTestRule.onNodeWithTag(DebugScreenTags.FORCE_ID_FIELD, useUnmergedTree = true)
            .assertTextContains("42")
    }

    // ---- 强制写入:确认前不直写,确认后落库 ----

    @Test
    fun forceWriteRequiresConfirmationAndWritesOnConfirm() {
        setContent()
        composeTestRule.onNodeWithTag(DebugScreenTags.NAV_INSPECT, useUnmergedTree = true).performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("#42", substring = true, useUnmergedTree = true).performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("发送失败（终态）", substring = true, useUnmergedTree = true).assertExists()
        composeTestRule.onNodeWithTag(DebugScreenTags.FORCE_REQUEST_BUTTON, useUnmergedTree = true).performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("确认强制改写状态？", useUnmergedTree = true).assertExists()
        assertTrue("确认前不得直写库", forced.isEmpty())
        composeTestRule.onAllNodesWithText("强制写入", useUnmergedTree = true).onFirst().performClick()
        composeTestRule.waitForIdle()
        assertEquals(listOf(42L to 8), forced)
    }

    // ---- 注入走用例缝 ----

    @Test
    fun injectCallsUseCaseAndShowsResult() {
        setContent()
        composeTestRule.onNodeWithTag(DebugScreenTags.NAV_INJECT, useUnmergedTree = true).performClick()
        composeTestRule.waitForIdle()
        assertEquals(0, injectCalls.get()) // 切分区不触发用例
        composeTestRule.onNodeWithText("注入短信", useUnmergedTree = true).performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag(DebugScreenTags.INJECT_BUTTON, useUnmergedTree = true).performClick()
        composeTestRule.waitUntil(timeoutMillis = 5_000) {
            injectCalls.get() == 1
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("conv=conv-7", substring = true, useUnmergedTree = true).assertExists()
    }

    // ---- 环形日志页:复制/清空操作条置顶 ----

    @Test
    fun ringLogPageShowsCopyAndClear() {
        setContent()
        composeTestRule.onNodeWithTag(DebugScreenTags.NAV_LOGS, useUnmergedTree = true).performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("复制本页", useUnmergedTree = true).assertIsDisplayed()
        composeTestRule.onNodeWithText("清空", useUnmergedTree = true).assertExists()
    }
}

private fun ComposeTestRule.clickInspectMessageTable() {
    onNodeWithTag(DebugScreenTags.NAV_INSPECT, useUnmergedTree = true).performClick()
    waitForIdle()
    onNodeWithText("消息表", useUnmergedTree = true).performClick()
    waitForIdle()
}
