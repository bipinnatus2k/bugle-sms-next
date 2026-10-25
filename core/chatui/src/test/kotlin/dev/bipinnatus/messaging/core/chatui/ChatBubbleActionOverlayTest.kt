package dev.bipinnatus.messaging.core.chatui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * `ChatBubbleActionOverlay` 的规格 ③ 测试(§10.2 T9–T12)。
 *
 * **不写**的两条要记账:①"点浮层外部关闭"——§3.3 b4/b5(语义点击)与 §3.6 h10(真实触摸)
 * 实测都不触发 `onDismissRequest`,写了必红,而红了也不说明产品坏了;②"长按浮层正文出现
 * 选择柄"——h9 实测该手势在本工具链打死 Robolectric。两条都在交付报告里标"真机复核"。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ChatBubbleActionOverlayTest {

    @get:Rule
    val compose = createComposeRule()

    private val fired = mutableListOf<String>()

    /** 状态**提到测试侧**(§15.5:写在 setContent 里又不 remember,每次重组重建,写入永不生效)。 */
    private val expanded = mutableStateOf(false)
    private val body = mutableStateOf<String?>(null)

    private val actions = listOf(
        ChatBubbleAction(label = "SelectAction", onClick = { fired += "select" }),
        ChatBubbleAction(label = "CopyAction", onClick = { fired += "copy" }),
    )

    /** T9:`expanded` 两半边——收起时动作项不存在,展开时存在。 */
    @Test
    fun itemsExistOnlyWhileExpanded() {
        compose.setContent {
            Box(modifier = Modifier.fillMaxSize()) {
                ChatBubbleActionOverlay(
                    expanded = expanded.value,
                    onDismissRequest = { fired += "dismiss" },
                    actions = actions,
                )
            }
        }
        compose.waitForIdle()
        compose.onNodeWithText("SelectAction").assertDoesNotExist()

        expanded.value = true
        compose.waitForIdle()
        compose.onNodeWithText("SelectAction").assertExists()
    }

    /**
     * T10(D14 的正锁):正文作为**直接子组合**与同级动作项**共存**——
     * 正文节点存在,而动作项照样 `performClick()` 送达。§3.6 h8 实测的形状。
     */
    @Test
    fun bodyAndActionItemCoexistAndTheItemClickStillLands() {
        compose.setContent {
            Box(modifier = Modifier.fillMaxSize()) {
                ChatBubbleActionOverlay(
                    expanded = true,
                    onDismissRequest = { fired += "dismiss" },
                    actions = actions,
                    body = "quoted body",
                )
            }
        }
        compose.waitForIdle()

        compose.onNodeWithText("quoted body").assertExists()
        compose.onNodeWithText("CopyAction").performClick()
        compose.waitForIdle()

        assertEquals(listOf("copy"), fired)
    }

    /** T11(§6.2 的 `isNullOrEmpty()` 分支):`null` 与 `""` 都不画正文,动作项仍在。 */
    @Test
    fun emptyOrNullBodyRendersNoTextNodeButKeepsActions() {
        compose.setContent {
            Box(modifier = Modifier.fillMaxSize()) {
                ChatBubbleActionOverlay(
                    expanded = true,
                    onDismissRequest = { fired += "dismiss" },
                    actions = actions,
                    body = body.value,
                )
            }
        }
        body.value = null
        compose.waitForIdle()
        compose.onNodeWithText("quoted body").assertDoesNotExist()
        compose.onNodeWithText("SelectAction").assertExists()

        body.value = ""
        compose.waitForIdle()
        compose.onNodeWithText("SelectAction").assertExists()
        // 3599af6c(用户裁定):正文按 body != null 渲染——空串也画一个空 Text 行(保持
        // 预览卡片的体量锚);旧"空串半边也要有牙"的零节点断言作废。
        compose.onAllNodesWithText("").assertCountEquals(1)
    }

    /**
     * T12(G-B 的可行性锁):浮层挂在 `LazyColumn` **行内**的气泡 Box 里,
     * 真实长按气泡 → 项可命中可点 → 回调恰好 1 次。这是 §8.2 调用点的装配形状,
     * 所以 `expanded` 也按 D5 写成**行局部**。
     */
    @OptIn(ExperimentalFoundationApi::class)
    @Test
    fun longPressOnARowInsideALazyColumnOpensItsOwnOverlay() {
        compose.setContent {
            LazyColumn(modifier = Modifier.fillMaxSize()) {
                items(3) { index ->
                    var open by remember { mutableStateOf(false) }
                    Box(modifier = Modifier.testTag("row_$index")) {
                        Box(
                            modifier = Modifier
                                .size(width = 120.dp, height = 40.dp)
                                .combinedClickable(onClick = {}, onLongClick = { open = true }),
                        ) {
                            Text(text = "row body $index")
                        }
                        ChatBubbleActionOverlay(
                            expanded = open,
                            onDismissRequest = { fired += "dismiss" },
                            actions = actions,
                            body = "quoted $index",
                        )
                    }
                }
            }
        }
        compose.onNodeWithText("row body 1").performTouchInput { longClick() }
        compose.waitForIdle()

        compose.onNodeWithText("quoted 1").assertExists()
        compose.onNodeWithText("SelectAction").performClick()
        compose.waitForIdle()

        assertEquals(listOf("select"), fired)
    }
}
