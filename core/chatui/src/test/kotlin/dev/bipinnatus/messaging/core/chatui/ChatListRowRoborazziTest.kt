package dev.bipinnatus.messaging.core.chatui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import com.github.takahirom.roborazzi.RobolectricDeviceQualifiers
import com.github.takahirom.roborazzi.captureRoboImage
import dev.bipinnatus.messaging.core.designsystem.BugleTheme
import dev.bipinnatus.messaging.core.designsystem.MessagingAvatarSize
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

// ChatListRow 的 Roborazzi 截图测试(ticket screenshot-testing)。
//
// 四槽布局(leading / body / trailing)+ 选中底色是这张行图要锁的面:行是自研
// SubcomposeLayout(gotcha 8),不踩 m3 ListItem,所以金标准图记录的是本仓令牌的
// 真实排版。主题与窗口尺寸的锁定理由见 [ChatAvatarRoborazziTest] 头注(全轨统一)。
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = RobolectricDeviceQualifiers.Pixel7)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ChatListRowRoborazziTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun capturePlainRow() {
        compose.setContent {
            BugleTheme(darkTheme = false, dynamicColor = false) {
                ChatListRow(
                    onClick = {},
                    headlineContent = { Text("Alice") },
                    supportingContent = { Text("hello there") },
                    trailingContent = { Text("10:24") },
                    leadingContent = {
                        ChatAvatar(name = "Alice", photoUri = null, size = MessagingAvatarSize.list)
                    },
                    modifier = Modifier.fillMaxWidth().testTag("row"),
                )
            }
        }
        compose.onNodeWithTag("row")
            .captureRoboImage("src/test/snapshots/images/ChatListRow_plain.png")
    }

    @Test
    fun captureSelectedRow() {
        compose.setContent {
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
                    modifier = Modifier.fillMaxWidth().testTag("row"),
                )
            }
        }
        compose.onNodeWithTag("row")
            .captureRoboImage("src/test/snapshots/images/ChatListRow_selected.png")
    }
}
