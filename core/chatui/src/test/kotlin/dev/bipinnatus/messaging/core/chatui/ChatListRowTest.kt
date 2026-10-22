package dev.bipinnatus.messaging.core.chatui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.toArgb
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
 * `ChatListRow` 的规格 ⑦ §10.1 测试(T1–T5 + T13)。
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

    @Composable
    private fun rowHost(selected: Boolean = false) {
        ChatListRow(
            onClick = { fired += "click" },
            onLongClick = { fired += "long" },
            selected = selected,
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
     * T4:`selected` 真的驱动语义(两半都要)。杀 `semantics { selected = selected }`
     * 那种**能编译**的自赋值(⑦ §5.2)——只测 true 半边等于没测。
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
     * 未选中半边同时钉 **W8**("未选中行像素不变"):m3 1.4.0 的默认 container 就是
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

        assertEquals("未选中 = 今天的 surface(W8)", expectedOff.toArgb(), sample())
        selected.value = true
        compose.waitForIdle()
        assertEquals("选中 = surfaceVariant(D11)", expectedOn.toArgb(), sample())
    }

    /**
     * §3.11 的证据:**挂在槽位内容上的 `Modifier.weight(…)` 不参与 `ChatListRow` 的测量**。
     *
     * m3 1.4.0 的 `ListItem` 内部不是 `Row`,是自定义 `Layout` + `ListItemMeasurePolicy`
     * (`material3-android-1.4.0-sources.jar` 里 `ListItem.kt` 的 `ListItemLayout`),而
     * `weight` 写的 parent data 只有 `rowColumnMeasurePolicy` 会读——所以它是死代码。
     * `ConversationListScreen` 里那行 `Column(Modifier.weight(1f))` 今天能编译,只是靠
     * 外层 `SwipeToDismissBox(content = …)` 的隐式 `RowScope` 接收者;⑦ §8.1 迁到
     * `ChatListRow`(槽形参按 §5 是 plain `@Composable () -> Unit`)后接收者没了,才暴露出来。
     * 本条把"删掉它 = 像素不变"钉死,是全图比对不是抽样。
     */
    @Test
    fun weightModifierOnSlotContentChangesNoPixels() {
        val useWeight = mutableStateOf(true)
        compose.setContent {
            // 外层 Row 只是借它的 RowScope 接收者让 weight 写得出来;行内 trailing 的
            // 直接父节点是 ListItem 的自定义 Layout,不是这个 Row。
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
        assertArrayEquals("weight(1f) 在 ListItem 的自定义 Layout 里必须完全无效", withWeight, snapshot())
    }
}
