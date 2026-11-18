package dev.bipinnatus.messaging.core.chatui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Archive
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import com.github.takahirom.roborazzi.RobolectricDeviceQualifiers
import com.github.takahirom.roborazzi.captureRoboImage
import dev.bipinnatus.messaging.core.designsystem.BugleTheme
import dev.bipinnatus.messaging.core.designsystem.MessagingSwipe
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

// ChatSwipeToReveal 的 Roborazzi 截图测试(ticket screenshot-testing)。
//
// **揭示态是 Roborazzi 独有的价值**:交互后的状态快照(动作层配色 + 让出的格子)是
// 手工像素断言与官方 preview 工具都覆盖不到的面 —— preview 渲染不了"拖过之后"。
//
// 揭示走受控 `revealed` 参数(组件内 LaunchedEffect 把锚点动画收敛,waitForIdle 泵到
// settle;⑦-r3 实测受控开合过 confirmValueChange 的门),不走真实拖拽 —— 拖拽路径的
// 行为已有 ChatSwipeToRevealTest 的语义断言,这里只锁视觉。主题/窗口锁定理由见
// [ChatAvatarRoborazziTest] 头注(全轨统一)。
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = RobolectricDeviceQualifiers.Pixel7)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ChatSwipeToRevealRoborazziTest {

    @get:Rule
    val compose = createComposeRule()

    /** 归档(右滑,StartToEnd)+ 删除(左滑,EndToStart):短信应用的两侧标准动作。 */
    @Composable
    private fun archiveAndDeleteActions() = listOf(
        ChatSwipeAction(
            icon = Icons.Default.Archive,
            onClick = {},
            backgroundColor = MaterialTheme.colorScheme.primary,
            contentDescription = "archive",
        ),
    ) to listOf(
        ChatSwipeAction(
            icon = Icons.Default.Delete,
            onClick = {},
            backgroundColor = MaterialTheme.colorScheme.error,
            contentDescription = "delete",
        ),
    )

    private fun setContent(revealed: ChatSwipeDirection?) {
        compose.setContent {
            BugleTheme(darkTheme = false, dynamicColor = false) {
                val (startToEnd, endToStart) = archiveAndDeleteActions()
                ChatSwipeToReveal(
                    startToEndActions = startToEnd,
                    endToStartActions = endToStart,
                    revealLimit = MessagingSwipe.revealLimit,
                    threshold = MessagingSwipe.threshold,
                    revealed = revealed,
                    onRevealedChange = {},
                    modifier = Modifier.fillMaxWidth().testTag("reveal"),
                ) {
                    ChatListRow(
                        onClick = {},
                        headlineContent = { Text("Alice") },
                        supportingContent = { Text("hello there") },
                        modifier = Modifier.fillMaxWidth().testTag("content"),
                    )
                }
            }
        }
        compose.waitForIdle()
    }

    @Test
    fun captureClosedRow() {
        setContent(revealed = null)
        compose.onNodeWithTag("reveal")
            .captureRoboImage("src/test/snapshots/images/ChatSwipeToReveal_closed.png")
    }

    @Test
    fun captureRevealedRow_endToStart() {
        setContent(revealed = ChatSwipeDirection.EndToStart)
        compose.onNodeWithTag("reveal")
            .captureRoboImage("src/test/snapshots/images/ChatSwipeToReveal_revealed_endToStart.png")
    }
}
