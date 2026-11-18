package dev.bipinnatus.messaging.core.chatui

import app.cash.paparazzi.DeviceConfig
import app.cash.paparazzi.Paparazzi
import dev.bipinnatus.messaging.core.designsystem.BugleTheme
import dev.bipinnatus.messaging.core.designsystem.MessagingAvatarSize
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

// ChatAvatar 的 Paparazzi 截图测试(ticket screenshot-testing,T0.4 探针)。
//
// 引擎是 layoutlib(Android Studio 预览引擎),与 Roborazzi(Robolectric NATIVE
// graphics)的金标准图互不通用 —— Paparazzi 默认落 src/test/snapshots/<Class>_<method>.png,
// Roborazzi 落 src/test/snapshots/images/,文件名模式不同,同目录不冲突但两套金标准图
// 各自独立比对。录制 recordPaparazziDebug / 验证 verifyPaparazziDebug,均独立任务不进
// check(用户裁定 2026-11-19)。
//
// 上游 2.0.0-alpha05.1 仅声明 AGP 9.0.0:本探针在 AGP 9.4.1 上验证,失败即整轨搁置。
@RunWith(JUnit4::class)
class ChatAvatarPaparazziTest {

    @get:Rule
    val paparazzi = Paparazzi(
        deviceConfig = DeviceConfig.PIXEL_5,
        theme = "android:Theme.Material.Light.NoActionBar",
    )

    @Test
    fun captureFallbackAvatar() {
        paparazzi.snapshot {
            BugleTheme {
                ChatAvatar(
                    name = "张三",
                    photoUri = null,
                    size = MessagingAvatarSize.list,
                )
            }
        }
    }
}
