package dev.bipinnatus.messaging.core.chatui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Archive
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import app.cash.paparazzi.DeviceConfig
import app.cash.paparazzi.Paparazzi
import dev.bipinnatus.messaging.core.designsystem.BugleTheme
import dev.bipinnatus.messaging.core.designsystem.MessagingSwipe
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

// ChatSwipeToReveal 的 Paparazzi 截图测试(ticket screenshot-testing)。
//
// revealed 探针已裁决(2026-11-19):paparazzi 虽自驱 choreographer 帧循环,受控
// revealed 的锚点动画仍渲染出**关闭位** —— 与官方工具同样不泵收敛,交互后状态归
// Roborazzi 独有(双 layoutlib 引擎实证)。本轨只锁关闭态。
@RunWith(JUnit4::class)
class ChatSwipeToRevealPaparazziTest {

    @get:Rule
    val paparazzi = Paparazzi(
        deviceConfig = DeviceConfig.PIXEL_5,
        theme = "android:Theme.Material.Light.NoActionBar",
    )

    /** 归档(右滑,StartToEnd)+ 删除(左滑,EndToStart):与 Roborazzi 轨同一动作面。 */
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

    @Test
    fun captureClosedRow() {
        paparazzi.snapshot {
            BugleTheme(darkTheme = false, dynamicColor = false) {
                val (startToEnd, endToStart) = archiveAndDeleteActions()
                ChatSwipeToReveal(
                    startToEndActions = startToEnd,
                    endToStartActions = endToStart,
                    revealLimit = MessagingSwipe.revealLimit,
                    threshold = MessagingSwipe.threshold,
                    revealed = null,
                    onRevealedChange = {},
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    ChatListRow(
                        onClick = {},
                        headlineContent = { Text("Alice") },
                        supportingContent = { Text("hello there") },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
    }
}
