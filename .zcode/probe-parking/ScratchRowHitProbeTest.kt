package dev.bipinnatus.messaging.core.chatui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * ③-r2 PT-B 一次性探针(G16 的形状:交付时删净)。
 *
 *  1. **整行命中**:现网 `ChatBubble` 的手势挂在气泡本体 `Surface` 上,满宽那只 `Box`
 *     不挂手势 ⇒ 气泡外侧的空白点了没反应(用户第④条要翻案的就是这个)。
 *     候选形状(手势上提到满宽容器)能不能:空白处命中单击 / 命中长按 / 子节点仍优先。
 *  2. **选中底色**:`Surface(color = …, contentColor = …)` 这支写法编译得过吗,
 *     中心像素分得开选中与未选中吗;现网 selected 的中心像素到底是什么(D9 的基线)。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ScratchRowHitProbeTest {

    @get:Rule
    val compose = createComposeRule()

    /** PT-B1:候选形状——手势挂满宽容器,气泡只是它的子节点。 */
    @OptIn(ExperimentalFoundationApi::class)
    @Test
    fun probeB1_candidateRowTakesTapsInTheEmptySide() {
        val fired = mutableListOf<String>()
        compose.setContent {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("candidate_row")
                    .combinedClickable(
                        onClick = { fired += "row-tap" },
                        onLongClick = { fired += "row-long" },
                    ),
                contentAlignment = Alignment.CenterEnd,
            ) {
                Surface(modifier = Modifier.widthIn(max = 250.dp)) {
                    Text(text = "bubble body")
                }
            }
        }
        compose.waitForIdle()

        // 出向气泡的**对面**那一侧:左缘 10px。
        compose.onNodeWithTag("candidate_row").performTouchInput {
            down(Offset(10f, centerY))
            up()
        }
        compose.waitForIdle()
        println("PT-B1 empty-side tap -> $fired")
        assertEquals(listOf("row-tap"), fired)

        fired.clear()
        compose.onNodeWithTag("candidate_row").performTouchInput { longClick() }
        compose.waitForIdle()
        println("PT-B1 node-center longClick -> $fired")
        assertEquals(listOf("row-long"), fired)
    }

    /** PT-B2:现网基线——同一处点击打在 `ChatBubble` 的满宽 Box 上,什么也不发生。 */
    @Test
    fun probeB2_currentBubbleEmptySideIsDead() {
        val fired = mutableListOf<String>()
        compose.setContent {
            Box(modifier = Modifier.fillMaxWidth().testTag("current_host")) {
                ChatBubble(
                    outgoing = true,
                    onLongClick = { fired += "long" },
                    onClick = { fired += "tap" },
                    modifier = Modifier.testTag("current_bubble"),
                ) {
                    Text(text = "bubble body")
                }
            }
        }
        compose.waitForIdle()
        compose.onNodeWithTag("current_host").performTouchInput {
            down(Offset(10f, centerY))
            up()
        }
        compose.waitForIdle()
        println("PT-B2 current shape, empty side -> $fired")
        assertEquals("现网:气泡外侧空白没有回调(这条就是要翻案的那条)", 0, fired.size)
    }

    /** PT-B3:候选形状里子节点自己的 clickable 仍优先(附件槽的语义靠它)。 */
    @OptIn(ExperimentalFoundationApi::class)
    @Test
    fun probeB3_childClickableStillWinsInsideTheRow() {
        val fired = mutableListOf<String>()
        compose.setContent {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("candidate_row2")
                    .combinedClickable(
                        onClick = { fired += "row-tap" },
                        onLongClick = { fired += "row-long" },
                    ),
                contentAlignment = Alignment.CenterEnd,
            ) {
                Surface(modifier = Modifier.widthIn(max = 250.dp)) {
                    Text(
                        text = "child body",
                        modifier = Modifier
                            .testTag("child")
                            .combinedClickable(
                                onClick = { fired += "child-tap" },
                                onLongClick = { fired += "child-long" },
                            ),
                    )
                }
            }
        }
        compose.waitForIdle()
        compose.onNodeWithTag("child").performClick()
        compose.waitForIdle()
        println("PT-B3 child performClick -> $fired")
        assertEquals(listOf("child-tap"), fired)
    }

    /** PT-B4:选中底色的写法面(`contentColor` 存在吗,中心像素分得开吗)。 */
    @Test
    fun probeB4_selectedFillColorAndContentColorCompile() {
        // `MaterialTheme.colorScheme` 是 @Composable,期望值必须在组合内取好再带出来。
        val expected = IntArray(2)
        val selected = mutableStateOf(false)
        compose.setContent {
            val s = MaterialTheme.colorScheme
            expected[0] = s.primaryContainer.toArgb()
            expected[1] = s.primary.toArgb()
            Box(
                modifier = Modifier.fillMaxWidth().testTag("fill_host"),
                contentAlignment = Alignment.CenterEnd,
            ) {
                Surface(
                    modifier = Modifier.widthIn(max = 250.dp).testTag("fill_bubble"),
                    color = if (selected.value) s.primary else s.primaryContainer,
                    contentColor = if (selected.value) s.onPrimary else s.onPrimaryContainer,
                ) {
                    Text(text = "fill probe")
                }
            }
        }
        compose.waitForIdle()

        fun bottomPixel(): Int {
            val bitmap = compose.onNodeWithTag("fill_bubble").captureToImage().asAndroidBitmap()
            return bitmap.getPixel(bitmap.width / 2, bitmap.height - 2)
        }

        assertEquals("未选中:中心下缘是 primaryContainer", expected[0], bottomPixel())
        selected.value = true
        compose.waitForIdle()
        assertEquals("选中:同一点必须变成 primary", expected[1], bottomPixel())
        assertNotEquals("两侧必须分得开", expected[0], expected[1])
    }

    /** PT-B5:现网 selected 的像素基线(描边不改底色),并量出描边带到底占几像素。 */
    @Test
    fun probeB5_currentSelectedBubblePaintsStrokeAtBottomEdgeAndContainerInside() {
        val expected = IntArray(3)
        val sample = mutableStateOf(0)
        compose.setContent {
            val s = MaterialTheme.colorScheme
            expected[0] = s.surfaceVariant.toArgb()
            expected[1] = s.secondaryContainer.toArgb()
            expected[2] = s.primary.toArgb()
            Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterStart) {
                ChatBubble(
                    outgoing = false,
                    onLongClick = {},
                    selected = true,
                    modifier = Modifier.testTag("now_bubble"),
                ) {
                    Text(text = "center probe body")
                }
            }
        }
        compose.waitForIdle()
        val bitmap = compose.onNodeWithTag("now_bubble").captureToImage().asAndroidBitmap()
        val bottom2 = bitmap.getPixel(bitmap.width / 2, bitmap.height - 2)
        val inside = bitmap.getPixel(bitmap.width / 2, bitmap.height - 5)
        sample.value = inside
        println(
            "PT-B5 selected incoming: bottom2=" + Integer.toHexString(bottom2) +
                " inside(h-5)=" + Integer.toHexString(inside) +
                " surfaceVariant=" + Integer.toHexString(expected[0]) +
                " secondaryContainer=" + Integer.toHexString(expected[1]) +
                " primary=" + Integer.toHexString(expected[2]) +
                " size=" + bitmap.width + "x" + bitmap.height,
        )
        // 底缘 2px 落在 2dp 描边带上:实测读到的是 primary,不是 container。
        assertEquals("描边带内是 primary", expected[2], bottom2)
        // 往内 5px 才是 container——现网选中**不改**底色(D9 基线)。
        assertEquals("现网:选中只加描边,内侧仍是 surfaceVariant", expected[0], sample.value)
    }
}
