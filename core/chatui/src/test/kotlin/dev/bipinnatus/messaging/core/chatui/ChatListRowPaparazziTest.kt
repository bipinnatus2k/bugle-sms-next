package dev.bipinnatus.messaging.core.chatui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import app.cash.paparazzi.DeviceConfig
import app.cash.paparazzi.Paparazzi
import dev.bipinnatus.messaging.core.designsystem.BugleTheme
import dev.bipinnatus.messaging.core.designsystem.MessagingAvatarSize
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

// ChatListRow 的 Paparazzi 截图测试(ticket screenshot-testing)。
//
// layoutlib 引擎,与 Roborazzi 轨(NATIVE graphics)金标准图互不通用;全屏帧
// (PIXEL_5)组件居左上,取景与 Roborazzi 的节点级捕获刻意不同 —— 这是"另一只眼",
// 不是同一张图的第二份拷贝。主题锁定理由见 ChatAvatarRoborazziTest 头注(全轨统一)。
@RunWith(JUnit4::class)
class ChatListRowPaparazziTest {

    @get:Rule
    val paparazzi = Paparazzi(
        deviceConfig = DeviceConfig.PIXEL_5,
        theme = "android:Theme.Material.Light.NoActionBar",
    )

    @Test
    fun capturePlainRow() {
        paparazzi.snapshot {
            BugleTheme(darkTheme = false, dynamicColor = false) {
                ChatListRow(
                    onClick = {},
                    headlineContent = { Text("Alice") },
                    supportingContent = { Text("hello there") },
                    trailingContent = { Text("10:24") },
                    leadingContent = {
                        ChatAvatar(name = "Alice", photoUri = null, size = MessagingAvatarSize.list)
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }

    @Test
    fun captureSelectedRow() {
        paparazzi.snapshot {
            BugleTheme(darkTheme = false, dynamicColor = false) {
                ChatListRow(
                    onClick = {},
                    headlineContent = { Text("Alice") },
                    supportingContent = { Text("hello there") },
                    trailingContent = { Text("10:24") },
                    leadingContent = {
                        ChatAvatar(name = "Alice", photoUri = null, size = MessagingAvatarSize.list)
                    },
                    selected = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}
