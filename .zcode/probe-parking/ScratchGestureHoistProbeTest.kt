package dev.bipinnatus.messaging.core.chatui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * ③-r2 PT-B6/B7/B8 一次性探针(交付删净):**把手势从气泡本体上提到满宽容器**之后,
 * 现网那批"打 `message_bubble` tag"的测试形状还剩多少。
 *
 * `combinedClickable` 自带 `MergeDescendants`。把它放到满宽 `Box` 上,气泡本体就成了
 * **合并祖先的后代**,于是三件事必须实测、不能猜:
 *  1. PT-B6:子节点上的 `testTag` 在合并树里还查得到吗(还是要 `useUnmergedTree = true`)?
 *     `semantics { selected }` 挂在哪只节点上(T3 的脸)?
 *  2. PT-B7:`onNodeWithTag(子).performTouchInput { longClick() }` 还送达**父级**的手势层吗
 *     (T1/T2 的写法要不要改)。
 *  3. PT-B8:`onNodeWithTag(子).captureToImage()` 量到的是**气泡**尺寸还是整行尺寸
 *     (T4/T5 的采样算术 `w-2 / h-2 / h-5` 靠它)。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ScratchGestureHoistProbeTest {

    @get:Rule
    val compose = createComposeRule()

    private fun ok(block: () -> Unit): Boolean = runCatching(block).isSuccess

    /** 不截断地抄下失败原文:§16 要写"为什么合并树查不到",理由必须是异常原文而非推断。 */
    private fun why(block: () -> Unit): String =
        runCatching(block).fold({ "OK" }, { it::class.java.name + ": " + it.message })

    @OptIn(ExperimentalFoundationApi::class)
    @Test
    fun probeB6_childTagGestureAndCaptureAfterHoistingTheGesture() {
        val fired = mutableListOf<String>()
        val selected = mutableStateOf(true)
        compose.setContent {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("hoist_row")
                    .combinedClickable(
                        onClick = { fired += "row-tap" },
                        onLongClick = { fired += "row-long" },
                    ),
                contentAlignment = Alignment.CenterEnd,
            ) {
                Surface(
                    modifier = Modifier
                        .widthIn(max = 250.dp)
                        .testTag("hoist_bubble")
                        .semantics { this.selected = selected.value },
                ) {
                    Text(text = "hoist body")
                }
            }
        }
        compose.waitForIdle()

        val mergedTag = ok { compose.onNodeWithTag("hoist_bubble").assertExists() }
        val mergedTagWhy = why { compose.onNodeWithTag("hoist_bubble").assertExists() }
        val unmergedTag = ok { compose.onNodeWithTag("hoist_bubble", useUnmergedTree = true).assertExists() }
        val rowTag = ok { compose.onNodeWithTag("hoist_row").assertExists() }
        val selectedMerged = ok { compose.onNodeWithTag("hoist_bubble").assertIsSelected() }
        val selectedUnmerged =
            ok { compose.onNodeWithTag("hoist_bubble", useUnmergedTree = true).assertIsSelected() }
        val selectedOnRow = ok { compose.onNodeWithTag("hoist_row").assertIsSelected() }
        val bubblePx = runCatching {
            val bitmap =
                compose.onNodeWithTag("hoist_bubble", useUnmergedTree = true)
                    .captureToImage().asAndroidBitmap()
            "${bitmap.width}x${bitmap.height}"
        }.getOrElse { "crash:${it::class.java.simpleName}:${it.message?.take(70)}" }
        val bubblePxMerged = runCatching {
            val bitmap = compose.onNodeWithTag("hoist_bubble").captureToImage().asAndroidBitmap()
            "${bitmap.width}x${bitmap.height}"
        }.getOrElse { "crash:${it::class.java.name}: ${it.message}" }
        val mergedCaptureNode = why {
            compose.onNodeWithTag("hoist_bubble").captureToImage().asAndroidBitmap()
        }
        val mergedTagNodeSize = runCatching {
            val node = compose.onNodeWithTag("hoist_bubble").fetchSemanticsNode()
            "id=${node.id} bounds=${node.boundsInRoot.width}x${node.boundsInRoot.height}"
        }.getOrElse { "crash:${it::class.java.name}" }
        val rowPx = runCatching {
            val bitmap = compose.onNodeWithTag("hoist_row").captureToImage().asAndroidBitmap()
            "${bitmap.width}x${bitmap.height}"
        }.getOrElse { "crash" }
        val bubbleWidthUnmerged = runCatching {
            val node = compose.onNodeWithTag("hoist_bubble", useUnmergedTree = true).fetchSemanticsNode()
            "boundsInRoot=${node.boundsInRoot.width}"
        }.getOrElse { "crash" }

        // PT-B7:用**哪棵树**查到的节点打长按,决定现网 T1/T2 的写法要不要改。
        fired.clear()
        ok {
            compose.onNodeWithTag("hoist_bubble", useUnmergedTree = true)
                .performTouchInput { longClick() }
            compose.waitForIdle()
        }
        val longClickViaUnmerged = fired.toList()
        fired.clear()
        ok {
            compose.onNodeWithTag("hoist_row").performTouchInput { longClick() }
            compose.waitForIdle()
        }
        val longClickOnRowNode = fired.toList()

        println(
            "PT-B6 mergedTag=$mergedTag mergedTagWhy=$mergedTagWhy unmergedTag=$unmergedTag rowTag=$rowTag " +
                "selected[merged=$selectedMerged unmerged=$selectedUnmerged row=$selectedOnRow] " +
                "bubblePxMerged=$bubblePxMerged mergedCaptureNode=$mergedCaptureNode " +
                "mergedTagNodeSize=$mergedTagNodeSize " +
                "bubblePxUnmerged=$bubblePx rowPx=$rowPx " +
                "bubbleWidthUnmerged=$bubbleWidthUnmerged " +
                "PT-B7 longClickViaUnmerged=$longClickViaUnmerged " +
                "longClickOnRowNode=$longClickOnRowNode",
        )
        assertTrue("tag 至少要在某棵树里查得到", mergedTag || unmergedTag)
        assertTrue("selected 语义要可查询(T3 的脸)", selectedMerged || selectedUnmerged || selectedOnRow)
        assertTrue(
            "打在子节点中心的长按必须送达被上提的父级手势层(T1/T2 的前提)",
            longClickViaUnmerged == listOf("row-long"),
        )
        assertTrue("打行节点必然送达", longClickOnRowNode == listOf("row-long"))
    }

    /**
     * PT-B9:交付形状(**父节点自己没有 tag**,调用点的 `testTag` 只挂在气泡 `Surface` 上)。
     *
     * 上一只探针给父节点也挂了 tag,于是子 tag 被"同名键父值优先"顶掉(`mergedTag=false`)。
     * 交付面不是那个形状:合并会把**后代独有的键上收**到合并祖先。于是必须量清:
     *  - `onNodeWithTag(子 tag)` 在合并树里到底匹不匹、匹到的是**整行**还是气泡(T6/T7 的宽度算术靠它);
     *  - `captureToImage()` 两种查询各量到多大(T4/T5 的 `w-2 / h-2 / h-5` 靠它);
     *  - `selected` 落在哪只节点(T3 的脸);
     *  - 长按**文本**节点(现网 feature 测试的打法)还送达上提后的父级手势层吗。
     */
    @OptIn(ExperimentalFoundationApi::class)
    @Test
    fun probeB9_mergedTreeShapeWhenOnlyTheChildCarriesTheTag() {
        val fired = mutableListOf<String>()
        compose.setContent {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .combinedClickable(
                        onClick = { fired += "row-tap" },
                        onLongClick = { fired += "row-long" },
                    ),
                contentAlignment = Alignment.CenterEnd,
            ) {
                Surface(
                    modifier = Modifier
                        .widthIn(max = 250.dp)
                        .testTag("b9_bubble")
                        .semantics { this.selected = true },
                ) {
                    Text(text = "b9 body")
                }
            }
        }
        compose.waitForIdle()

        val mergedCount = runCatching {
            compose.onAllNodesWithTag("b9_bubble").fetchSemanticsNodes().size
        }.getOrElse { "crash:${it::class.java.simpleName}" }
        val unmergedCount = runCatching {
            compose.onAllNodesWithTag("b9_bubble", useUnmergedTree = true).fetchSemanticsNodes().size
        }.getOrElse { "crash:${it::class.java.simpleName}" }
        val mergedWidth = runCatching {
            compose.onNodeWithTag("b9_bubble").fetchSemanticsNode().boundsInRoot.width.toString()
        }.getOrElse { "crash:${it::class.java.simpleName}" }
        val unmergedWidth = runCatching {
            compose.onNodeWithTag("b9_bubble", useUnmergedTree = true)
                .fetchSemanticsNode().boundsInRoot.width.toString()
        }.getOrElse { "crash:${it::class.java.simpleName}" }
        val selectedMerged = ok { compose.onNodeWithTag("b9_bubble").assertIsSelected() }
        val selectedUnmerged =
            ok { compose.onNodeWithTag("b9_bubble", useUnmergedTree = true).assertIsSelected() }
        val captureMerged = runCatching {
            val bmp = compose.onNodeWithTag("b9_bubble").captureToImage().asAndroidBitmap()
            "${bmp.width}x${bmp.height}"
        }.getOrElse { "crash:${it::class.java.name}: ${it.message?.take(60)}" }
        val captureUnmerged = runCatching {
            val bmp = compose.onNodeWithTag("b9_bubble", useUnmergedTree = true)
                .captureToImage().asAndroidBitmap()
            "${bmp.width}x${bmp.height}"
        }.getOrElse { "crash:${it::class.java.name}: ${it.message?.take(60)}" }
        val textQueryWidth = runCatching {
            compose.onNodeWithText("b9 body").fetchSemanticsNode().boundsInRoot.width.toString()
        }.getOrElse { "crash:${it::class.java.simpleName}" }

        fired.clear()
        ok {
            compose.onNodeWithText("b9 body").performTouchInput { longClick() }
            compose.waitForIdle()
        }
        val longPressOnTextNode = fired.toList()

        println(
            "PT-B9 mergedCount=$mergedCount unmergedCount=$unmergedCount " +
                "width[merged=$mergedWidth unmerged=$unmergedWidth textQuery=$textQueryWidth] " +
                "selected[merged=$selectedMerged unmerged=$selectedUnmerged] " +
                "capture[merged=$captureMerged unmerged=$captureUnmerged] " +
                "longPressOnTextNode=$longPressOnTextNode",
        )
        assertTrue("合并树必须查得到(现网测试面)", mergedCount == 1)
        assertTrue("文本查询必须落到唯一节点", textQueryWidth != "crash:AssertionError")
        assertTrue("长按文本仍要送达上提后的手势层", longPressOnTextNode == listOf("row-long"))
    }

    /**
     * PT-B10:**行内空白的长按**有没有绝对坐标的注入形状。
     *
     * §16.7.5 的手势矩阵增补行承诺"整行空白长按 → 打开浮层",而 PT-B1 只证了
     * 空白处的**单击**(`down(Offset) + up`)与**节点中心**的 `longClick()` 两件事,
     * 二者合起来打不到"空白处的长按"这一格。这一针量的就是它:形参形式若不存在,
     * 编译期即拒绝(不接住、不猜),交付规格据此改写。
     */
    @OptIn(ExperimentalFoundationApi::class)
    @Test
    fun probeB10_longPressAtAnEmptySideCoordinateReachesTheHoistedRow() {
        val fired = mutableListOf<String>()
        compose.setContent {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("b10_row")
                    .combinedClickable(
                        onClick = { fired += "row-tap" },
                        onLongClick = { fired += "row-long" },
                    ),
                contentAlignment = Alignment.CenterEnd,
            ) {
                Surface(modifier = Modifier.widthIn(max = 250.dp)) {
                    Text(text = "b10 body")
                }
            }
        }
        compose.waitForIdle()

        // 出向气泡的空侧在左:10px(密度 1.0 ⇒ 10dp)。
        compose.onNodeWithTag("b10_row").performTouchInput {
            longClick(Offset(10f, centerY))
        }
        compose.waitForIdle()
        println("PT-B10 empty-side longClick -> $fired")
        assertTrue("空白处的长按必须送达上提后的手势层", fired == listOf("row-long"))

        fired.clear()
        compose.onNodeWithTag("b10_row").performTouchInput {
            longClick(Offset(width - 10f, centerY))
        }
        compose.waitForIdle()
        println("PT-B10 bubble-side longClick -> $fired")
        assertTrue("气泡那一侧同样送达", fired == listOf("row-long"))
    }
}
