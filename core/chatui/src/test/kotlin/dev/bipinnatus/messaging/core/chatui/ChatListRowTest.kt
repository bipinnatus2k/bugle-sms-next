package dev.bipinnatus.messaging.core.chatui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import dev.bipinnatus.messaging.core.designsystem.MessagingRow
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * `ChatListRow` 的规格 ⑦ 测试:§10.1 的手势与语义(T1–T5)、§10.1 T13 的选中底色,
 * 加上 §16 自实现布局后的几何基线(T16 行高/居中、T17 尾列撑满)与 §3.11 的 weight 惰性(T18)。
 *
 * 手势一律真实触摸(`performTouchInput { longClick() }`):③ §3.2 实测
 * `performSemanticsAction(OnLongClick)` 绕过指针分发,对本票要锁的回归零区分度。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ChatListRowTest {

    @get:Rule
    val compose = createComposeRule()

    private val fired = mutableListOf<String>()

    /**
     * 行几何(像素)与未选中容器色,**从被测 composition 里读**,不是测试侧的假设:
     * T16/T17 拿它们当期望值,所以改令牌不改测试也能跟上,而 Layout 没照令牌排版就红。
     */
    private var horizontalPx = 0
    private var verticalPx = 0
    private var minHeightPx = 0
    private var containerOffArgb = 0

    @Composable
    private fun readRowMetrics() {
        with(LocalDensity.current) {
            horizontalPx = MessagingRow.horizontalPadding.roundToPx()
            verticalPx = MessagingRow.verticalPadding.roundToPx()
            minHeightPx = MessagingRow.minHeight.roundToPx()
        }
        containerOffArgb = MaterialTheme.colorScheme.surface.toArgb()
    }

    @Composable
    private fun rowHost(selected: Boolean = false, clicksEnabled: Boolean = true) {
        ChatListRow(
            onClick = { fired += "click" },
            onLongClick = { fired += "long" },
            selected = selected,
            clicksEnabled = clicksEnabled,
            modifier = Modifier.fillMaxWidth().testTag("row"),
            headlineContent = { Text(text = "hello") },
        )
    }

    /** T1:长按行 → `onLongClick` 恰好 1 次(task #10 的正面锁)。 */
    @Test
    fun longPressInvokesOnLongClickExactlyOnce() {
        compose.setContent { rowHost() }
        compose.onNodeWithTag("row").performTouchInput { longClick() }
        compose.waitForIdle()

        assertEquals(listOf("long"), fired)
    }

    /** T2:选中态下长按仍恰好 1 次(旧 bug 的触发形状就是"选中态叠 selectable",这是回归面)。 */
    @Test
    fun longPressInvokesOnLongClickWhenSelected() {
        compose.setContent { rowHost(selected = true) }
        compose.onNodeWithTag("row").performTouchInput { longClick() }
        compose.waitForIdle()

        assertEquals(listOf("long"), fired)
    }

    /**
     * T5:长按**标题文本子节点** → 长按归行,`onClick` 不被调用。
     *
     * 落点与 T1/T2 不同(⑦ §10.1 的 T5 原写"长按 → onClick 不被调用",而 T1 的
     * `assertEquals(listOf("long"), …)` 等值断言已经把那半边锁死了,重复一条等于没测)。
     * 改成打在子树上才有区分度:③ §3.5 实测"嵌套的普通 `clickable` 子节点会把父级长按
     * 吞成它自己的点击",本条钉住行内文本不偷手势。
     */
    @Test
    fun longPressOnHeadlineChildStillBelongsToRow() {
        compose.setContent { rowHost() }
        compose.onNodeWithText("hello").performTouchInput { longClick() }
        compose.waitForIdle()

        assertEquals(listOf("long"), fired)
    }

    /** T3:单击 → `onClick` 恰好 1 次且 `onLongClick` 0 次(收口"点击其实一直能用"的假象)。 */
    @Test
    fun tapInvokesOnClickOnly() {
        compose.setContent { rowHost() }
        compose.onNodeWithTag("row").performClick()
        compose.waitForIdle()

        assertEquals(listOf("click"), fired)
    }

    /**
     * T19(⑦-r5 §19.4):`clicksEnabled` 单向驱动那一只 `combinedClickable`。
     * 两半各杀一种写死——`false` 半边杀"形参没接进去/恒可点",`true` 半边杀"恒不可点"。
     *
     * 只锁回调计数:按压指示是否随 `enabled = false` 消失属 `clickableWithIndicationIfNeeded`
     * 的形状,**本票未实测**(§19.2 明写),所以这里不锁语义位也不锁像素。
     */
    @Test
    fun clicksEnabledDrivesBothPointerCallbacksInBothDirections() {
        val clicksEnabled = mutableStateOf(false)
        compose.setContent { rowHost(clicksEnabled = clicksEnabled.value) }
        compose.waitForIdle()

        compose.onNodeWithTag("row").performTouchInput { click() }
        compose.onNodeWithTag("row").performTouchInput { longClick() }
        compose.waitForIdle()
        assertEquals("关档:单击与长按都不该回调", emptyList<String>(), fired)

        fired.clear()
        clicksEnabled.value = true
        compose.waitForIdle()
        compose.onNodeWithTag("row").performTouchInput { click() }
        compose.waitForIdle()
        assertEquals(listOf("click"), fired)
    }

    /**
     * T4:`selected` 真的驱动语义,两半边各杀一种"写死"——true 半边杀"漏挂 semantics / 恒 false",
     * false 半边杀"恒 true";只测一边等于没测。
     * (`semantics { this.selected = … }` 里的 `this.` 是编译要求,不是防同义反复:省掉它,
     * 赋值左边的简单名按词法作用域绑到外层函数的 `selected` 形参,报 `'val' cannot be reassigned`。)
     */
    @Test
    fun selectedDrivesSemanticsInBothDirections() {
        val selected = mutableStateOf(true)
        compose.setContent { rowHost(selected = selected.value) }

        compose.waitForIdle()
        compose.onNodeWithTag("row").assertIsSelected()

        selected.value = false
        compose.waitForIdle()
        compose.onNodeWithTag("row").assertIsNotSelected()
    }

    /**
     * T13:选中底色像素锁(G-H / D11 的唯一硬锁,也是 §3.8 路 A 那条陷阱的防回归)。
     *
     * 未选中半边钉的是 **W8 作废之后仍然成立的那一半:颜色**(⑦ §16.7 / §12 W10 —— 行换成
     * 自实现布局后**行高必变**,"像素不变"整体不成立)。m3 1.4.0 的默认 container 就是
     * `colorScheme.surface`,显式传它必须画出同一个色。
     * 色值从被测 composition 里取,不写死十六进制(深浅两套 + 设备动态色下都成立)。
     */
    @Test
    fun selectedRowPaintsContainerColorAndUnselectedStaysSurface() {
        val selected = mutableStateOf(false)
        var expectedOn = Color.Unspecified
        var expectedOff = Color.Unspecified
        compose.setContent {
            expectedOn = MaterialTheme.colorScheme.surfaceVariant
            expectedOff = MaterialTheme.colorScheme.surface
            rowHost(selected = selected.value)
        }
        compose.waitForIdle()

        fun sample(): Int {
            val bmp = compose.onNodeWithTag("row").captureToImage().asAndroidBitmap()
            return bmp.getPixel(bmp.width - 2, bmp.height / 2)   // 行右侧空白,不打文字
        }

        assertEquals("未选中 = 今天的 surface(W8 作废后剩下的颜色半边)", expectedOff.toArgb(), sample())
        selected.value = true
        compose.waitForIdle()
        assertEquals("选中 = surfaceVariant(D11)", expectedOn.toArgb(), sample())
    }

    /**
     * T18:行的自定义 Layout **不读** `Modifier.weight(…)` —— 挂在槽位内容上的 weight 必须完全无效。
     *
     * 历史缘由(§3.11 实测):m3 1.4.0 的 `ListItem` 内部同样不是 `Row`,而是自定义 `Layout` +
     * `ListItemMeasurePolicy`,而 `weight` 写的 parent data 只有 `rowColumnMeasurePolicy` 会读,
     * 所以它一直是死代码。`ConversationListScreen` 尾列那个 `Column(Modifier.weight(1f))` 今天
     * 能编译,只是靠外层 `SwipeToDismissBox(content = …)` 的隐式 `RowScope` 接收者;⑦ §8.1 迁到
     * `ChatListRow`(槽形参按 §5 是 plain `@Composable () -> Unit`)后接收者没了,才暴露出来。
     * §16 换成自实现 Layout 后这条契约**原样保留**:槽内容按自身尺寸排,不接受它读不到的指令。
     * 本条钉"删掉它 = 像素不变",是全图比对不是抽样。
     */
    @Test
    fun weightModifierOnSlotContentChangesNoPixels() {
        val useWeight = mutableStateOf(true)
        compose.setContent {
            // 外层 Row 只是借它的 RowScope 接收者让 weight 写得出来;行内 trailing 的
            // 直接父节点是 ChatListRow 的自定义 Layout,不是这个 Row。
            Row {
                ChatListRow(
                    onClick = {},
                    modifier = Modifier.fillMaxWidth().testTag("row"),
                    headlineContent = { Text("hello") },
                    trailingContent = {
                        Column(modifier = if (useWeight.value) Modifier.weight(1f) else Modifier) {
                            Text("12:30")
                            Text("snippet")
                        }
                    },
                )
            }
        }
        compose.waitForIdle()

        fun snapshot(): IntArray {
            val bmp = compose.onNodeWithTag("row").captureToImage().asAndroidBitmap()
            return IntArray(bmp.width * bmp.height).also {
                bmp.getPixels(it, 0, bmp.width, 0, 0, bmp.width, bmp.height)
            }
        }

        val withWeight = snapshot()
        // 反同义反复:空白/1px 的截图两次也"相等",这条把"截到的是真画出来的行"先钉住。
        assertTrue("截图必须非退化", withWeight.size > 1000)
        assertTrue("截图里要有文字像素", withWeight.toSet().size > 1)

        useWeight.value = false
        compose.waitForIdle()
        assertArrayEquals("weight(1f) 在自定义 Layout 里必须完全无效", withWeight, snapshot())
    }

    /**
     * T16:行的几何基线(⑦-r2 §16.3)—— 行高 = `MessagingRow.minHeight`、容器色铺到**上下边缘**、
     * leading 槽**垂直居中**(不是贴顶)。
     *
     * 三个期望值都从被测 composition 里读(density 不归测试假设),观察值来自像素:一边是令牌、
     * 一边是渲染结果,所以这条既不是同义反复,也能杀掉"Layout 没读自己的 minHeight"这类写法。
     * m3 `ListItem` 下这条必然红:它的容器高按行数分档(OneLine 56dp / TwoLine 72dp,
     * `tokens/ListTokens.kt`),没有"本仓 64dp 基线"这个概念。
     */
    @Test
    fun rowReservesMinHeightAndCentersItsLeadingSlot() {
        val leadingBlock = Color(0xFF00FF00)
        compose.setContent {
            readRowMetrics()
            ChatListRow(
                onClick = { fired += "click" },
                modifier = Modifier.fillMaxWidth().testTag("row"),
                headlineContent = { Text("hello") },
                leadingContent = {
                    Box(
                        modifier = Modifier
                            .size(20.dp)
                            .background(leadingBlock)
                            .testTag("leading-block"),
                    )
                },
            )
        }
        compose.waitForIdle()

        val bmp = compose.onNodeWithTag("row").captureToImage().asAndroidBitmap()
        assertEquals("row height must equal MessagingRow.minHeight", minHeightPx, bmp.height)
        val leadingX = horizontalPx + 10
        assertEquals(
            "leading block must be painted at the vertical middle",
            leadingBlock.toArgb(),
            bmp.getPixel(leadingX, bmp.height / 2),
        )
        assertEquals(
            "the top inset above a centered leading block must be the row container",
            containerOffArgb,
            bmp.getPixel(leadingX, 1),
        )
        assertEquals(
            "the container color must reach the bottom edge too",
            containerOffArgb,
            bmp.getPixel(bmp.width - 2, bmp.height - 2),
        )
    }

    /**
     * T17:尾列**拿到行的整个内容高度**,所以调用点的 `Arrangement.SpaceBetween` 真的摊得开
     * (时间戳置顶、徽标置底)。这条就是"不基于 m3 库铺布局"的全部理由:m3 给 trailing 的是
     * `paddedLooseConstraints`(宽松高度),SpaceBetween 在那里没有多余空间可用,今天这两个采样点
     * 都落在容器色上——本条就是它红过的形状。
     */
    @Test
    fun trailingSlotIsForcedToTheRowHeightSoItCanSpread() {
        val topBlock = Color(0xFFFF0000)
        val bottomBlock = Color(0xFF0000FF)
        compose.setContent {
            readRowMetrics()
            ChatListRow(
                onClick = { fired += "click" },
                modifier = Modifier.fillMaxWidth().testTag("row"),
                headlineContent = { Text("hello") },
                supportingContent = { Text("snippet") },
                trailingContent = {
                    Column(
                        modifier = Modifier.width(20.dp),
                        verticalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Box(Modifier.fillMaxWidth().height(10.dp).background(topBlock))
                        Box(Modifier.fillMaxWidth().height(10.dp).background(bottomBlock))
                    }
                },
            )
        }
        compose.waitForIdle()

        val bmp = compose.onNodeWithTag("row").captureToImage().asAndroidBitmap()
        val trailingX = bmp.width - horizontalPx - 10
        assertEquals(
            "first trailing item must hug the top inset",
            topBlock.toArgb(),
            bmp.getPixel(trailingX, verticalPx + 5),
        )
        assertEquals(
            "last trailing item must hug the bottom inset",
            bottomBlock.toArgb(),
            bmp.getPixel(trailingX, bmp.height - verticalPx - 5),
        )
    }
}
