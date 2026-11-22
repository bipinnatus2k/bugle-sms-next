package dev.bipinnatus.messaging.core.chatui

import android.view.WindowManager
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Call
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import dev.bipinnatus.messaging.core.designsystem.MessagingOverlay
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog
import android.app.Dialog as AndroidDialog

/**
 * `ChatBubbleActionOverlay` 的规格 ③草案测试(§4.5)。
 *
 * 形态 = **全屏覆盖窗**(Dialog + 组合层压暗 + 消息预览 + 动作卡)。与 ③ §10.2 旧测试的两条
 * 记账相反:点外关闭在新形态下**可测**(全窗面真实触摸,PT-N2b:绝对坐标打边缘命中),
 * 而旧 T16 的"两行浮层同时开"在窗口形态下作废(浮层互斥是窗口的天性)。
 *
 * 像素脸迁移 PT-S4/S6/S7a:显式容器色有像素脸(整层命中数 ≥ 1000,离 6683 与 0 两头都远);
 * tag 挂卡层、采样避开文本叶子(文本叶子中心是字形色);PT-N2 实测 Dialog 内捕获同样可用。
 * 时序脸(出窗动画播完才回调、单飞闸)用 `mainClock.autoAdvance = false` 逐帧驱动。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ChatBubbleActionOverlayTest {

    @get:Rule
    val compose = createComposeRule()

    private val fired = mutableListOf<String>()
    private val dismissCount = mutableListOf<Int>()

    /** 状态**提到测试侧**(§15.5:写在 setContent 里又不 remember,写入永不生效)。 */
    private val expanded: MutableState<Boolean> = mutableStateOf(false)

    private val actions = listOf(
        ChatBubbleAction(label = "SelectAction", onClick = { fired += "select" }),
        ChatBubbleAction(label = "CopyAction", onClick = { fired += "copy" }),
    )

    /** 期望色与几何换算都读自被测 composition(③ §15.3 手法;一次 setContent 内完成)。 */
    private var cardColorArgb = 0
    private var glyphColorArgb = 0
    private var iconShiftPx = 0f
    private var itemPaddingPx = 0f

    @Composable
    private fun readExpectations() {
        cardColorArgb = MaterialTheme.colorScheme.surfaceContainerHigh.toArgb()
        glyphColorArgb = MaterialTheme.colorScheme.onSurface.toArgb()
        with(LocalDensity.current) {
            iconShiftPx = (MessagingOverlay.itemIconSize + MessagingOverlay.iconTextGap).toPx()
            itemPaddingPx = MessagingOverlay.itemPaddingH.toPx()
        }
    }

    /** 调用点形状:dismiss 同时收 expanded(浮层的回调契约,见组件 KDoc);T12 换行局部状态。 */
    @Composable
    private fun OverlayHost(
        open: Boolean = expanded.value,
        onDismiss: () -> Unit = {
            dismissCount += 1
            expanded.value = false
        },
        actions: List<ChatBubbleAction> = this.actions,
        outgoing: Boolean = false,
        cluster: ChatBubbleCluster = ChatBubbleCluster.Isolated,
        anchor: Rect? = null,
        previewFooter: (@Composable ColumnScope.() -> Unit)? = null,
        preview: @Composable ColumnScope.() -> Unit = { Text(text = "preview body") },
    ) {
        readExpectations()
        ChatBubbleActionOverlay(
            expanded = open,
            onDismissRequest = onDismiss,
            actions = actions,
            outgoing = outgoing,
            cluster = cluster,
            anchor = anchor,
            paneTitle = "Action menu",
            previewFooter = previewFooter,
            preview = preview,
        )
    }

    /** 全窗面上绝对坐标的点外触摸(PT-R1 手法迁窗):左上角内侧 1px。 */
    private fun tapOutsideEdge() {
        compose.onNodeWithTag(ChatBubbleActionOverlayTags.surface)
            .performTouchInput {
                down(Offset(1f, 1f))
                up()
            }
    }

    // ------------------------------------------------------------- T9 形状:expanded 两半边

    /** T9:`expanded` 两半边——收起时动作项不存在,展开时存在。 */
    @Test
    fun itemsExistOnlyWhileExpanded() {
        compose.setContent { OverlayHost() }
        compose.waitForIdle()
        compose.onNodeWithText("SelectAction").assertDoesNotExist()

        expanded.value = true
        compose.waitForIdle()
        compose.onNodeWithText("SelectAction").assertExists()
    }

    // ------------------------------------------------------------- 点外关闭(③草案 §4.5 新锁)

    /**
     * 点外关闭恰好一次(③草案 §4.5):全窗面真实触摸、绝对坐标打边缘(PT-N2b 实测该面可
     * 命中)。旧形态"点外不可测"的记账(③ §3.3 b4/b5、§3.6 h10)随 Q5 作废。
     */
    @Test
    fun outsideTapDismissesExactlyOnceAndItemsVanish() {
        compose.setContent { OverlayHost() }
        expanded.value = true
        compose.waitForIdle()
        compose.onNodeWithText("SelectAction").assertExists()

        tapOutsideEdge()
        compose.waitForIdle()

        assertEquals(listOf(1), dismissCount)
        compose.onNodeWithText("SelectAction").assertDoesNotExist()
        compose.onNodeWithText("CopyAction").assertDoesNotExist()
    }

    // ------------------------------------------------------------- 状态机脸(不关不收/关了才收/关后归空)

    /**
     * PT-A6 三条 + 出窗时序(③草案 §4.2/§5.2-3):点动作项 → onClick 立即执行,但 dismiss
     * **不**同步回调(不关不收);附随轨淡出(120ms)播完仍未回调;出窗全程(80+300ms)
     * 播完才回调恰好一次(关了才收);回调后项集归空(关后项集归空)。
     * 逐帧驱动:`autoAdvance = false` 冻结帧钟,`advanceTimeBy` 按裁定值推进。
     */
    @Test
    fun actionItemClickFiresImmediatelyAndDismissesOnlyAfterTheExitAnimation() {
        compose.setContent { OverlayHost() }
        expanded.value = true
        compose.waitForIdle() // auto-advance:进场播完,相位 = Open
        compose.mainClock.autoAdvance = false

        compose.onNodeWithText("CopyAction").performClick()
        assertEquals("onClick must fire immediately", listOf("copy"), fired)
        assertEquals("dismiss must not fire before the exit animation ends", 0, dismissCount.size)

        compose.mainClock.advanceTimeBy(MessagingOverlay.attachedFadeOutMs.toLong())
        assertEquals("the 120ms attached fade-out alone must not finish the exit", 0, dismissCount.size)

        compose.mainClock.advanceTimeBy(1_000L)
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()

        assertEquals("dismiss must fire exactly once after the exit animation", 1, dismissCount.size)
        compose.onNodeWithText("CopyAction").assertDoesNotExist()
    }

    /**
     * 单飞闸(③草案 §5.2-3):出窗动画期间窗还在,只是不再响应——第二次点外被吞,
     * dismiss 仍恰好一次;进窗期间点外 = 同一扇闸,同样被吞。
     */
    @Test
    fun singleFlightGateSwallowsTriggersDuringEnterAndExit() {
        compose.setContent { OverlayHost() }
        compose.mainClock.autoAdvance = false
        expanded.value = true
        // 逐帧推进到全屏窗组合出现(此时进场动画仍在 300ms 早期,相位 = Entering):
        // Dialog 内容是独立组合,先于动画完成数帧出现。
        var surfaceShown = false
        for (frame in 1..40) {
            compose.mainClock.advanceTimeBy(16L)
            if (compose.onAllNodesWithTag(ChatBubbleActionOverlayTags.surface)
                    .fetchSemanticsNodes().isNotEmpty()
            ) {
                surfaceShown = true
                break
            }
        }
        assertTrue("the fullscreen dialog must compose within the enter animation", surfaceShown)

        // 进窗期间点外:被吞。
        tapOutsideEdge()
        assertEquals(0, dismissCount.size)

        // 进窗播完 → 相位 Open;再点外 = 第一次触发(出场开始)。
        compose.mainClock.advanceTimeBy(1_000L)
        tapOutsideEdge()
        // 出窗动画期间第二次触发:被吞(单飞)。
        tapOutsideEdge()
        assertEquals(0, dismissCount.size)

        compose.mainClock.advanceTimeBy(1_000L)
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()

        assertEquals(1, dismissCount.size)
        compose.onNodeWithText("SelectAction").assertDoesNotExist()
    }

    // ------------------------------------------------------------- 预览内容脸(PT-T1 半边 + 新锁)

    /**
     * T10(D14 的正锁迁移):预览正文与动作项**共存**——正文节点存在(可命中),
     * 动作项照样可点、回调恰好 1 次。
     */
    @Test
    fun previewBodyAndActionItemCoexistAndTheItemClickStillLands() {
        compose.setContent { OverlayHost() }
        expanded.value = true
        compose.waitForIdle()

        compose.onNodeWithText("preview body").assertExists()
        compose.onNodeWithText("CopyAction").performClick()
        compose.waitForIdle()

        assertEquals(listOf("copy"), fired)
    }

    /** T11(§6.2 沿用):空预览槽 = 无正文面,动作项仍在(附件型消息照常出浮层)。 */
    @Test
    fun emptyPreviewRendersNoBodyNodeButKeepsActions() {
        compose.setContent { OverlayHost(preview = {}) }
        expanded.value = true
        compose.waitForIdle()

        compose.onNodeWithText("preview body").assertDoesNotExist()
        compose.onNodeWithText("SelectAction").assertExists()
    }

    /**
     * 预览滚动(③草案 §4.1):内容高于视口时预览框**不撑破**(视口高 < 内容高),
     * 多步真实拖拽在框内滚(动起来的是内容,不是浮层)。
     * 手法照 AGENTS 怪癖:一次注入拖拽的滚动标志可能没有组合帧,拆 3 步 `moveTo`。
     */
    @Test
    fun tallPreviewStaysInFrameAndScrollsInsideIt() {
        val longBody = "scroll body ".repeat(400)
        compose.setContent { OverlayHost(preview = { Text(text = longBody) }) }
        expanded.value = true
        compose.waitForIdle()

        val frame = compose.onNodeWithTag(ChatBubbleActionOverlayTags.preview)
            .getBoundsInRoot()
        val body = compose.onNodeWithText(longBody, useUnmergedTree = true)
            .getUnclippedBoundsInRoot()
        assertTrue(
            "the preview viewport must cap the content: frame=$frame body=$body",
            (frame.bottom - frame.top) < (body.bottom - body.top),
        )

        compose.onNodeWithTag(ChatBubbleActionOverlayTags.preview).performTouchInput {
            down(Offset(center.x, center.y))
            moveTo(Offset(center.x, center.y - 100f))
            moveTo(Offset(center.x, center.y - 200f))
            moveTo(Offset(center.x, center.y - 300f))
            up()
        }
        compose.waitForIdle()

        val scrolled = compose.onNodeWithText(longBody, useUnmergedTree = true)
            .getUnclippedBoundsInRoot()
        assertTrue("the content must scroll inside the frame: $body -> $scrolled", scrolled.top < body.top)
    }

    // ------------------------------------------------------------- 动作卡像素脸(PT-S4/S6/S7a 迁移)

    /**
     * PT-S4/S7a 迁移:显式容器色(surfaceContainerHigh)有像素脸——卡层捕获的整层命中数
     * ≥ 1000(离 6683 与 0 两头都远;退回默认容器色时是 0);PT-S6:采样避开文本叶子,
     * 文本叶子(unmerged)捕获里**有**字形色像素,卡层采样点(水平内缩带)是卡色。
     */
    @Test
    fun actionCardPaintsTheHighContainerColorWithAPixelFace() {
        compose.setContent { OverlayHost() }
        expanded.value = true
        compose.waitForIdle()

        val bitmap = compose.onNodeWithTag(ChatBubbleActionOverlayTags.card)
            .captureToImage().asAndroidBitmap()
        var hits = 0
        for (x in 0 until bitmap.width) {
            for (y in 0 until bitmap.height) {
                if (bitmap.getPixel(x, y) == cardColorArgb) hits++
            }
        }
        assertTrue("the card layer must be filled with surfaceContainerHigh: hits=$hits", hits >= 1_000)

        // PT-S6 半边:卡身采样点(项水平内缩带,避开文本)是卡色;文本叶子捕获里有字形色。
        val midLeft = bitmap.getPixel(5, bitmap.height / 4)
        assertEquals("the card padding band must be the card color", cardColorArgb, midLeft)
        val leafBitmap = compose.onNodeWithText("SelectAction", useUnmergedTree = true)
            .captureToImage().asAndroidBitmap()
        var glyphHits = 0
        for (x in 0 until leafBitmap.width) {
            for (y in 0 until leafBitmap.height) {
                if (leafBitmap.getPixel(x, y) == glyphColorArgb) glyphHits++
            }
        }
        assertTrue("the text leaf must paint glyph pixels", glyphHits > 0)
        assertNotEquals("the text leaf must not be the card color", cardColorArgb, glyphColorArgb)
    }

    // ------------------------------------------------------------- 几何脸(PT-S3 @ 24dp 档)

    /**
     * PT-S3 迁移(C8 连带):带图标项的标签左缘比无图标项右移 **图标 24 + 间距 8**;
     * 无图标项的标签左缘 = 项水平内缩 12。两个必要条件照旧:查询带 `useUnmergedTree`,
     * 比较对象是同卡内的两段文本(图标 `contentDescription = null`,没有语义节点)。
     */
    @Test
    fun iconShiftsTheLabelByIconSizePlusGap() {
        val withIcon = listOf(
            ChatBubbleAction(label = "WithIcon", icon = Icons.Filled.Call, onClick = {}),
            ChatBubbleAction(label = "WithoutIcon", onClick = {}),
        )
        compose.setContent { OverlayHost(actions = withIcon) }
        expanded.value = true
        compose.waitForIdle()

        val cardLeft = compose.onNodeWithTag(ChatBubbleActionOverlayTags.card)
            .getBoundsInRoot().left
        val withIconLeft = compose.onNodeWithText("WithIcon", useUnmergedTree = true)
            .getBoundsInRoot().left
        val withoutIconLeft = compose.onNodeWithText("WithoutIcon", useUnmergedTree = true)
            .getBoundsInRoot().left

        val shift = (withIconLeft - withoutIconLeft).value
        val shiftExpected =
            (MessagingOverlay.itemIconSize + MessagingOverlay.iconTextGap).value
        assertTrue(
            "the icon item's label must start icon+gap further right: " +
                "$withIconLeft vs $withoutIconLeft",
            kotlin.math.abs(shift - shiftExpected) <= 1.5f,
        )
        val padDelta = (withoutIconLeft - cardLeft).value
        assertTrue(
            "the no-icon label must sit at the item padding: $withoutIconLeft vs card $cardLeft",
            kotlin.math.abs(padDelta - MessagingOverlay.itemPaddingH.value) <= 1.5f,
        )
    }

    // ------------------------------------------------------------- a11y 脸(③草案 §4.4)

    /** 窗面 paneTitle + 破坏性动作 stateDescription + 禁用项 Disabled 语义。 */
    @Test
    fun surfaceCarriesPaneTitleAndItemsCarryDestructiveAndDisabledSemantics() {
        val special = listOf(
            ChatBubbleAction(
                label = "DeleteAction",
                onClick = {},
                destructive = true,
                stateDescription = "Deletes the message",
            ),
            ChatBubbleAction(label = "DisabledAction", onClick = {}, enabled = false),
        )
        compose.setContent { OverlayHost(actions = special) }
        expanded.value = true
        compose.waitForIdle()

        val surface = compose.onNodeWithTag(ChatBubbleActionOverlayTags.surface)
            .fetchSemanticsNode().config
        assertEquals("Action menu", surface[SemanticsProperties.PaneTitle])

        val delete = compose.onNodeWithText("DeleteAction").fetchSemanticsNode().config
        assertEquals("Deletes the message", delete[SemanticsProperties.StateDescription])

        compose.onNodeWithText("DisabledAction").assertIsNotEnabled()
    }

    // ------------------------------------------------------------- PT-N4 落地:窗体属性清零

    /**
     * PT-N4 落地面:组合内清零窗体自带压暗与平台窗动画(dimAmount=0、windowAnimations=0),
     * 压暗 0.7 全部由组合层承担。
     */
    @Test
    fun dialogWindowPlatformDimAndAnimationAreZeroed() {
        compose.setContent { OverlayHost() }
        expanded.value = true
        compose.waitForIdle()

        val latest: AndroidDialog = ShadowDialog.getLatestDialog()
        val attrs = latest.window!!.attributes
        assertEquals("the platform window animation must be off", 0, attrs.windowAnimations)
        assertEquals(
            "the platform dim must be off; the 0.7 dim is a composition layer",
            0f,
            attrs.dimAmount,
        )
    }

    // ------------------------------------------------------------- T12 形状迁移:行局部 + LazyColumn

    /**
     * T12(G-B 的可行性锁迁移):浮层挂在 `LazyColumn` **行内**的气泡 Box 里,真实长按
     * 气泡 → 全屏窗出现 → 项可命中可点 → 回调恰好 1 次。`expanded` 仍按 D5 写成**行局部**。
     */
    @OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
    @Test
    fun longPressOnARowInsideALazyColumnOpensItsOwnOverlay() {
        var open by mutableStateOf(false)
        compose.setContent {
            LazyColumn(modifier = Modifier.fillMaxSize()) {
                items(3) { index ->
                    Box(modifier = Modifier.testTag("row_$index")) {
                        Box(
                            modifier = Modifier
                                .size(width = 120.dp, height = 40.dp)
                                .combinedClickable(onClick = {}, onLongClick = { open = true }),
                        ) {
                            Text(text = "row body $index")
                        }
                        if (open && index == 1) {
                            OverlayHost(
                                open = open,
                                onDismiss = { open = false },
                            )
                        }
                    }
                }
            }
        }
        compose.onNodeWithText("row body 1").performTouchInput { longClick() }
        compose.waitForIdle()

        compose.onNodeWithText("preview body").assertExists()
        compose.onNodeWithText("SelectAction").performClick()
        compose.waitForIdle()

        assertEquals(listOf("select"), fired)
    }

    // ------------------------------------- R5 锚定摆放(2026-10-26 真机反馈修订,③草案 §11)

    /** clamp 几何的纯函数脸(脱离 Compose):贴快照顶、窗内双缘 clamp、无锚点回退居中。 */
    @Test
    fun anchoredOffsetMathClampsAndFallsBackToCentering() {
        // 快照顶在窗内:预览顶 = 快照顶。
        assertEquals(
            100,
            anchoredOverlayOffsetY(anchorTop = 100f, windowHeightPx = 470, stackHeightPx = 152, marginPx = 8),
        )
        // 上越界:clamp 到窗顶 margin。
        assertEquals(8, anchoredOverlayOffsetY(anchorTop = 0f, windowHeightPx = 470, stackHeightPx = 152, marginPx = 8))
        // 下越界(快照贴窗底):整栈上移,底 = 窗底 - margin。
        assertEquals(
            310,
            anchoredOverlayOffsetY(anchorTop = 460f, windowHeightPx = 470, stackHeightPx = 152, marginPx = 8),
        )
        // 无锚点:回退垂直居中((470-152)/2)。
        assertEquals(
            159,
            anchoredOverlayOffsetY(anchorTop = null, windowHeightPx = 470, stackHeightPx = 152, marginPx = 8),
        )
        // 首帧窗尺寸未到:安全落 margin(不崩、不为负)。
        assertEquals(8, anchoredOverlayOffsetY(anchorTop = 100f, windowHeightPx = 0, stackHeightPx = 0, marginPx = 8))
        // 真全屏窗:底部安全区独立于顶部 margin(状态栏/导航栏不等高)。
        assertEquals(
            392,
            anchoredOverlayOffsetY(
                anchorTop = null,
                windowHeightPx = 1000,
                stackHeightPx = 200,
                marginPx = 8,
                bottomMarginPx = 24,
            ),
        )
        assertEquals(
            8,
            anchoredOverlayOffsetY(
                anchorTop = 0f,
                windowHeightPx = 1000,
                stackHeightPx = 200,
                marginPx = 8,
                bottomMarginPx = 24,
            ),
        )
        assertEquals(
            776,
            anchoredOverlayOffsetY(
                anchorTop = 2000f,
                windowHeightPx = 1000,
                stackHeightPx = 200,
                marginPx = 8,
                bottomMarginPx = 24,
            ),
        )
    }

    /**
     * R5 正面锁:预览顶 = 快照顶(窗内、不越界);R12 横向锁:整栈方向侧边 = 快照同侧边
     * (入向 Start 边 = anchor.left;56/16 固定内缩退役,③草案 §11.6)。
     */
    @Test
    fun previewTopAnchorsToTheSnapshotTopAndHugsTheIncomingSide() {
        compose.setContent { OverlayHost(anchor = Rect(left = 40f, top = 100f, right = 200f, bottom = 150f)) }
        expanded.value = true
        compose.waitForIdle()

        val preview = compose.onNodeWithTag(ChatBubbleActionOverlayTags.preview).getBoundsInRoot()
        assertEquals(
            "preview top must sit on the snapshot top",
            100f,
            preview.top.value,
            1.5f,
        )
        assertEquals(
            "incoming preview start edge must sit on the snapshot start edge (R12)",
            40f,
            preview.left.value,
            1.5f,
        )
    }

    /** R5 方向半边 + R12:出向预览 End 边 = 快照 End 边(anchor.right),不再内缩 16。 */
    @Test
    fun outgoingPreviewAnchorsToTheSnapshotEndEdge() {
        compose.setContent {
            OverlayHost(
                outgoing = true,
                anchor = Rect(left = 100f, top = 100f, right = 280f, bottom = 150f),
            )
        }
        expanded.value = true
        compose.waitForIdle()

        val preview = compose.onNodeWithTag(ChatBubbleActionOverlayTags.preview).getBoundsInRoot()
        assertEquals("preview top must sit on the snapshot top", 100f, preview.top.value, 1.5f)
        assertEquals(
            "outgoing preview end edge must sit on the snapshot end edge (R12)",
            280f,
            preview.right.value,
            1.5f,
        )
    }

    /** R5 clamp 脸:快照贴窗底时整栈上移,动作卡底不越过窗底 margin。 */
    @Test
    fun bottomOverflowShiftsTheWholeStackBackInsideTheWindow() {
        compose.setContent { OverlayHost(anchor = Rect(left = 0f, top = 400f, right = 200f, bottom = 450f)) }
        expanded.value = true
        compose.waitForIdle()

        val window = compose.onNodeWithTag(ChatBubbleActionOverlayTags.surface).getBoundsInRoot()
        val preview = compose.onNodeWithTag(ChatBubbleActionOverlayTags.preview).getBoundsInRoot()
        val card = compose.onNodeWithTag(ChatBubbleActionOverlayTags.card).getBoundsInRoot()
        assertTrue(
            "the anchored stack must be pulled up: preview.top=${preview.top}",
            preview.top.value < 400f,
        )
        assertTrue(
            "the card bottom must clear the window bottom margin: card=$card window=$window",
            card.bottom.value <= window.bottom.value - MessagingOverlay.windowMargin.value + 1.5f,
        )
    }

    /** R5 降级路径:无锚点(anchor = null,旧调用形状)回退垂直居中——窗底距 == 预览顶。 */
    @Test
    fun anchorlessOverlayFallsBackToVerticalCentering() {
        compose.setContent { OverlayHost(anchor = null) }
        expanded.value = true
        compose.waitForIdle()

        val window = compose.onNodeWithTag(ChatBubbleActionOverlayTags.surface).getBoundsInRoot()
        val preview = compose.onNodeWithTag(ChatBubbleActionOverlayTags.preview).getBoundsInRoot()
        val card = compose.onNodeWithTag(ChatBubbleActionOverlayTags.card).getBoundsInRoot()
        assertEquals(
            "centered fallback: window bottom - card bottom must equal the preview top",
            window.bottom.value - card.bottom.value,
            preview.top.value,
            2f,
        )
    }

    /** R7 组件半边:previewFooter 渲染在预览气泡**下方**(与列表行同款说明件的落位契约)。 */
    @Test
    fun previewFooterRendersBelowThePreviewBubble() {
        compose.setContent {
            OverlayHost(previewFooter = { Text(text = "footer caption") })
        }
        expanded.value = true
        compose.waitForIdle()

        // tag 的 preview 节点 = 滚动框(气泡 + 说明件的共同祖先),所以"下方"读两条:
        // 说明件是滚动内容的**最后一个**元素(底 = 框底),且在正文之下(正文与它之间隔着
        // 气泡自身的底 padding + 垫高)——若说明件被错画进气泡内容列,这两条必有一条红。
        val body = compose.onNodeWithText("preview body", useUnmergedTree = true).getBoundsInRoot()
        val preview = compose.onNodeWithTag(ChatBubbleActionOverlayTags.preview).getBoundsInRoot()
        val footer = compose.onNodeWithText("footer caption", useUnmergedTree = true).getBoundsInRoot()
        assertTrue(
            "the preview footer must sit below the bubble body: body=$body footer=$footer",
            footer.top > body.bottom,
        )
        assertEquals(
            "the preview footer must be the last element in the scroll frame",
            preview.bottom.value,
            footer.bottom.value,
            1.5f,
        )
    }

    // ------------------------------------- R10(2026-11-19 用户反馈):卡片同边 + 压暗底说明件色

    /**
     * R10 几何锁(入向):动作卡的**起点边**与预览气泡同边(都吃起点内缩 56dp),不再
     * 贴窗 margin 探出气泡 56dp——旧实现下这条读数是 `card.left=8` vs `preview.left=64`。
     */
    @Test
    fun incomingActionCardSharesThePreviewLeadingEdge() {
        compose.setContent { OverlayHost(anchor = Rect(left = 0f, top = 100f, right = 200f, bottom = 150f)) }
        expanded.value = true
        compose.waitForIdle()

        val preview = compose.onNodeWithTag(ChatBubbleActionOverlayTags.preview).getBoundsInRoot()
        val card = compose.onNodeWithTag(ChatBubbleActionOverlayTags.card).getBoundsInRoot()
        assertEquals(
            "the incoming card's leading edge must sit on the preview's leading edge",
            preview.left.value,
            card.left.value,
            1.5f,
        )
    }

    /** R10 几何锁(出向):动作卡的**终点边**与预览气泡同边(都吃终点内缩 16dp)。 */
    @Test
    fun outgoingActionCardSharesThePreviewTrailingEdge() {
        compose.setContent {
            OverlayHost(
                outgoing = true,
                anchor = Rect(left = 100f, top = 100f, right = 320f, bottom = 150f),
            )
        }
        expanded.value = true
        compose.waitForIdle()

        val preview = compose.onNodeWithTag(ChatBubbleActionOverlayTags.preview).getBoundsInRoot()
        val card = compose.onNodeWithTag(ChatBubbleActionOverlayTags.card).getBoundsInRoot()
        assertEquals(
            "the outgoing card's trailing edge must sit on the preview's trailing edge",
            preview.right.value,
            card.right.value,
            1.5f,
        )
    }

    /**
     * R10 色彩锁:预览侧说明件槽的 `LocalContentColor` = 恒定浅色档(压暗底上的对比度补偿);
     * 列表侧仍走 [ChatBubbleCore] 的默认 `onSurfaceVariant`(该半边由列表截图/既有用法锁)。
     */
    @Test
    fun previewFooterInheritsTheOverlayLightContentColor() {
        var footerColor: Color? = null
        compose.setContent {
            OverlayHost(
                previewFooter = {
                    footerColor = LocalContentColor.current
                    Text(text = "footer caption")
                },
            )
        }
        expanded.value = true
        compose.waitForIdle()

        assertEquals(MessagingOverlay.previewFooterContentColor, footerColor)
    }

    /**
     * R10 窗口锁:浮层窗必须 edge-to-edge 布局(`FLAG_LAYOUT_IN_SCREEN`),压暗层才能盖住
     * 状态栏/导航栏,且 Dialog 窗与 edge-to-edge 的 Activity 窗同原点(快照锚不整体偏一个
     * 状态栏高——规格 ③草案 §11.4 的遗留复核条款)。
     */
    @Test
    fun dialogWindowIsLaidOutEdgeToEdge() {
        compose.setContent { OverlayHost() }
        expanded.value = true
        compose.waitForIdle()

        val latest: AndroidDialog = ShadowDialog.getLatestDialog()
        val attrs = latest.window!!.attributes
        assertTrue(
            "the overlay dialog must request a full-screen (in-screen) layout",
            attrs.flags and WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN != 0,
        )
    }
}
