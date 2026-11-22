package dev.bipinnatus.messaging.core.chatui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import app.cash.paparazzi.DeviceConfig
import app.cash.paparazzi.Paparazzi
import dev.bipinnatus.messaging.core.designsystem.BugleTheme
import dev.bipinnatus.messaging.core.designsystem.MessagingBubble
import dev.bipinnatus.messaging.core.designsystem.MessagingOverlay
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

// 长按浮层的 Paparazzi 静态 still life(2026-11-19 R10)。
//
// 真实浮层是 Dialog 子窗,Paparazzi 只渲染 Activity 根(实测:只剩预览气泡,压暗层与
// 动作卡全丢),所以本轨只锁**静态内容**:同一个 ChatBubbleCore + OverlayActionCard +
// 同组内缩常量。真实 Dialog/动画/摆位归 Roborazzi(ChatBubbleActionOverlayRoborazziTest)。
// 金标准图落 src/test/snapshots/images/<FQCN>_<method>.png,与 Roborazzi 文件互不通用。
@RunWith(JUnit4::class)
class ChatBubbleActionOverlayPaparazziTest {

    @get:Rule
    val paparazzi = Paparazzi(
        deviceConfig = DeviceConfig.PIXEL_5,
        theme = "android:Theme.Material.Light.NoActionBar",
    )

    private val actions = listOf(
        ChatBubbleAction(label = "Select", onClick = {}, icon = Icons.Filled.CheckCircle),
        ChatBubbleAction(label = "Copy text", onClick = {}, icon = Icons.Filled.ContentCopy),
    )

    @Composable
    private fun StillLife(outgoing: Boolean) {
        BugleTheme(darkTheme = false, dynamicColor = false) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = MessagingOverlay.dimAlpha)),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = MessagingOverlay.windowMargin, vertical = 24.dp),
                    horizontalAlignment = if (outgoing) Alignment.End else Alignment.Start,
                ) {
                    // R12:方向内缩退役——两件贴 Column 方向边(与真实浮层同构)。
                    ChatBubbleCore(
                        outgoing = outgoing,
                        cluster = ChatBubbleCluster.Isolated,
                        footerContentColor = MessagingOverlay.previewFooterContentColor,
                        footer = {
                            Text(
                                text = "SIM 1  10:24",
                                style = MaterialTheme.typography.labelSmall,
                                color = LocalContentColor.current,
                                modifier = Modifier.padding(top = MessagingBubble.bottomLift),
                            )
                        },
                    ) {
                        Text(
                            text = "Hey, are we still on for dinner tonight?",
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.padding(horizontal = MessagingBubble.bodyPaddingH),
                        )
                    }
                    Spacer(modifier = Modifier.height(MessagingOverlay.previewCardGap))
                    OverlayActionCard(actions = actions, beginExit = {})
                }
            }
        }
    }

    @Test
    fun captureIncomingOverlayStillLife() {
        paparazzi.snapshot { StillLife(outgoing = false) }
    }

    @Test
    fun captureOutgoingOverlayStillLife() {
        paparazzi.snapshot { StillLife(outgoing = true) }
    }
}
