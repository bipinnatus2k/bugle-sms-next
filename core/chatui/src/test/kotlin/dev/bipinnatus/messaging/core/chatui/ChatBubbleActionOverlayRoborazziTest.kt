package dev.bipinnatus.messaging.core.chatui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.RobolectricDeviceQualifiers
import com.github.takahirom.roborazzi.captureScreenRoboImage
import dev.bipinnatus.messaging.core.designsystem.BugleTheme
import dev.bipinnatus.messaging.core.designsystem.MessagingBubble
import dev.bipinnatus.messaging.core.designsystem.MessagingSpacing
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

// 长按浮层(预览气泡 + 动作卡)的 Roborazzi 截图测试(ticket screenshot-testing;2026-11-19
// R10 样式修复)。
//
// 引擎分工(实测):浮层是独立 Dialog 窗,只有 Roborazzi 的 captureScreenRoboImage 能把
// **所有窗根**合成一张图——Paparazzi 只拿到预览气泡(丢压暗层与动作卡),官方 test-suites
// 轨能拿到压暗层/预览但拿不到动作卡(AnimatedVisibility 首帧不泵)。所以本文件锁**真实
// 组件与真实摆位**,layoutlib 两轨只做静态 still life(见 ChatBubbleActionOverlayStaticPreviews
// 与 ChatBubbleActionOverlayPaparazziTest)。
//
// 确定性三锁(全轨统一):BugleTheme(darkTheme=false, dynamicColor=false) 锁仓库设计色、
// Pixel7 qualifiers 锁窗口尺寸、时间文案固定为常量(不读墙钟)。
@OptIn(ExperimentalRoborazziApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = RobolectricDeviceQualifiers.Pixel7)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ChatBubbleActionOverlayRoborazziTest {

    @get:Rule
    val compose = createComposeRule()

    private val actions = listOf(
        ChatBubbleAction(label = "Select", onClick = {}, icon = Icons.Filled.CheckCircle),
        ChatBubbleAction(label = "Copy text", onClick = {}, icon = Icons.Filled.ContentCopy),
    )

    @Composable
    private fun MetaCaption() {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(MessagingSpacing.xs),
            modifier = Modifier.padding(top = MessagingBubble.bottomLift),
        ) {
            Text(
                text = "SIM 1",
                style = MaterialTheme.typography.labelSmall,
                color = LocalContentColor.current,
            )
            Text(
                text = "10:24",
                style = MaterialTheme.typography.labelSmall,
                color = LocalContentColor.current,
            )
        }
    }

    @Composable
    private fun OverlayHost(
        outgoing: Boolean,
        body: String = "Hey, are we still on for dinner tonight?",
        previewFooter: (@Composable ColumnScope.() -> Unit)? = { MetaCaption() },
    ) {
        BugleTheme(darkTheme = false, dynamicColor = false) {
            ChatBubbleActionOverlay(
                expanded = true,
                onDismissRequest = {},
                actions = actions,
                outgoing = outgoing,
                cluster = ChatBubbleCluster.Isolated,
                anchor = Rect(left = 24f, top = 360f, right = 700f, bottom = 470f),
                paneTitle = "Message actions",
                previewFooter = previewFooter,
                preview = {
                    Text(
                        text = body,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(horizontal = MessagingBubble.bodyPaddingH),
                    )
                },
            )
        }
    }

    @Test
    fun captureIncomingOverlay() {
        compose.setContent { OverlayHost(outgoing = false) }
        compose.waitForIdle()
        compose.onNodeWithText("Select").assertExists()
        captureScreenRoboImage("src/test/snapshots/images/ChatBubbleActionOverlay_incoming.png")
    }

    @Test
    fun captureOutgoingOverlay() {
        compose.setContent { OverlayHost(outgoing = true) }
        compose.waitForIdle()
        compose.onNodeWithText("Select").assertExists()
        captureScreenRoboImage("src/test/snapshots/images/ChatBubbleActionOverlay_outgoing.png")
    }

    /** R10 的暴露面:短气泡下动作卡仍贴气泡起点边(旧实现会向左探出 56dp)。 */
    @Test
    fun captureShortIncomingOverlay() {
        compose.setContent { OverlayHost(outgoing = false, body = "Hi") }
        compose.waitForIdle()
        compose.onNodeWithText("Select").assertExists()
        captureScreenRoboImage("src/test/snapshots/images/ChatBubbleActionOverlay_short_incoming.png")
    }
}
