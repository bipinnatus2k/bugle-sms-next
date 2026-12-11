package com.android.messaging.debug

import android.content.ComponentName
import android.content.Context
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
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
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.rules.TestRule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config

/**
 * 宽屏档(844dp = 平板/横屏):导航应为侧栏(NavigationRail)形态。
 * 与 [DebugScreenTest](w390dp 底栏档)共用同一份契约,仅宽度档不同。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = com.android.messaging.CharacterizationTestApplication::class, qualifiers = "w844dp")
class DebugScreenLandscapeTest {

    private val fakeDao = object : DebugDao {
        override suspend fun conversations(limit: Int) = emptyList<DebugConversationRow>()
        override suspend fun recentMessages(limit: Int) = emptyList<DebugMessageRow>()
        override suspend fun participants() = emptyList<DebugParticipantRow>()
        override suspend fun participantsCount() = 0
        override suspend fun pendingMessages() = emptyList<DebugPendingRow>()
        override suspend fun forceMessageStatus(messageId: Long, status: Int) = Unit
    }

    private val fakeNotificationDao = object : NotificationDao {
        override suspend fun unreadMessages(cutoffMillis: Long) = emptyList<UnreadNotificationRow>()
        override suspend fun failedMessages() = emptyList<FailedNotificationRow>()
        override suspend fun conversationNames(conversationIds: List<Long>) = emptyList<ConversationNameRow>()
    }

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

    @Test
    fun wideWidthShowsNavigationRail() {
        composeTestRule.setContent {
            dev.bipinnatus.messaging.core.designsystem.BugleTheme {
                DebugScreen(
                    debugDao = fakeDao,
                    notificationDao = fakeNotificationDao,
                    receiveSms = { _, _, _ ->
                        ReceiveSmsUseCaseResultShim.result()
                    },
                    transportMode = { "DEFAULT" },
                    envInfo = { "" },
                    syncStatus = { "" },
                    activeNotifications = { "" },
                    analyzePreview = { "" },
                    runUpdateErrors = {},
                    onBack = {},
                )
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag(DebugScreenTags.NAV_RAIL, useUnmergedTree = true).assertExists()
        composeTestRule.onNodeWithTag(DebugScreenTags.NAV_BAR, useUnmergedTree = true).assertDoesNotExist()
        composeTestRule.onNodeWithText("日志与环境", useUnmergedTree = true).assertExists()
    }
}

private object ReceiveSmsUseCaseResultShim {
    fun result() = dev.bipinnatus.messaging.core.data.receive.ReceiveSmsUseCaseResult(
        subId = -1, inserted = false, conversationId = "", messageId = null, spamVerdict = null,
    )
}
