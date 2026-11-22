package dev.bipinnatus.messaging.core.chatui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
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
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.getBoundsInRoot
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
 * `ChatBubble` 的规格 ③草案测试(§3.5 T5/T8 重写 + ③ §10.1 沿用项)。
 *
 * 手势一律**真实触摸**(`performTouchInput { longClick() }`,D2):§3.2 实测
 * `performSemanticsAction(OnLongClick)` 绕过指针分发,对手势回归零区分度。
 *
 * **tag 查询一律 `useUnmergedTree = true`**(③草案 §3.1,PT-B9):手势层上提满宽行容器后,
 * `modifier` 上的 TestTag 只留在气泡本体的 unmerged 树(tag 不上收),而 `selected` 上收进
 * 合并可点节点——unmerged 的气泡节点同时持有两者,断言与像素捕获都打它
 * (unmerged 捕获仍是气泡尺寸,PT-B9)。
 *
 * 像素断言靠 `@GraphicsMode(NATIVE)` + `captureToImage().asAndroidBitmap()`;期望色**从被测
 * composition 里取**,所以改主题不用改测试,而组件没照令牌排版就红。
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
    private var onPrimaryArgb = 0
    private var secondaryContainerArgb = 0
    private var onSecondaryContainerArgb = 0
    private var capPx = 0f

    @Composable
    private fun readExpectations() {
        val scheme = MaterialTheme.colorScheme
        primaryArgb = scheme.primary.toArgb()
        surfaceVariantArgb = scheme.surfaceVariant.toArgb()
        outgoingContainerArgb = scheme.primaryContainer.toArgb()
        onPrimaryArgb = scheme.onPrimary.toArgb()
        secondaryContainerArgb = scheme.secondaryContainer.toArgb()
        onSecondaryContainerArgb = scheme.onSecondaryContainer.toArgb()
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
            // 调用点结构镜像(③草案 §3.3):正文自带左右 bodyPaddingH——内容列已无水平内边距。
            Text(
                text = body,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(horizontal = MessagingBubble.bodyPaddingH),
            )
        }
    }

    /**
     * T1(G-A 的正面锁):真实长按气泡 → `onLongClick` 恰好 1 次,且不带点击。
     *
     * 手势层住满宽行容器(③草案 §3.1),触摸气泡本体的中心即落在行容器的指针层
     * (PT-B7:真实长按可达父级手势层)。
     */
    @Test
    fun longPressOnBubbleInvokesOnLongClickExactlyOnce() {
        compose.setContent { bubbleHost() }
        compose.onNodeWithTag("bubble", useUnmergedTree = true).performTouchInput { longClick() }
        compose.waitForIdle()

        assertEquals(listOf("long"), fired)
    }

    /** T2:单击 → `onClick` 1 次、`onLongClick` 0 次(收口"点击看着还行"的假象)。 */
    @Test
    fun tapOnBubbleInvokesOnClickNotOnLongClick() {
        compose.setContent { bubbleHost() }
        compose.onNodeWithTag("bubble", useUnmergedTree = true).performClick()
        compose.waitForIdle()

        assertEquals(listOf("tap"), fired)
    }

    /**
     * T3(P5 的形状):`selected` 两半边都要,查询走 unmerged(tag 只在 unmerged 树,
     * PT-B9;`selected` 由组件直接设在气泡本体上,unmerged 节点自己就有)。
     */
    @Test
    fun selectedBubbleReportsSelectedSemantics() {
        compose.setContent { bubbleHost(selected = true) }

        compose.onNodeWithTag("bubble", useUnmergedTree = true).assertIsSelected()
    }

    /** T3 的另一半边:杀"恒 true"(那种写法 true 半边看不出来)。 */
    @Test
    fun unselectedBubbleReportsNotSelectedSemantics() {
        compose.setContent { bubbleHost(selected = false) }

        compose.onNodeWithTag("bubble", useUnmergedTree = true).assertIsNotSelected()
    }

    /**
     * T4-D18(R8 真机反馈修订,③-r2 §16.1 D18 + ③草案 §11;翻案 D9 的"描边不加底色"半句):
     * 选中底色/文字/描边**三处**分侧落地——
     *  - 入向选中:`(w/2, h-5)`(描边带内,PT-B5 固定的算术)= `secondaryContainer`(D18 红线:
     *    ③-r2 §16.3 实测旧现状同一点读 `surfaceVariant`,底色一格没动);`(w/2, h-2)`(描边带)
     *    = `primary`(入向描边仍 primary,D18 ③ 原文);字形里扫得到 `onSecondaryContainer`;
     *  - 出向选中:同两点 = `primary`(底)/ `onPrimary`(描边,D18 ③ 原文"描边改 onPrimary");
     *    字形里扫得到 `onPrimary`;
     *  - 未选中入向:`(w/2, h-5)` 仍 = `surfaceVariant`(未选中两档零漂移)。
     */
    @Test
    fun selectionPaintsTheD18SideBackgroundTextAndStroke() {
        val selected = mutableStateOf(true)
        val outgoing = mutableStateOf(false)
        compose.setContent {
            bubbleHost(outgoing = outgoing.value, selected = selected.value)
        }
        compose.waitForIdle()

        fun insidePixel(): Int {
            val bitmap = compose.onNodeWithTag("bubble", useUnmergedTree = true)
                .captureToImage().asAndroidBitmap()
            return bitmap.getPixel(bitmap.width / 2, bitmap.height - 5)
        }

        fun strokePixel(): Int {
            val bitmap = compose.onNodeWithTag("bubble", useUnmergedTree = true)
                .captureToImage().asAndroidBitmap()
            return bitmap.getPixel(bitmap.width / 2, bitmap.height - 2)
        }

        fun glyphHits(color: Int): Int {
            val bitmap = compose.onNodeWithText("hello", useUnmergedTree = true)
                .captureToImage().asAndroidBitmap()
            var hits = 0
            for (x in 0 until bitmap.width) {
                for (y in 0 until bitmap.height) {
                    if (bitmap.getPixel(x, y) == color) hits++
                }
            }
            return hits
        }

        // 入向选中:D18 红线——同一个点从旧现状的 surfaceVariant 变为 secondaryContainer。
        assertEquals(
            "selected incoming must paint secondaryContainer inside the stroke band",
            secondaryContainerArgb,
            insidePixel(),
        )
        assertEquals(
            "selected incoming stroke must stay primary (D18 ③: only outgoing flips)",
            primaryArgb,
            strokePixel(),
        )
        assertTrue(
            "selected incoming text must paint onSecondaryContainer",
            glyphHits(onSecondaryContainerArgb) > 0,
        )

        // 出向选中:底 primary + 描边 onPrimary(D18 ②③ 原文)。
        outgoing.value = true
        compose.waitForIdle()
        assertEquals(
            "selected outgoing must paint primary as its container",
            primaryArgb,
            insidePixel(),
        )
        assertEquals(
            "selected outgoing stroke must flip to onPrimary (D18 ③)",
            onPrimaryArgb,
            strokePixel(),
        )
        assertTrue("selected outgoing text must paint onPrimary", glyphHits(onPrimaryArgb) > 0)

        // 未选中:底色回到原方向档,零漂移。
        selected.value = false
        outgoing.value = false
        compose.waitForIdle()
        assertEquals(
            "unselected incoming must keep surfaceVariant",
            surfaceVariantArgb,
            insidePixel(),
        )
    }

    /**
     * T5(③草案 §3.5 重写,C1/C2 裁定落地):尾角 = **组内最新一条**对齐侧底角收到
     * [MessagingBubble.tailCorner](0,直角)→ 2px 内缩采样点**在形内**;换 `Isolated`
     * (12dp 圆角)后同一点被切到形外;`Top` 档**不再收紧任何角**(C2 与 meta 抑制脱钩的
     * 像素半边),同一点同样形外。
     *
     * 采样算术照 ③ §3.8-h3:12dp 角的圆心在 `(w-12, h-12)`,采样点到它
     * `√(10²+10²) ≈ 14.1 > 12` → 角外;0dp 角是直边 → 角内。两侧都从**同一个**节点上读
     * (`cluster` 由状态驱动,一次 `setContent`,P9),"两侧表达式恒等"那种假断言写不出来。
     */
    @Test
    fun tailCornerOnlyOnTheNewestRowAndTheIsolatedAndTopTiersStayRound() {
        val cluster = mutableStateOf(ChatBubbleCluster.Bottom)
        compose.setContent {
            bubbleHost(outgoing = true, cluster = cluster.value)
        }
        compose.waitForIdle()

        fun tailPixel(): Int {
            val bitmap = compose.onNodeWithTag("bubble", useUnmergedTree = true)
                .captureToImage().asAndroidBitmap()
            return bitmap.getPixel(bitmap.width - 2, bitmap.height - 2)
        }

        assertEquals(
            "the newest row's aligned bottom corner is the 0dp tail (filled at 2px in)",
            outgoingContainerArgb,
            tailPixel(),
        )

        cluster.value = ChatBubbleCluster.Isolated
        compose.waitForIdle()
        assertNotEquals(
            "an isolated tail corner (12dp) must cut that pixel away",
            outgoingContainerArgb,
            tailPixel(),
        )

        // C2 的脱钩像素脸:`Top` 与更新一条同簇(meta 隐藏)但**角不收紧**——同一点仍是 12dp 角。
        cluster.value = ChatBubbleCluster.Top
        compose.waitForIdle()
        assertNotEquals(
            "the Top tier must not tighten any corner (decoupled from meta suppression)",
            outgoingContainerArgb,
            tailPixel(),
        )
    }

    /**
     * T5b(四角表达式各有牙,C2 新语义):`Bottom` 只有对齐侧**底角**是尾角,其余三角
     * 保持 12dp;入向镜像;`Isolated` 四角全圆。单开一条的理由同 ③ §10.1:单像素断言
     * 对"把某个角写错"零区分度。
     */
    @Test
    fun onlyTheAlignedBottomCornerCarriesTheTail() {
        val outgoing = mutableStateOf(true)
        val cluster = mutableStateOf(ChatBubbleCluster.Bottom)
        compose.setContent {
            bubbleHost(outgoing = outgoing.value, cluster = cluster.value)
        }
        compose.waitForIdle()

        fun containerArgb(): Int =
            if (outgoing.value) outgoingContainerArgb else surfaceVariantArgb

        fun cornerPixel(topEdge: Boolean, startSide: Boolean): Int {
            val bitmap = compose.onNodeWithTag("bubble", useUnmergedTree = true)
                .captureToImage().asAndroidBitmap()
            val x = if (startSide) 2 else bitmap.width - 2
            val y = if (topEdge) 2 else bitmap.height - 2
            return bitmap.getPixel(x, y)
        }

        // 出向 + Bottom:尾角在 bottomEnd,其余三角都是 12dp 圆角。
        assertEquals(containerArgb(), cornerPixel(topEdge = false, startSide = false))
        assertNotEquals(containerArgb(), cornerPixel(topEdge = false, startSide = true))
        assertNotEquals(containerArgb(), cornerPixel(topEdge = true, startSide = false))
        assertNotEquals(containerArgb(), cornerPixel(topEdge = true, startSide = true))

        // 入向 + Bottom:镜像——尾角在 bottomStart,其余三角 12dp。
        outgoing.value = false
        compose.waitForIdle()
        assertEquals(containerArgb(), cornerPixel(topEdge = false, startSide = true))
        assertNotEquals(containerArgb(), cornerPixel(topEdge = false, startSide = false))
        assertNotEquals(containerArgb(), cornerPixel(topEdge = true, startSide = true))

        // Isolated:四角全圆(C1 基线维持;I-5 的像素半边)。
        cluster.value = ChatBubbleCluster.Isolated
        compose.waitForIdle()
        assertNotEquals(containerArgb(), cornerPixel(topEdge = false, startSide = true))
        assertNotEquals(containerArgb(), cornerPixel(topEdge = false, startSide = false))
        assertNotEquals(containerArgb(), cornerPixel(topEdge = true, startSide = true))
        assertNotEquals(containerArgb(), cornerPixel(topEdge = true, startSide = false))
    }

    /**
     * T6(D13):超长正文的气泡**停在** `窗口宽 × MessagingBubble.maxWidthFraction`
     * (C3 裁定 B:比例上限维持)。
     *
     * 只断上限这一边:短文本在 Robolectric 量到 2.0px,"短气泡不撑满"的断言先天无意义(§3.7)。
     */
    @Test
    fun longBodyStopsAtTheWidthCap() {
        compose.setContent {
            bubbleHost(outgoing = true, body = "word ".repeat(200))
        }
        compose.waitForIdle()

        val width = compose.onNodeWithTag("bubble", useUnmergedTree = true)
            .fetchSemanticsNode().boundsInRoot.width
        assertTrue(
            "bubble must stop at the cap: $width vs $capPx",
            kotlin.math.abs(width - capPx) <= 1.5f,
        )
    }

    /**
     * T7(I-2 的方向对齐):出向右缘贴行右缘,入向左缘贴行左缘——这也正是 ③草案 §5.2
     * 「入向对左缘插值、出向对右缘插值」在快照形态下成立的前提(行贴边 = 气泡贴边)。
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
        val outgoingBubble = compose.onNodeWithTag("bubble", useUnmergedTree = true)
            .fetchSemanticsNode().boundsInRoot
        assertTrue(
            "outgoing bubble's right edge must sit on the row's right edge",
            kotlin.math.abs(outgoingBubble.right - row.right) <= 1.5f,
        )

        outgoing.value = false
        compose.waitForIdle()
        val incoming = compose.onNodeWithTag("bubble", useUnmergedTree = true)
            .fetchSemanticsNode().boundsInRoot
        val rowAgain = compose.onNodeWithTag("row").fetchSemanticsNode().boundsInRoot
        assertTrue(
            "incoming bubble's left edge must sit on the row's left edge",
            kotlin.math.abs(incoming.left - rowAgain.left) <= 1.5f,
        )
    }

    /**
     * T8(③草案 §3.5 重写,C2 派生真值表):四档的 `hasTailCorner`/`showsMeta`。
     *
     * 关键新增 = **脱钩断言**:`Top` 档角不收紧(`hasTailCorner == false`)但 meta 仍隐藏
     * (`showsMeta == false`)——meta 抑制(与更新一条同簇则隐藏,`tightBottom`)与
     * 「收紧」在 C2 后是两条独立派生。令牌取值不变(C1):基线圆角仍 12dp、
     * `bubbleClustered` 已退档且零消费;垫高关系:组内档 < 组末/隔离档。
     */
    @Test
    fun clusterDerivesTailCornerAndMetaVisibilityDecoupled() {
        val table = ChatBubbleCluster.entries
            .associateWith { "${it.hasTailCorner}/${it.showsMeta}" }

        assertEquals(
            mapOf(
                ChatBubbleCluster.Isolated to "false/true",
                ChatBubbleCluster.Top to "false/false",
                ChatBubbleCluster.Middle to "false/false",
                ChatBubbleCluster.Bottom to "true/true",
            ),
            table,
        )
        assertTrue(
            "the Top tier must hide meta WITHOUT tightening any corner (C2 decoupling)",
            !ChatBubbleCluster.Top.hasTailCorner && !ChatBubbleCluster.Top.showsMeta,
        )
        assertTrue(
            "the tail tier must be a right angle under the baseline radius",
            MessagingBubble.tailCorner < MessagingCorner.bubble,
        )
        assertTrue(
            "the in-cluster bottom lift must stay the smaller tier",
            MessagingBubble.bottomLiftClustered < MessagingBubble.bottomLift,
        )
    }

    /**
     * 补一条内容面锁(③ §10.1 沿用):长按**文本子节点**仍归行容器手势层(PT-B7 的实测
     * 形状)。T1 打的是节点本体,这条打的是子树。
     */
    @Test
    fun longPressOnBodyTextStillReachesTheRowGestureLayer() {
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

    /**
     * footer 槽(R7 真机反馈修订,③草案 §11):外部说明件渲染在气泡本体**下方**、同一方向侧,
     * 且在满宽手势层**内**——长按说明件与长按气泡送达同一个归口(③ §8.1 整行命中,
     * meta 区段长按弹浮层那格不因外置而丢)。
     */
    @Test
    fun footerRendersBelowTheBubbleAndInsideTheRowGestureLayer() {
        compose.setContent {
            ChatBubble(
                outgoing = false,
                onLongClick = { fired += "long" },
                onClick = { fired += "tap" },
                modifier = Modifier.testTag("bubble"),
                footer = { Text(text = "caption", modifier = Modifier.testTag("caption")) },
            ) {
                Text(
                    text = "hello",
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(horizontal = MessagingBubble.bodyPaddingH),
                )
            }
        }
        compose.waitForIdle()

        val bubble = compose.onNodeWithTag("bubble", useUnmergedTree = true).getBoundsInRoot()
        val caption = compose.onNodeWithTag("caption", useUnmergedTree = true).getBoundsInRoot()
        assertTrue(
            "the footer must sit below the bubble body: bubble=$bubble caption=$caption",
            caption.top >= bubble.bottom,
        )

        compose.onNodeWithText("caption").performTouchInput { longClick() }
        compose.waitForIdle()
        assertEquals(listOf("long"), fired)
    }
}
