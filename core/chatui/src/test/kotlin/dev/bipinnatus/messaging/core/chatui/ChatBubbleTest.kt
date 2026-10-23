package dev.bipinnatus.messaging.core.chatui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import dev.bipinnatus.messaging.core.designsystem.MessagingBubble
import dev.bipinnatus.messaging.core.designsystem.MessagingCorner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * `ChatBubble` 的规格 ③ 测试(§10.1 T1–T8)。
 *
 * 手势一律**真实触摸**(`performTouchInput { longClick() }`,D2):§3.2 实测
 * `performSemanticsAction(OnLongClick)` 绕过指针分发,对本票要锁的"SelectionContainer 抢走
 * 长按"这类回归零区分度——全绿而产品坏了。
 *
 * 像素断言靠 `@GraphicsMode(NATIVE)` + `captureToImage().asAndroidBitmap()`(不是 `toBitmap()`,
 * 本工具链不可用);期望色**从被测 composition 里取**,所以改主题不用改测试,而组件没照
 * 令牌排版就红。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ChatBubbleTest {

    @get:Rule
    val compose = createComposeRule()

    private val fired = mutableListOf<String>()

    /** 期望色与宽度上限都读自被测 composition(§15.3 / §15.4 的手法)。 */
    private var primaryArgb = 0
    private var surfaceVariantArgb = 0
    private var outgoingContainerArgb = 0
    private var capPx = 0f

    @Composable
    private fun readExpectations() {
        val scheme = MaterialTheme.colorScheme
        primaryArgb = scheme.primary.toArgb()
        surfaceVariantArgb = scheme.surfaceVariant.toArgb()
        outgoingContainerArgb = scheme.primaryContainer.toArgb()
        capPx = with(LocalDensity.current) {
            (LocalConfiguration.current.screenWidthDp.dp * MessagingBubble.maxWidthFraction).toPx()
        }
    }

    @Composable
    private fun bubbleHost(
        outgoing: Boolean = false,
        selected: Boolean = false,
        cluster: ChatBubbleCluster = ChatBubbleCluster.Isolated,
        body: String = "hello",
    ) {
        readExpectations()
        ChatBubble(
            outgoing = outgoing,
            onLongClick = { fired += "long" },
            onClick = { fired += "tap" },
            selected = selected,
            cluster = cluster,
            modifier = Modifier.testTag("bubble"),
        ) {
            Text(text = body, style = MaterialTheme.typography.bodyMedium)
        }
    }

    /**
     * T1(G-A 的正面锁):真实长按气泡 → `onLongClick` 恰好 1 次,且不带点击。
     *
     * 这条同时是 §10.5 第一条变异的红证:把 `SelectionContainer` 加回正文,长按不再送达
     * (而且在本工具链里它会把整个 Robolectric run 打死在系统放大镜,§3.1 a2/a5)。
     */
    @Test
    fun longPressOnBubbleInvokesOnLongClickExactlyOnce() {
        compose.setContent { bubbleHost() }
        compose.onNodeWithTag("bubble").performTouchInput { longClick() }
        compose.waitForIdle()

        assertEquals(listOf("long"), fired)
    }

    /** T2:单击 → `onClick` 1 次、`onLongClick` 0 次(收口"点击看着还行"的假象)。 */
    @Test
    fun tapOnBubbleInvokesOnClickNotOnLongClick() {
        compose.setContent { bubbleHost() }
        compose.onNodeWithTag("bubble").performClick()
        compose.waitForIdle()

        assertEquals(listOf("tap"), fired)
    }

    /**
     * T3(P5 的形状):`selected` 两半边都要。
     *
     * 两半边各杀一种"写死":`assertIsSelected` 杀"漏挂 semantics / 恒 false",
     * `assertIsNotSelected` 杀"恒 true"。只测一边等于没测。
     *
     * `this.` 限定不是防同义反复,而是编译要求:省掉它赋值左边的简单名按词法作用域绑到
     * 外层函数的 `selected` 形参(优先于隐式接收者 `SemanticsPropertyReceiver` 的扩展属性),
     * 于是 `'val' cannot be reassigned` 直接编译失败(③ §10.5 变异 A 实测)。
     */
    @Test
    fun selectedBubbleReportsSelectedSemantics() {
        compose.setContent { bubbleHost(selected = true) }

        compose.onNodeWithTag("bubble").assertIsSelected()
    }

    /** T3 的另一半边:杀"恒 true"(那种写法 true 半边看不出来)。 */
    @Test
    fun unselectedBubbleReportsNotSelectedSemantics() {
        compose.setContent { bubbleHost(selected = false) }

        compose.onNodeWithTag("bubble").assertIsNotSelected()
    }

    /**
     * T4(D9 + I-4 同源):入向气泡选中时左缘第 1 像素 = `primary`,未选中 = `surfaceVariant`。
     *
     * 采样点选 `y = h/2`,那里是直边,不受 12dp 圆角影响;`x = 1` 落在 2dp 描边带内。
     * 未选中那一半同时钉住"描边不加底色"(否则 mid 像素会被 primary 污染)。
     */
    @Test
    fun selectionDrawsStrokeAtBubbleEdgeAndNothingWhenUnselected() {
        val selectedArgb = mutableStateOf(true)
        compose.setContent {
            bubbleHost(outgoing = false, selected = selectedArgb.value)
        }
        compose.waitForIdle()

        fun leftEdgePixel(): Int {
            val bitmap = compose.onNodeWithTag("bubble").captureToImage().asAndroidBitmap()
            return bitmap.getPixel(1, bitmap.height / 2)
        }

        assertEquals("a selected bubble must paint the primary stroke at its edge",
            primaryArgb, leftEdgePixel())

        selectedArgb.value = false
        compose.waitForIdle()
        assertEquals("an unselected bubble must show its own container there",
            surfaceVariantArgb, leftEdgePixel())
    }

    /**
     * T5(D7/D8,`bubbleClustered` 的**第一个**调用点):出向 + `Top` 时尾角
     * `(w-2, h-2)` = 容器色;同一节点换 `Isolated` 后该点**不是**容器色。
     *
     * 算术:12dp 角的圆心在 `(w-12, h-12)`,采样点到它 `√(10²+10²) ≈ 14.1 > 12` → 角外;
     * 4dp 角的圆心在 `(w-4, h-4)`,`√(2²+2²) ≈ 2.8 < 4` → 角内。两侧都从**同一个**节点上读
     * (`cluster` 由状态驱动,一次 `setContent`,P9),所以"两侧表达式恒等"那种假断言写不出来。
     */
    @Test
    fun tailCornerTightensInsideAClusterAndStaysRoundWhenIsolated() {
        val cluster = mutableStateOf(ChatBubbleCluster.Top)
        compose.setContent {
            bubbleHost(outgoing = true, cluster = cluster.value)
        }
        compose.waitForIdle()

        fun tailPixel(): Int {
            val bitmap = compose.onNodeWithTag("bubble").captureToImage().asAndroidBitmap()
            return bitmap.getPixel(bitmap.width - 2, bitmap.height - 2)
        }

        assertEquals("a clustered tail corner (4dp) must still be filled at 2px in",
            outgoingContainerArgb, tailPixel())

        cluster.value = ChatBubbleCluster.Isolated
        compose.waitForIdle()
        assertNotEquals("an isolated tail corner (12dp) must cut that pixel away",
            outgoingContainerArgb, tailPixel())
    }

    /**
     * T5b:除 `bottomEnd` 以外的三个角(§5.2 的四个角组装表达式各要有牙)。
     *
     * 单开一条的理由是实测:§10.5 的"把 `topEnd` 读成 `tightBottom`"变异在 T5 面前**原样绿**
     * (EXIT=0),因为 T5 只看右下那一个像素。采样算术与 T5 同(2px 内缩 → 4dp 角内 2.8 < 4,
     * 12dp 角外 14.1 > 12),尾侧由 `outgoing` 选(出向收 end 侧,入向收 start 侧,D8)。
     */
    @Test
    fun everyTailSideCornerTightensAndTheOtherSideStaysRound() {
        val outgoing = mutableStateOf(true)
        val cluster = mutableStateOf(ChatBubbleCluster.Bottom)
        compose.setContent {
            bubbleHost(outgoing = outgoing.value, cluster = cluster.value)
        }
        compose.waitForIdle()

        fun containerArgb(): Int =
            if (outgoing.value) outgoingContainerArgb else surfaceVariantArgb

        /** 尾侧的那个角(`topEdge` 选上缘还是下缘),按当前 `outgoing` 换边。 */
        fun tailCorner(topEdge: Boolean): Int {
            val bitmap = compose.onNodeWithTag("bubble").captureToImage().asAndroidBitmap()
            val x = if (outgoing.value) bitmap.width - 2 else 2
            val y = if (topEdge) 2 else bitmap.height - 2
            return bitmap.getPixel(x, y)
        }

        /** 与尾侧相对的那一个角(它在这一档必须仍是 12dp 圆角)。 */
        fun oppositeCorner(topEdge: Boolean): Int {
            val bitmap = compose.onNodeWithTag("bubble").captureToImage().asAndroidBitmap()
            val x = if (outgoing.value) 2 else bitmap.width - 2
            val y = if (topEdge) 2 else bitmap.height - 2
            return bitmap.getPixel(x, y)
        }

        // 出向 + Bottom(上缘收紧)→ 右上角收紧(T5 看不到的那个表达式)。
        assertEquals(containerArgb(), tailCorner(topEdge = true))
        // 同档换 Isolated → 同一像素被 12dp 圆角切掉。
        cluster.value = ChatBubbleCluster.Isolated
        compose.waitForIdle()
        assertNotEquals(containerArgb(), tailCorner(topEdge = true))
        // 入向 + Bottom → 左上角收紧,右上(相对侧)仍圆。
        cluster.value = ChatBubbleCluster.Bottom
        compose.waitForIdle()
        outgoing.value = false
        compose.waitForIdle()
        assertEquals(containerArgb(), tailCorner(topEdge = true))
        assertNotEquals(containerArgb(), oppositeCorner(topEdge = true))
        // 入向 + Top(下缘收紧)→ 左下角收紧,右下仍圆。
        cluster.value = ChatBubbleCluster.Top
        compose.waitForIdle()
        assertEquals(containerArgb(), tailCorner(topEdge = false))
        assertNotEquals(containerArgb(), oppositeCorner(topEdge = false))
    }

    /**
     * T6(D13):超长正文的气泡**停在** `窗口宽 × MessagingBubble.maxWidthFraction`。
     *
     * 只断上限这一边:短文本在 Robolectric 量到 2.0px,"短气泡不撑满"的断言先天无意义(§3.7)。
     */
    @Test
    fun longBodyStopsAtTheWidthCap() {
        compose.setContent {
            bubbleHost(outgoing = true, body = "word ".repeat(200))
        }
        compose.waitForIdle()

        val width = compose.onNodeWithTag("bubble").fetchSemanticsNode().boundsInRoot.width
        assertTrue("bubble must stop at the cap: $width vs $capPx",
            kotlin.math.abs(width - capPx) <= 1.5f)
    }

    /**
     * T7(I-2 的方向对齐,今天零锁):出向右缘贴行右缘,入向左缘贴行左缘。
     *
     * 行是满宽 Box,气泡在里面按 `outgoing` 一侧对齐——这条把"对齐侧由 outgoing 单向驱动"
     * 钉成可观测事实,而不是组件注释里的承诺。
     */
    @Test
    fun bubbleAlignsToTheSideOutgoingNames() {
        val outgoing = mutableStateOf(true)
        compose.setContent {
            readExpectations()
            Box(modifier = Modifier.fillMaxWidth().testTag("row")) {
                ChatBubble(
                    outgoing = outgoing.value,
                    onLongClick = {},
                    modifier = Modifier.testTag("bubble"),
                ) {
                    Text(text = "hi", style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
        compose.waitForIdle()

        val row = compose.onNodeWithTag("row").fetchSemanticsNode().boundsInRoot
        val outgoingBubble = compose.onNodeWithTag("bubble").fetchSemanticsNode().boundsInRoot
        assertTrue("outgoing bubble's right edge must sit on the row's right edge",
            kotlin.math.abs(outgoingBubble.right - row.right) <= 1.5f)

        outgoing.value = false
        compose.waitForIdle()
        val incoming = compose.onNodeWithTag("bubble").fetchSemanticsNode().boundsInRoot
        val rowAgain = compose.onNodeWithTag("row").fetchSemanticsNode().boundsInRoot
        assertTrue("incoming bubble's left edge must sit on the row's left edge",
            kotlin.math.abs(incoming.left - rowAgain.left) <= 1.5f)
    }

    /**
     * T8(D7/I-3):四档的 `tightBottom`/`showsMeta` 真值表 + 令牌关系。
     *
     * "只有 `Isolated` 与 `Bottom` 显示 meta"就是今天那句"与更新一条同簇则整段隐藏"的同一句话,
     * 只是搬到派生属性上;`showsMeta` 若被改成 `!tightTop`,这一格当场红(§10.5)。
     */
    @Test
    fun clusterDerivesCornerSidesAndMetaVisibility() {
        val table = ChatBubbleCluster.entries
            .associateWith { "${it.tightTop}/${it.tightBottom}/${it.showsMeta}" }

        assertEquals(
            mapOf(
                ChatBubbleCluster.Isolated to "false/false/true",
                ChatBubbleCluster.Top to "false/true/false",
                ChatBubbleCluster.Middle to "true/true/false",
                ChatBubbleCluster.Bottom to "true/false/true",
            ),
            table,
        )
        assertTrue("the clustered radius must stay the smaller tier",
            MessagingCorner.bubbleClustered < MessagingCorner.bubble)
    }

    /**
     * 补一条内容面锁(不是 §10.1 的编号项):气泡正文没有 `SelectionContainer` 之后,
     * 长按**文本子节点**仍归气泡(§15.2 h5 实测形状)。T1 打的是节点本体,这条打的是子树。
     */
    @Test
    fun longPressOnBodyTextStillBelongsToTheBubble() {
        compose.setContent { bubbleHost() }
        compose.onNodeWithText("hello").performTouchInput { longClick() }
        compose.waitForIdle()

        assertEquals(listOf("long"), fired)
    }

    /** 非多选态下单击默认什么都不做:`onClick` 有默认值,调用点不传也编译得过(D13/§5.1)。 */
    @Test
    fun onClickHasADefaultSoCallersMayOmitIt() {
        compose.setContent {
            readExpectations()
            ChatBubble(outgoing = false, onLongClick = { fired += "long" }) {
                Text(text = "hello")
            }
        }
        compose.onNodeWithText("hello").performTouchInput { longClick() }
        compose.waitForIdle()

        assertEquals(listOf("long"), fired)
    }
}
