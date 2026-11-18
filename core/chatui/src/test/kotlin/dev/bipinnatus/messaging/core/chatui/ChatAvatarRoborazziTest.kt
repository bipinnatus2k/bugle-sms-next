package dev.bipinnatus.messaging.core.chatui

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

// ChatAvatar 的 Roborazzi 截图测试(ticket screenshot-testing)。
//
// 引擎与既有像素断言相同(Robolectric NATIVE graphics),差异只在断言形态:
// captureRoboImage 把节点渲染成 PNG,与 src/test/snapshots/images/ 下的金标准图比对。
// 录制走 recordRoborazziDebug、验证走 verifyRoborazziDebug —— 两者均为独立任务,
// 不进 check(用户裁定 2026-11-19)。金标准图与 layoutlib 系引擎(Paparazzi /
// 官方 preview 截图工具)互不通用,各自目录隔离。
//
// 主题锁死 `darkTheme = false, dynamicColor = false`:dynamicColor=true 在 API 34 上走
// dynamicLightColorScheme,Robolectric 里那是框架 stub 调色板而非仓库的 LightColors,
// 且真实设备随壁纸漂移 —— 金标准图要测的是仓库自己的设计色,所以两参全锁(全轨统一)。
//
// qualifiers 锁 Pixel7(w412dp-h915dp):窗口尺寸进金标准图,不锁则 PNG 尺寸随
// Robolectric 默认窗口漂移,verify 必假红。
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = RobolectricDeviceQualifiers.Pixel7)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ChatAvatarRoborazziTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun captureFallbackAvatar_listSize() {
        compose.setContent {
            BugleTheme(darkTheme = false, dynamicColor = false) {
                ChatAvatar(
                    name = "张三",
                    photoUri = null,
                    size = MessagingAvatarSize.list,
                    modifier = Modifier.testTag("avatar"),
                )
            }
        }
        compose.onNodeWithTag("avatar")
            .captureRoboImage("src/test/snapshots/images/ChatAvatar_fallback_list.png")
    }

    @Test
    fun captureFallbackAvatar_chipSize() {
        compose.setContent {
            BugleTheme(darkTheme = false, dynamicColor = false) {
                ChatAvatar(
                    name = "Alice",
                    photoUri = null,
                    size = MessagingAvatarSize.chip,
                    modifier = Modifier.testTag("avatar"),
                )
            }
        }
        compose.onNodeWithTag("avatar")
            .captureRoboImage("src/test/snapshots/images/ChatAvatar_fallback_chip.png")
    }
}
