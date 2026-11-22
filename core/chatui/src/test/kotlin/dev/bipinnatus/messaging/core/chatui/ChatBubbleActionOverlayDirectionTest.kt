package dev.bipinnatus.messaging.core.chatui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.LayoutDirection
import dev.bipinnatus.messaging.core.designsystem.BugleTheme
import dev.bipinnatus.messaging.core.designsystem.MessagingSpacing
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.abs

/**
 * 浮层方向契约(2026-11-20 真机反馈「悬浮气泡和菜单总偏到气泡另一侧」的回归锁):
 * 预览 + 动作卡必须与气泡本体**同侧**——出向在调用侧布局方向的 End 边、入向在 Start 边,
 * LTR 与 RTL 两档都锁。
 *
 * 实测机制(探针读数,修复前):Compose 1.12.1 的 `Dialog` 虽把调用侧
 * `LocalLayoutDirection` 经 `DialogWrapper.setLayoutDirection` 设到窗体 View 上,但 Dialog
 * 组合的 `LocalLayoutDirection` 取自窗内 `AndroidComposeView.layoutDirection`——初值 =
 * 窗体 context 的 locale 方向,此后只由 View 级 `onRtlPropertiesChanged` 回调更新。
 * 该回调链在测试环境不触发:注入 RTL 的调用侧气泡镜像到左(0–38dp),Dialog 内仍是
 * Ltr,浮层留在右(258–296dp)——恰是「偏到另一侧」。修法 = Dialog 内容显式
 * `CompositionLocalProvider(LocalLayoutDirection provides 调用侧读数)`,不依赖 View 解析链。
 *
 * 注:RTL 经 `CompositionLocalProvider` 注入而非 locale qualifiers——Robolectric 的
 * ar locale 探针实测调用侧视图方向不落 RTL(视图 RTL 解析链不跑),量不到这条链。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ChatBubbleActionOverlayDirectionTest {

    @get:Rule
    val compose = createComposeRule()

    private val expanded = mutableStateOf(false)
    private val outgoing = mutableStateOf(true)

    /** 宽气泡文案:撑到宽度上限(maxWidthFraction),复现真机长消息截图的跨中线症状。 */
    private val wideBody = "Hey, are we still on for dinner tonight? ".repeat(6)

    @Composable
    private fun Host(direction: LayoutDirection, body: String) {
        CompositionLocalProvider(LocalLayoutDirection provides direction) {
            BugleTheme(darkTheme = false, dynamicColor = false) {
                // 列表侧几何:行在 LazyColumn contentPadding(8dp)内,气泡贴该内缩边——
                // 与浮层窗 margin 同档,边重合断言才与真机同构。
                Box(modifier = Modifier.fillMaxSize().padding(MessagingSpacing.s)) {
                    ChatBubble(
                        outgoing = outgoing.value,
                        onLongClick = { expanded.value = true },
                        modifier = Modifier.testTag("direction_bubble"),
                    ) {
                        Text(text = body)
                    }
                    ChatBubbleActionOverlay(
                        expanded = expanded.value,
                        onDismissRequest = {},
                        actions = listOf(ChatBubbleAction(label = "Select", onClick = {})),
                        outgoing = outgoing.value,
                        cluster = ChatBubbleCluster.Isolated,
                        anchor = Rect(left = 0f, top = 0f, right = 1000f, bottom = 100f),
                        paneTitle = "Actions",
                        preview = { Text(text = body) },
                    )
                }
            }
        }
    }

    /**
     * 同侧断言,中心脸 + 边脸双锁(R12,2026-11-20 真机长消息截图):
     *  - 中心脸:预览/动作卡中心与气泡中心在窗面中线同一边——宽气泡(撑到宽度上限)时
     *    固定 56/16dp 内缩会把浮层重心推过中线到「另一侧」,即用户症状;
     *  - 边脸:预览的方向侧边(出向 End / 入向 Start)与**气泡该边重合**(浮层贴气泡原位,
     *    不再向屏心内缩),卡与预览该边重合(可见边对齐裁定不变)。
     * 几何脸用布局坐标(getBoundsInRoot,DpRect);动画收敛靠 waitForIdle 泵
     * (程序化 settle 无指针输入,waitUntil 观测不到——AGENTS 坑)。
     */
    private fun assertSameSide(
        label: String,
        direction: LayoutDirection,
        isOutgoing: Boolean,
        body: String = "hello",
    ) {
        expanded.value = false
        outgoing.value = isOutgoing
        compose.setContent { Host(direction, body) }
        expanded.value = true
        compose.waitForIdle()

        val surface = compose.onNodeWithTag(ChatBubbleActionOverlayTags.surface).getBoundsInRoot()
        val bubble = compose.onNodeWithTag("direction_bubble", useUnmergedTree = true)
            .getBoundsInRoot()
        val preview = compose.onNodeWithTag(ChatBubbleActionOverlayTags.preview).getBoundsInRoot()
        val card = compose.onNodeWithTag(ChatBubbleActionOverlayTags.card).getBoundsInRoot()
        val mid = (surface.left + surface.right) / 2
        // 方向 sanity:出向 = End 侧(LTR 右 / RTL 左),入向反之。
        val endSign = if (direction == LayoutDirection.Ltr) 1 else -1
        val expectedSign = if (isOutgoing) endSign else -endSign
        val bubbleOffset = ((bubble.left + bubble.right) / 2 - mid).value
        assertTrue(
            "$label: bubble on wrong side (bubble=$bubble mid=$mid)",
            bubbleOffset * expectedSign > 0f,
        )
        val previewOffset = ((preview.left + preview.right) / 2 - mid).value
        val cardOffset = ((card.left + card.right) / 2 - mid).value
        assertTrue(
            "$label: preview mass opposite to bubble (bubble=$bubble preview=$preview mid=$mid)",
            previewOffset * bubbleOffset > 0f,
        )
        assertTrue(
            "$label: card mass opposite to bubble (bubble=$bubble card=$card mid=$mid)",
            cardOffset * bubbleOffset > 0f,
        )
        // 方向侧边 = 出向 End 边 / 入向 Start 边;End/Start 的物理左右随方向翻
        // (LTR End=右,RTL End=左)——写死「出向 right」在 RTL 下锁错边。
        val alignedEdgeIsRight = isOutgoing == (direction == LayoutDirection.Ltr)
        val bubbleEdge = if (alignedEdgeIsRight) bubble.right else bubble.left
        val previewEdge = if (alignedEdgeIsRight) preview.right else preview.left
        val cardEdge = if (alignedEdgeIsRight) card.right else card.left
        assertTrue(
            "$label: preview edge detached from bubble edge (bubble=$bubble preview=$preview)",
            abs((previewEdge - bubbleEdge).value) < 0.5f,
        )
        assertTrue(
            "$label: card edge detached from preview edge (preview=$preview card=$card)",
            abs((cardEdge - previewEdge).value) < 0.5f,
        )
    }

    @Test
    fun ltrOutgoingSameSide() = assertSameSide("LTR/outgoing", LayoutDirection.Ltr, true)

    @Test
    fun ltrIncomingSameSide() = assertSameSide("LTR/incoming", LayoutDirection.Ltr, false)

    @Test
    fun rtlOutgoingSameSide() = assertSameSide("RTL/outgoing", LayoutDirection.Rtl, true)

    @Test
    fun rtlIncomingSameSide() = assertSameSide("RTL/incoming", LayoutDirection.Rtl, false)

    @Test
    fun ltrWideIncomingSameSide() =
        assertSameSide("LTR/wide-incoming", LayoutDirection.Ltr, false, wideBody)

    @Test
    fun rtlWideOutgoingSameSide() =
        assertSameSide("RTL/wide-outgoing", LayoutDirection.Rtl, true, wideBody)
}
