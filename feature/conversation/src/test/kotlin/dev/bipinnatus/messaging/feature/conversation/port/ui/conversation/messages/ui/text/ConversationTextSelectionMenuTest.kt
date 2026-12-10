package dev.bipinnatus.messaging.feature.conversation.port.ui.conversation.messages.ui.text

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performCustomAccessibilityActionWithLabel
import dev.bipinnatus.messaging.feature.conversation.port.data.conversation.model.ConversationId
import dev.bipinnatus.messaging.feature.conversation.port.ui.conversation.messages.ui.message.ConversationMessage
import dev.bipinnatus.messaging.feature.conversation.port.ui.conversation.preview.previewIncomingMessage
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * 「Select message」入口回归(用户真机反馈:点击无反应)。
 *
 * 菜单项与无障碍自定义动作走同一个 `state.selectMessage()`(文本选择宿主 →
 * 消息作用域 → onMessageLongClick)。真机长按在 Robolectric 下会触发 magnifier 崩溃
 * (仓库既有 gotcha),故从**无障碍动作**这一等价入口锁链路。
 */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ConversationTextSelectionMenuTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun `select message action invokes message long click`() {
        var longClicks = 0

        compose.setContent {
            ConversationTextSelectionHost(
                conversationId = ConversationId("1"),
                onCopyText = {},
            ) {
                ConversationMessage(
                    message = previewIncomingMessage(),
                    onMessageLongClick = { longClicks++ },
                )
            }
        }
        compose.waitForIdle()

        compose.onNodeWithText(PREVIEW_TEXT)
            .performCustomAccessibilityActionWithLabel(SELECT_MESSAGE_LABEL)
        compose.waitForIdle()

        assertEquals(1, longClicks)
    }

    private companion object {
        const val PREVIEW_TEXT = "Can you review this before tonight?"
        const val SELECT_MESSAGE_LABEL = "Select message"
    }
}
