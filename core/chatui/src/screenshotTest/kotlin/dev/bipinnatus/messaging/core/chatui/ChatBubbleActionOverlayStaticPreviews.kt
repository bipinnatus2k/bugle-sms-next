// :core:chatui 的长按浮层预览集(官方 Compose Preview Screenshot Testing,
// test-suites 路径;2026-11-19/20 R10 样式修复)。
//
// 官方轨直接渲染**真实组件** ChatBubbleActionOverlay。两个引擎事实决定了预览可用的条件:
//  1. 浮层是独立 Dialog 窗,layoutlib 预览能渲染 Dialog 内容(压暗层 + 预览气泡);
//  2. 动作卡走 AnimatedVisibility,首帧捕获不泵动画 —— 组件在 InspectionMode 下把
//     MutableTransitionState 初值设 true(见 OverlayContent 的 attachedVisible),
//     预览首帧即完整可见;运行态/测试态仍是 false(正常进场动画)。
//
// Paparazzi 拿不到 Dialog 子窗(只剩预览气泡),故它只做静态 still life
// (ChatBubbleActionOverlayPaparazziTest);Roborazzi 锁真实组件全窗
// (ChatBubbleActionOverlayRoborazziTest)。
//
// 主题锁死 `darkTheme = false, dynamicColor = false`(全轨统一);文案/时间固定常量。
package dev.bipinnatus.messaging.core.chatui

import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.ui.tooling.preview.Preview
import com.android.tools.screenshot.PreviewTest
import dev.bipinnatus.messaging.core.designsystem.BugleTheme
import dev.bipinnatus.messaging.core.designsystem.MessagingBubble
import dev.bipinnatus.messaging.core.designsystem.MessagingSpacing

private val overlayPreviewActions = listOf(
    ChatBubbleAction(label = "Select", onClick = {}, icon = Icons.Filled.CheckCircle),
    ChatBubbleAction(label = "Copy text", onClick = {}, icon = Icons.Filled.ContentCopy),
)

/** 与列表行同款的 meta 小件;内容色由浮层的 previewFooter 作用域(LocalContentColor)给。 */
@Composable
private fun OverlayPreviewMeta() {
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
private fun OverlayPreviewHost(
    outgoing: Boolean,
    body: String = "Hey, are we still on for dinner tonight?",
) {
    BugleTheme(darkTheme = false, dynamicColor = false) {
        ChatBubbleActionOverlay(
            expanded = true,
            onDismissRequest = {},
            actions = overlayPreviewActions,
            outgoing = outgoing,
            cluster = ChatBubbleCluster.Isolated,
            anchor = Rect(left = 24f, top = 80f, right = 400f, bottom = 180f),
            paneTitle = "Message actions",
            previewFooter = { OverlayPreviewMeta() },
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

@PreviewTest
@Preview(name = "Overlay · incoming", showBackground = true, widthDp = 412, heightDp = 520)
@Composable
fun OverlayIncomingPreview() {
    OverlayPreviewHost(outgoing = false)
}

@PreviewTest
@Preview(name = "Overlay · outgoing", showBackground = true, widthDp = 412, heightDp = 520)
@Composable
fun OverlayOutgoingPreview() {
    OverlayPreviewHost(outgoing = true)
}

@PreviewTest
@Preview(name = "Overlay · short incoming", showBackground = true, widthDp = 412, heightDp = 520)
@Composable
fun OverlayShortIncomingPreview() {
    OverlayPreviewHost(outgoing = false, body = "Hi")
}