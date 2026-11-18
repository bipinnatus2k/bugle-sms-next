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
//
// 主题锁死 `darkTheme = false, dynamicColor = false`(与 Roborazzi 轨同理由,全轨统一:
// 金标准图要测仓库自己的设计色,不测引擎的系统深浅判定与 dynamic stub)。
// **交互态分工(实证)**:受控 revealed 驱动的锚点动画在 layoutlib 下渲染出关闭位
// (首帧捕获,不泵协程/动画)—— 交互后状态归 Roborazzi 独有,官方轨只锁静态态。
package dev.bipinnatus.messaging.core.chatui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Archive
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import com.android.tools.screenshot.PreviewTest
import dev.bipinnatus.messaging.core.designsystem.BugleTheme
import dev.bipinnatus.messaging.core.designsystem.MessagingAvatarSize
import dev.bipinnatus.messaging.core.designsystem.MessagingSwipe

@PreviewTest
@Preview(name = "ChatAvatar · 空心首字 · list", showBackground = true)
@Composable
fun ChatAvatarFallbackListPreview() {
    BugleTheme(darkTheme = false, dynamicColor = false) {
        ChatAvatar(name = "张三", photoUri = null, size = MessagingAvatarSize.list)
    }
}

@PreviewTest
@Preview(name = "ChatAvatar · 空心首字 · chip", showBackground = true)
@Composable
fun ChatAvatarFallbackChipPreview() {
    BugleTheme(darkTheme = false, dynamicColor = false) {
        ChatAvatar(name = "Alice", photoUri = null, size = MessagingAvatarSize.chip)
    }
}

@PreviewTest
@Preview(name = "ChatListRow · plain", showBackground = true)
@Composable
fun ChatListRowPlainPreview() {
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

@PreviewTest
@Preview(name = "ChatListRow · selected", showBackground = true)
@Composable
fun ChatListRowSelectedPreview() {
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

/** 归档(右滑)+ 删除(左滑):与 Roborazzi 轨同一动作面。 */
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

@PreviewTest
@Preview(name = "ChatSwipeToReveal · closed", showBackground = true)
@Composable
fun ChatSwipeToRevealClosedPreview() {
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

/** 引擎能力探针(已裁决删除):受控 `revealed` 驱动的锚点动画在 layoutlib 下渲染出
 *  **关闭位**(首帧捕获,LaunchedEffect/animateTo 未被泵到收敛;2026-11-19 实证)。
 *  结论登记进 docs/tickets/screenshot-testing.md:**交互后状态是 Roborazzi 独有面**
 *  (它有 compose 测试时钟,waitForIdle 泵到 settle);官方轨只锁静态态。 */

