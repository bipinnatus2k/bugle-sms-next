// :core:chatui 的官方 Compose Preview Screenshot Testing(test-suites 路径)预览集
// (ticket screenshot-testing)。
//
// 该源集(screenshotTest)与 src/main 同模块:internal 组件可见,file-private 不可见 ——
// 所以这里重写组合,不引用 src/main 里 PreviewFrame / SwipeRemovePreviewContent 这类
// private 外壳;src/main 的 14 个 @Preview 保持原样(IDE 渲染器用),互不影响。
//
// 任务名(AGP 9.4.1 实证):updateScreenshotTestDefaultDebugTestSuite 录制 /
// testScreenshotTestDefaultDebugTestSuite 验证;金标准图在 src/screenshotTest{Variant}/reference/。
// @PreviewTest 函数改名会断金标准图关联 —— 命名在首次录制前定稿。
package dev.bipinnatus.messaging.core.chatui

import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import com.android.tools.screenshot.PreviewTest
import dev.bipinnatus.messaging.core.designsystem.BugleTheme
import dev.bipinnatus.messaging.core.designsystem.MessagingAvatarSize

@PreviewTest
@Preview(name = "ChatAvatar · 空心首字 · list", showBackground = true)
@Composable
fun ChatAvatarFallbackListPreview() {
    BugleTheme {
        ChatAvatar(name = "张三", photoUri = null, size = MessagingAvatarSize.list)
    }
}
