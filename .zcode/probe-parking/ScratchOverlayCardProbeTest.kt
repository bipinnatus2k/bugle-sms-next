package dev.bipinnatus.messaging.core.chatui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * ③-r2 PT-S3/PT-S4 一次性探针(交付删净):浮层重做的**可测面**到底有多大。
 *
 *  1. PT-S3:动作项带 `leadingIcon` 之后,标签节点的读数会不会真的右移一个图标槽?
 *     这决定"每项带图标"有没有测试脸(图标本身 `contentDescription = null`,没有语义节点)。
 *  2. PT-S4:`DropdownMenu` 的**卡片**(containerColor / shape / elevation)在 NATIVE 图形模式
 *     下能不能被像素采样?菜单本体没有 tag,只能捕获它内容的节点——内容节点是否把卡片背景
 *     一起画出来,直接决定"卡片样式"有没有测试脸。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ScratchOverlayCardProbeTest {

    @get:Rule
    val compose = createComposeRule()

    @Composable
    private fun menu(expanded: Boolean, onDismiss: () -> Unit) {
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = onDismiss,
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            tonalElevation = 3.dp,
            shadowElevation = 6.dp,
            shape = MaterialTheme.shapes.medium,
        ) {
            DropdownMenuItem(
                text = { Text(text = "s3 with icon") },
                onClick = {},
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Filled.Check,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                },
            )
            DropdownMenuItem(
                text = { Text(text = "s3 without icon") },
                onClick = {},
                modifier = Modifier.testTag("s4_item"),
            )
            Box(modifier = Modifier.size(width = 120.dp, height = 24.dp).testTag("s4_blank"))
        }
    }

    /** PT-S3:同一菜单里两项,图标项的标签左缘应更靠右。 */
    @Test
    fun probeS3_leadingIconMovesTheLabelRight() {
        var expanded by mutableStateOf(false)
        compose.setContent {
            Box(modifier = Modifier.fillMaxSize()) {
                Box(modifier = Modifier.testTag("s3_anchor").clickable { expanded = true }) {
                    Text(text = "open")
                }
                menu(expanded = expanded, onDismiss = { expanded = false })
            }
        }
        compose.onNodeWithTag("s3_anchor").performClick()
        compose.waitForIdle()
        val withIcon = compose.onNodeWithText("s3 with icon", useUnmergedTree = true).getBoundsInRoot()
        val without = compose.onNodeWithText("s3 without icon", useUnmergedTree = true).getBoundsInRoot()
        println("PT-S3 withIcon=$withIcon without=$without")
        assertTrue("图标项的标签必须比无图标项更靠右(否则图标没进布局)", withIcon.left > without.left)
        assertNotEquals(withIcon.left, without.left)
    }

    /** PT-S4:菜单内容节点能否被像素捕获,卡片色在不在捕获结果里。 */
    @Test
    fun probeS4_menuCardIsPixelSampleable() {
        var card = 0
        var expanded by mutableStateOf(false)
        compose.setContent {
            card = MaterialTheme.colorScheme.surfaceContainerHigh.toArgb()
            Box(modifier = Modifier.fillMaxSize()) {
                Box(modifier = Modifier.testTag("s4_anchor").clickable { expanded = true }) {
                    Text(text = "open")
                }
                menu(expanded = expanded, onDismiss = { expanded = false })
            }
        }
        compose.onNodeWithTag("s4_anchor").performClick()
        compose.waitForIdle()

        fun readout(tag: String): String = runCatching {
            val bitmap = compose.onNodeWithTag(tag).captureToImage().asAndroidBitmap()
            val samples = listOf(
                bitmap.getPixel(0, 0),
                bitmap.getPixel(bitmap.width / 2, bitmap.height / 2),
                bitmap.getPixel(bitmap.width - 1, bitmap.height - 1),
            ).joinToString(" ") { Integer.toHexString(it) }
            "size=${bitmap.width}x${bitmap.height} px=$samples"
        }.getOrElse { "crash=${it::class.java.name}: ${it.message?.take(90)}" }

        val item = readout("s4_item")
        val blank = readout("s4_blank")
        println("PT-S4 card=${Integer.toHexString(card)} item($item) blank($blank)")
        assertTrue("至少要读出捕获面存不存在", item.startsWith("size") || blank.startsWith("size"))
    }

    /**
     * PT-S5:`Surface` 到底有没有 `contentColor` 形参(§16.7 的底色分侧逐字代码要用)。
     *
     * 只证"能编译 + 能渲染",**不**证文字像素:字形笔画在本工具链只有 1–2px 且全抗锯齿,
     * `getPixel` 读不出角色色,所以 contentColor 没有测试脸(§16.12 R-17 如实记账)。
     */
    @Test
    fun probeS5_surfaceContentColorParameterResolves() {
        var painted = 0
        compose.setContent {
            val colors = MaterialTheme.colorScheme
            painted = colors.onPrimary.toArgb()
            Surface(
                modifier = Modifier.testTag("s5_surface"),
                shape = MaterialTheme.shapes.medium,
                color = colors.primary,
                contentColor = colors.onPrimary,
            ) {
                Text(text = "s5 body")
            }
        }
        compose.waitForIdle()
        compose.onNodeWithTag("s5_surface").assertExists()
        val container = runCatching {
            val bitmap = compose.onNodeWithTag("s5_surface").captureToImage().asAndroidBitmap()
            Integer.toHexString(bitmap.getPixel(bitmap.width / 2, 1))
        }.getOrElse { "crash:${it::class.java.simpleName}" }
        println("PT-S5 painted=${Integer.toHexString(painted)} containerRow1=$container")
        assertTrue("容器像素要读得出", container != "crash:AssertionError")
    }

    /**
     * PT-S6:交付面 T27"卡片像素"要打在**哪只节点**上 —— 三种候选一次量清。
     *
     *  PT-S4 量的是探针自己给 `DropdownMenuItem` 挂的 tag,而交付面的
     *  `ChatBubbleActionOverlay` 不给调用点交单项 tag,所以必须知道:
     *   1. `DropdownMenu` 到底有没有 `modifier` 形参(有 ⇒ 组件可以像 `AvatarStack`
     *      那样发布一只 tag 常量);
     *   2. 挂到那只节点后捕获读到的是不是卡片色;
     *   3. 不挂任何 tag 时,捕获**动作项的文本叶子节点**(unmerged)读到什么。
     *  三条读数共同决定 §16.8 的 T27 写法,不许凭猜选一种。
     */
    @Test
    fun probeS6_whichNodeCarriesTheMenuCardPixels() {
        var card = 0
        var expanded by mutableStateOf(false)
        compose.setContent {
            card = MaterialTheme.colorScheme.surfaceContainerHigh.toArgb()
            Box(modifier = Modifier.fillMaxSize()) {
                Box(modifier = Modifier.testTag("s6_anchor").clickable { expanded = true }) {
                    Text(text = "open")
                }
                DropdownMenu(
                    expanded = expanded,
                    onDismissRequest = { expanded = false },
                    modifier = Modifier.testTag("s6_menu"),
                    containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                    tonalElevation = 3.dp,
                    shadowElevation = 6.dp,
                    shape = MaterialTheme.shapes.medium,
                ) {
                    DropdownMenuItem(text = { Text(text = "s6 item") }, onClick = {})
                }
            }
        }
        compose.onNodeWithTag("s6_anchor").performClick()
        compose.waitForIdle()

        fun readout(interaction: () -> androidx.compose.ui.test.SemanticsNodeInteraction): String =
            runCatching {
                val bitmap = interaction().captureToImage().asAndroidBitmap()
                val samples = listOf(
                    bitmap.getPixel(0, 0),
                    bitmap.getPixel(bitmap.width / 2, bitmap.height / 2),
                    bitmap.getPixel(bitmap.width - 1, bitmap.height - 1),
                ).joinToString(" ") { Integer.toHexString(it) }
                "size=${bitmap.width}x${bitmap.height} px=$samples"
            }.getOrElse { "crash=${it::class.java.name}: ${it.message?.take(80)}" }

        val menuNode = readout { compose.onNodeWithTag("s6_menu") }
        val itemMerged = readout { compose.onNodeWithText("s6 item") }
        val itemUnmerged =
            readout { compose.onNodeWithText("s6 item", useUnmergedTree = true) }
        println(
            "PT-S6 card=${Integer.toHexString(card)} menu($menuNode) " +
                "itemMerged($itemMerged) itemUnmerged($itemUnmerged)",
        )
        assertTrue("三种候选至少要有一种读得出尺寸", menuNode.startsWith("size") || itemMerged.startsWith("size") || itemUnmerged.startsWith("size"))
    }

    /** 卡片色在捕获结果里占多少像素(交付面 T27 的阈值必须由这条读数定,不能拍脑袋)。 */
    private fun countCardPixels(tag: String, expected: Int): String = runCatching {
        val bitmap = compose.onNodeWithTag(tag).captureToImage().asAndroidBitmap()
        var hits = 0
        for (x in 0 until bitmap.width) {
            for (y in 0 until bitmap.height) {
                if (bitmap.getPixel(x, y) == expected) hits++
            }
        }
        "size=${bitmap.width}x${bitmap.height} hits=$hits"
    }.getOrElse { "crash=${it::class.java.name}: ${it.message?.take(80)}" }

    private fun menuWithCard(explicit: Boolean) {
        compose.setContent {
            cardHigh = MaterialTheme.colorScheme.surfaceContainerHigh.toArgb()
            cardPlain = MaterialTheme.colorScheme.surfaceContainer.toArgb()
            Box(modifier = Modifier.fillMaxSize()) {
                Box(modifier = Modifier.testTag("s7_anchor").clickable { s7Expanded = true }) {
                    Text(text = "open")
                }
                if (explicit) {
                    DropdownMenu(
                        expanded = s7Expanded,
                        onDismissRequest = { s7Expanded = false },
                        modifier = Modifier.testTag("s7_menu"),
                        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                        tonalElevation = 3.dp,
                        shadowElevation = 6.dp,
                        shape = MaterialTheme.shapes.medium,
                    ) {
                        s7Item()
                    }
                } else {
                    DropdownMenu(
                        expanded = s7Expanded,
                        onDismissRequest = { s7Expanded = false },
                        modifier = Modifier.testTag("s7_menu"),
                    ) {
                        s7Item()
                    }
                }
            }
        }
        compose.onNodeWithTag("s7_anchor").performClick()
        compose.waitForIdle()
    }

    @Composable
    private fun s7Item() {
        DropdownMenuItem(
            text = { Text(text = "s7 item") },
            onClick = {},
            leadingIcon = {
                Icon(
                    imageVector = Icons.Filled.Check,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
            },
        )
    }

    private var cardHigh = 0
    private var cardPlain = 0
    private var s7Expanded by mutableStateOf(false)

    /** PT-S7a:显式 `containerColor = surfaceContainerHigh` 时,卡片色占多少像素。 */
    @Test
    fun probeS7a_explicitContainerColorPaintsTheCardColor() {
        menuWithCard(explicit = true)
        val high = countCardPixels("s7_menu", cardHigh)
        val plain = countCardPixels("s7_menu", cardPlain)
        println(
            "PT-S7a high=${Integer.toHexString(cardHigh)} plain=${Integer.toHexString(cardPlain)} " +
                "highPixels($high) plainPixels($plain)",
        )
        assertTrue("两个角色色必须是可分的两档", cardHigh != cardPlain)
    }

    /** PT-S7b:退回 `DropdownMenu` 默认容器色时,同一计法读到什么(变异脸)。 */
    @Test
    fun probeS7b_defaultContainerColorIsNotTheCardColor() {
        menuWithCard(explicit = false)
        val high = countCardPixels("s7_menu", cardHigh)
        println("PT-S7b default highPixels($high)")
        assertTrue("默认档也要有可读的像素面(否则 T27 无法区分两种写法)", high.startsWith("size"))
    }
}
