package dev.bipinnatus.messaging.core.chatui

import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.bipinnatus.messaging.core.designsystem.MessagingSwipe
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * `ChatSwipeToReveal` 的规格 ⑦ §17.4 测试(取代 §10.2 整表;T6–T9 + T10/T11/T15 + T19–T27)。
 *
 * 契约换成了 **reveal-then-tap**(⑦-r3 D16):滑过线只让行**驻留**在执行位,执行挂在动作格自己的
 * `onClick` 上。所以这个宿主要替 Screen 持揭示态([revealed])——组件不再自己拥有真相(D17),
 * 而"一次手势执行一次"的旧断言形状在这里根本不存在。
 *
 * 三条手法约束一条不改:手势打在**满宽节点**上(⑦ §3.6-2)、控距用 [yieldContentLeftBy] 并把
 * `touchSlop` 从 composition 读进来(⑦ §3.10)、一条测试方法**只调一次** `setContent`(②b R15-10)。
 * 命中面一律走 `contentDescription`:组件**不给动作格打 tag**(§17.2 不给组件加生产 tag),
 * `conversation_list_reveal_*` 那种 tag 只在 feature 侧作为**手势目标**存在。
 *
 * 图标一律现造**实心方块**(⑦ D5:chatui 不 import 任何图标集,测试面同样不例外);空心矢量一个
 * 像素都不画,"揭示层铺满行高 / 图标居中"(T15)就没有可测面。tint 由测试侧 `LocalContentColor` 供给。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ChatSwipeToRevealTest {

    @get:Rule
    val compose = createComposeRule()

    /** 组件的**推**上报(含收回的 `null`)。首帧**不**上报——`drop(1)` 掉的正是那一帧的读数,见 T27。 */
    private val reports = mutableStateListOf<ChatSwipeDirection?>()

    /** 测试在这里扮演 Screen:揭示态的权威(⑦-r3 D17)。 */
    private val revealed = mutableStateOf<ChatSwipeDirection?>(null)

    private val enabled = mutableStateOf(true)

    /**
     * Screen 的两半闭环:报告既记账,也**写回**权威(D17)。不写回则 shield 报上来的 `null` 只是
     * 一句空话——行的开合由**拉**那条 Effect 决定,而它只看 `revealed`(⑦-r3 实测:宿主不写回时
     * T21 的收回断言只能收到报告、像素仍停在揭示位)。
     */
    private val reportAsScreen: (ChatSwipeDirection?) -> Unit = {
        reports += it
        revealed.value = it
    }

    /** 动作格被点的记录,按 `contentDescription` 命名。 */
    private val cellFires = mutableStateListOf<String>()

    /** 正文自己的点击/长按记录(T19/T21/T21b 的对照面)。 */
    private val bodyEvents = mutableStateListOf<String>()

    /** 每次重组都换一个**新** lambda:T26 的 `rememberUpdatedState` 才有东西可锁。 */
    private var handler: (ChatSwipeDirection?) -> Unit = reportAsScreen

    /** 一侧几个动作(1 或 2),由宿主在组合期读取。 */
    private var perSide = 1

    /** 当前这一套 actions 的收集器;T26 换新值 + 逼一次重组,旧的一套必须还指着旧的容器。 */
    private var cellSink = cellFires

    /** 从 composition 读到的平台 `ViewConfiguration.touchSlop`(见 [yieldContentLeftBy])。 */
    private var touchSlopPx = 0f

    private companion object {
        const val ContentHeight = 48
        const val IconTint = 0xFF00FF00L // Color.Green 的 ARGB
        const val StartCell0 = 0xFF112233
        const val StartCell1 = 0xFF223311
        const val EndCell0 = 0xFF332211
        const val EndCell1 = 0xFF221133
        const val ContentWhite = 0xFFFFFFFF

        /** 图标中心距行缘的距离:backgroundPadding 24 + iconSize 的一半 12(T15/T23 的采样列)。 */
        const val IconCenterFromEdge = 36
    }

    @Composable
    private fun revealHost() {
        touchSlopPx = LocalViewConfiguration.current.touchSlop
        CompositionLocalProvider(
            LocalContentColor provides Color(IconTint),
        ) {
            ChatSwipeToReveal(
                startToEndActions = sideActions("start", StartCell0, StartCell1, cellSink),
                endToStartActions = sideActions("end", EndCell0, EndCell1, cellSink),
                revealLimit = MessagingSwipe.revealLimit,
                threshold = MessagingSwipe.threshold,
                revealed = revealed.value,
                onRevealedChange = handler,
                enabled = enabled.value,
                modifier = Modifier.fillMaxWidth().testTag("reveal"),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(ContentHeight.dp) // 测试替身的行高,不是交付几何(P1 只管 main 源集)
                        .background(Color(ContentWhite))
                        .testTag("content")
                        // 正文自己的一层指针输入(⑦ §5.3 I-1:行节点上只有一个 pointerInput 来源)。
                        // T19/T21/T21b 要读的就是"这一层有没有收到"。
                        .combinedClickable(
                            onClick = { bodyEvents += "body-tap" },
                            onLongClick = { bodyEvents += "body-long" },
                        ),
                )
            }
        }
    }

    /**
     * 一侧的 1–2 个动作。[sink] 在**创建期**就被每个 `onClick` 捕获,而不是调用时才读属性:这样
     * [cellSink] 换值 + 一次重组之后,旧那一套 closure 仍指向旧容器。T26 的"旧 actions 不许执行"
     * 全靠这一条才有牙——读属性的写法下,旧 closure 也会把结果记到新容器里,断言恒绿。
     */
    @Composable
    private fun sideActions(
        prefix: String,
        cell0: Long,
        cell1: Long,
        sink: MutableList<String>,
    ): List<ChatSwipeAction> =
        buildList {
            add(
                ChatSwipeAction(
                    icon = blockIcon(),
                    onClick = { sink += "$prefix-0" },
                    backgroundColor = Color(cell0),
                    contentDescription = "$prefix-0",
                ),
            )
            if (perSide == 2) {
                add(
                    ChatSwipeAction(
                        icon = blockIcon(),
                        onClick = { sink += "$prefix-1" },
                        backgroundColor = Color(cell1),
                        contentDescription = "$prefix-1",
                    ),
                )
            }
        }

    /**
     * 实心方块图标:`Icon` 的 tint 走 `LocalContentColor`,所以画出来的像素恒等于 [IconTint],
     * "图标居中"才有可测面(空心图标什么都画不出来)。
     *
     * ui 1.12.1 的形状是 `addPath(pathData: List<PathNode>, fill: Brush?)`——没有 `PathData {}`
     * DSL,也没有 `Fill` 密封类(两条 `Unresolved reference` 实测),路径串走
     * `androidx.compose.ui.graphics.vector.PathParser`。仍不 import 任何图标集(⑦ D5)。
     */
    private fun blockIcon(): ImageVector = ImageVector.Builder(
        name = "block",
        defaultWidth = MessagingSwipe.iconSize,
        defaultHeight = MessagingSwipe.iconSize,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).addPath(
        pathData = PathParser().parsePathString("M0,0 L24,0 L24,24 L0,24 Z").toNodes(),
        fill = SolidColor(Color.Black),
    ).build()

    /**
     * 把行往左**让出** [yield] 的距离:先走过被 slop 吃掉的那一段,剩下的才是让出量。
     * slop 从 composition 里读([touchSlopPx]),不写死——它是平台的数,不是本仓的。
     */
    private fun yieldContentLeftBy(yield: Dp) {
        compose.onNodeWithTag("reveal").performTouchInput {
            down(center)
            moveTo(position = Offset(center.x - (touchSlopPx + yield.toPx()), center.y))
            up()
        }
    }

    /** 往右让出(左侧揭示)的同一件事。 */
    private fun yieldContentRightBy(yield: Dp) {
        compose.onNodeWithTag("reveal").performTouchInput {
            down(center)
            moveTo(position = Offset(center.x + (touchSlopPx + yield.toPx()), center.y))
            up()
        }
    }

    /** 测试替身里的一次收回:把权威置回 `null`,拉 Effect 会把行开回去。 */
    private fun closeReveal() {
        revealed.value = null
        compose.waitForIdle()
    }

    /** 取 `reveal` 节点上距右缘 [fromRight]、垂直居中那一个像素。 */
    private fun sampleFromRight(fromRight: Int): Int {
        val bitmap = compose.onNodeWithTag("reveal").captureToImage().asAndroidBitmap()
        return bitmap.getPixel(bitmap.width - fromRight, bitmap.height / 2)
    }

    /** 取 `reveal` 节点上距左缘 [fromLeft]、垂直居中那一个像素。 */
    private fun sampleFromLeft(fromLeft: Int): Int {
        val bitmap = compose.onNodeWithTag("reveal").captureToImage().asAndroidBitmap()
        return bitmap.getPixel(fromLeft, bitmap.height / 2)
    }

    /**
     * T9:揭示几何的自洽不变式(⑦ §7 的两条 + ⑦-b 实测的下界 + ⑦-r3 §17.6 的等式)。
     */
    @Test
    fun revealLimitDominatesThresholdAndIconGeometry() {
        assertTrue(
            "revealLimit(${MessagingSwipe.revealLimit}) must exceed threshold(${MessagingSwipe.threshold})",
            MessagingSwipe.revealLimit > MessagingSwipe.threshold,
        )
        assertTrue(
            "revealLimit must fit backgroundPadding + iconSize",
            MessagingSwipe.revealLimit >= MessagingSwipe.backgroundPadding + MessagingSwipe.iconSize,
        )
        assertTrue(
            "threshold(${MessagingSwipe.threshold}) must not be looser than the library's half-anchor rule",
            MessagingSwipe.threshold * 2 >= MessagingSwipe.revealLimit,
        )
        // ⑦-r3 §17.6 的第三条写成**等式**而不是 `>=`:一侧两个动作时两格正好铺满让出来的那一条,
        // 不留 leftover(要三格得先动 revealLimit,登记 R-8)。
        assertEquals(
            "two action cells must tile the revealed strip exactly",
            MessagingSwipe.revealLimit,
            MessagingSwipe.actionCell * 2,
        )
    }

    /**
     * T6:右滑过线 → 上报 `StartToEnd` **恰好一次**,并且**没有回弹**(驻留的证据就是左侧那一格
     * 仍在那里画着)。执行**没有**发生:`cellFires` 必须空(D16)。
     *
     * "恰好"两半都要:先 `waitUntil` 等到方向出现,再 `waitForIdle` 之后仍只有一条。
     */
    @Test
    fun rightSwipeReportsStartToEndOnceAndStaysOpenWithoutExecuting() {
        compose.setContent { revealHost() }
        compose.waitForIdle()

        compose.onNodeWithTag("reveal").performTouchInput { swipeRight() }

        compose.waitUntil("right swipe must report StartToEnd") {
            reports.count { it == ChatSwipeDirection.StartToEnd } == 1
        }
        compose.waitForIdle()
        assertEquals(
            "one settled swipe reports one direction, exactly once",
            listOf<ChatSwipeDirection?>(ChatSwipeDirection.StartToEnd),
            reports.toList(),
        )
        assertEquals("swiping must not execute the action", emptyList<String>(), cellFires)
        // 没有回弹:行左缘仍是揭示格的底色(旧契约在这里会弹回白色)。
        assertEquals(
            "revealed strip must still be painted at the left edge after settling",
            StartCell0.toInt(),
            sampleFromLeft(2),
        )
    }

    /**
     * T7:连续两次左滑(中间由**测试扮演 Screen** 把 `revealed` 置回 `null`)→ 两次各报告一次,
     * 且两次都不执行。
     *
     * 旧 T7 的"回弹到静置位"半边随契约作废(改由 T23 反向锁驻留);这里保留的还是它最初要杀的那个
     * bug:回弹若 suspend 在收集器里,下一次拖拽抢同一把 mutex 会把收集器一起取消,现象是"第二下不
     * 触发"。⑦-r3 之后回弹来自**拉**那条 Effect,收集器不再携带挂起工作,所以这条现在是形状锁。
     */
    @Test
    fun twoLeftSwipesEachReportOnceAndNeverExecute() {
        compose.setContent { revealHost() }
        compose.waitForIdle()

        compose.onNodeWithTag("reveal").performTouchInput { swipeLeft() }
        compose.waitUntil("first left swipe must be reported") {
            reports.count { it == ChatSwipeDirection.EndToStart } == 1
        }
        compose.waitForIdle()

        closeReveal()

        compose.onNodeWithTag("reveal").performTouchInput { swipeLeft() }
        compose.waitUntil("second left swipe must be reported too") {
            reports.count { it == ChatSwipeDirection.EndToStart } == 2
        }
        compose.waitForIdle()
        assertEquals(
            "open, close, open, and the closing nulls are all reported in order",
            listOf<ChatSwipeDirection?>(
                ChatSwipeDirection.EndToStart,
                null,
                ChatSwipeDirection.EndToStart,
            ),
            reports.toList(),
        )
        assertEquals("swiping must not execute the action", emptyList<String>(), cellFires)
    }

    /**
     * T8:阈值行为门 —— 行让出 55dp **不**报告方向、让出 57dp 报告(⑦ §10.2 的边界数据仍照
     * §3.10;这条把 ① 的 R12 从"m3 默认也是 56dp"变成**本仓可证**的事实)。
     *
     * 距离必须自己控:`down(center)` + `moveTo(...)` + `up()`。**不能**用 `swipeLeft()`:它的
     * 位移由节点宽度决定,与 dp 阈值无关(⑦ §15.3)。指针位移还要**加一段 slop**——⑦-b 实测
     * 起手到行真的让位之间被吃掉了 16.0(本环境 density = 1.0,px 与 dp 同值)且不计入让出量,
     * 所以触发边界实测在指针位移 72dp = slop 16 + 阈值 56。
     */
    @Test
    fun dragShorterThanThresholdStaysClosedAndLongerReports() {
        compose.setContent { revealHost() }
        compose.waitForIdle()

        yieldContentLeftBy(55.dp)
        compose.waitForIdle()
        assertEquals(
            "55dp is inside the 56dp threshold, must not report a direction",
            emptyList<ChatSwipeDirection?>(),
            reports.toList(),
        )
        compose.onNodeWithContentDescription("end-0").assertDoesNotExist()

        yieldContentLeftBy(57.dp)
        compose.waitUntil("57dp crosses the threshold and must be reported") {
            reports.contains(ChatSwipeDirection.EndToStart)
        }
        compose.waitForIdle()
        assertEquals(
            listOf<ChatSwipeDirection?>(ChatSwipeDirection.EndToStart),
            reports.toList(),
        )
    }

    /**
     * T10:`enabled = false` 时左滑 → 行根本没让位(动作格节点不存在、方向没报告),
     * 而且**点正文仍归正文**(shield 层不存在,所以正文的 `onClick` 收到那一下)。
     *
     * 后半是 ⑦-r3 新加的形状:多选态用 `enabled` 停侧滑,但行本身必须照常可点。shield 不靠
     * tag 断言存在性,只断言它的**行为缺席**(点击送到了正文)。
     *
     * 记账一条实测:`enabled = false` 时拖拽层不接收手势,于是 `swipeLeft()` 整笔被正文的
     * `clickable` 当成**一次点击**收走(`bodyEvents` 实测 `[body-tap, body-tap]`,第二条才是
     * 显式的 `performClick`)。这正是"停侧滑 = 行退回普通可点行"的形状,不是 bug,但它让滑动那一步
     * 污染了计数器,所以断言前把记录清空。
     */
    @Test
    fun disabledRevealKeepsTheBodyClickable() {
        enabled.value = false
        compose.setContent { revealHost() }
        compose.waitForIdle()

        compose.onNodeWithTag("reveal").performTouchInput { swipeLeft() }
        compose.waitForIdle()
        repeat(5) { compose.waitForIdle() }
        assertEquals(
            "an enabled=false reveal must not report a direction",
            emptyList<ChatSwipeDirection?>(),
            reports.toList(),
        )
        compose.onNodeWithContentDescription("end-0").assertDoesNotExist()

        bodyEvents.clear()
        compose.onNodeWithTag("content").performClick()
        assertEquals(listOf("body-tap"), bodyEvents.toList())
    }

    /**
     * T11:**拖拽途中**(按住未抬)的四件事 —— 该侧格节点已存在、对侧不存在、格的 `onClick` 没被
     * 调用、方向也**还没**报告(⑦ §3.6-4 的揭示时机不变,而"驻留前不执行"是 r3 的新正面锁)。
     *
     * 中途抬指会把这条变成 T6/T7 的形状,所以这里 `down` + `moveTo` 之后**不写 `up()`**;
     * 让出量取 80dp,既过阈值也远不到 revealLimit,断言落在"还在拖"的那一刻。
     */
    @Test
    fun midDragPaintsTheCellButNothingIsReportedOrExecuted() {
        compose.setContent { revealHost() }
        compose.waitForIdle()

        compose.onNodeWithTag("reveal").performTouchInput {
            down(center)
            moveTo(position = Offset(center.x - (touchSlopPx + 80.dp.toPx()), center.y))
            // 到这里手指还按住:performTouchInput 返回时注入的指针不会抬。
        }

        compose.onNodeWithContentDescription("end-0").assertExists()
        compose.onNodeWithContentDescription("start-0").assertDoesNotExist()
        assertEquals(
            "mid-drag must not have reported a direction yet",
            emptyList<ChatSwipeDirection?>(),
            reports.toList(),
        )
        assertEquals("mid-drag must not execute either", emptyList<String>(), cellFires)
    }

    /**
     * T15:揭示层的几何 —— **铺满行高** + **图标垂直居中**(一字不改:D20 让单动作维持今天的
     * 外观,所以这条继续绿才是"没有偷偷改版"的证据)。
     *
     * 这两个面只有像素能读:bounds 面是**有**的(`getBoundsInRoot()`,补上 import 就解析——⑦ §3.5 的
     * C-8 翻案),但它报的是布局坐标与尺寸,读不到"这一格画没画在这里"。手法照
     * T11:按住未抬时揭示层已经画出来了。期望值全部从**渲染结果本身**取,不写 dp→px 算术:
     * 节点高度必须等于内容节点自己那一层的高度(揭示层既不能把它顶高、也不能自己塌成 0),
     * 底色取顶/底两行,图标取 `h/3` 与 `2h/3` 两点(贴顶或贴底的对齐各杀掉其中一点)。
     *
     * 被这条杀掉的形状是 `Modifier.fillMaxSize()`:实测两种容器都不对(⑦ §3.12)——行在
     * `LazyColumn` 里时揭示层只剩**图标自身的 24dp**(行 48dp),行中点靠右缘读到内容白,
     * 就是"没铺满 + 图标不居中"那条现网现象;在有限高的测试根节点里它反过来把节点顶到**父高**
     * (`expected:<48> but was:<470>`)。正确答案是 `matchParentSize()`:尺寸取自兄弟内容层,
     * 与外层约束无关,两栏都对。
     */
    @Test
    fun revealedLayerFillsRowHeightAndCentersItsIconVertically() {
        compose.setContent { revealHost() }
        compose.waitForIdle()

        compose.onNodeWithTag("reveal").performTouchInput {
            down(center)
            moveTo(position = Offset(center.x - (touchSlopPx + 80.dp.toPx()), center.y))
            // 手指按住不放:揭示层此时已在。
        }
        compose.waitForIdle()

        val reveal = compose.onNodeWithTag("reveal").captureToImage().asAndroidBitmap()
        val contentHeight = compose.onNodeWithTag("content")
            .captureToImage().asAndroidBitmap().height
        assertEquals(
            "the reveal node must be exactly as tall as its content row",
            contentHeight,
            reveal.height,
        )
        val actionColor = EndCell0.toInt()
        val tint = IconTint.toInt()
        val rightEdge = reveal.width - 1
        assertEquals(
            "revealed layer must reach the top of the row",
            actionColor,
            reveal.getPixel(rightEdge - 6, 2),
        )
        assertEquals(
            "revealed layer must reach the bottom of the row",
            actionColor,
            reveal.getPixel(rightEdge - 6, reveal.height - 3),
        )
        assertEquals(
            "icon pixel above the vertical middle must be the icon, not the background",
            tint,
            reveal.getPixel(rightEdge - IconCenterFromEdge, reveal.height / 3),
        )
        assertEquals(
            "icon pixel below the vertical middle must be the icon, not the background",
            tint,
            reveal.getPixel(rightEdge - IconCenterFromEdge, 2 * reveal.height / 3),
        )
    }

    /**
     * T19(**r3 最重要的一条**):左滑驻留后点在**让出来的那一条**上 → 那一格的 `onClick` 恰好
     * 一次,而正文自己的 `onClick` **零**次。
     *
     * 这一条杀的是 ⑦ §3.14:`Modifier.offset {}` 排在 `anchoredDraggable` 之后时,拖拽层的命中区
     * 停在未偏移的原位,满宽盖住让出来的那一条,现象是揭示格与正文**双双点不动**(编译、拖拽、
     * 回弹、绘制全都正常)。变异 = 把两行调个位置,原样复现那一双空。
     */
    @Test
    fun tappingTheRevealedStripAfterSettlingRunsTheCellAndNotTheBody() {
        compose.setContent { revealHost() }
        compose.waitForIdle()

        yieldContentLeftBy(60.dp)
        compose.waitUntil("the row must settle open") { reports.contains(ChatSwipeDirection.EndToStart) }
        compose.waitForIdle()

        compose.onNodeWithTag("reveal").performTouchInput {
            down(Offset(centerRight.x - 24f, centerRight.y))
            up()
        }
        compose.waitForIdle()
        assertEquals(listOf("end-0"), cellFires.toList())
        assertEquals(
            "the body must not receive the tap that lands on the revealed strip",
            emptyList<String>(),
            bodyEvents,
        )
    }

    /**
     * T20:一侧两个动作的**读序**(⑦ §17.2 的定义:`actions[0]` 离静置内容最近,`actions.last()`
     * 贴行边缘)。左右两侧各点两格,各恰好一次、不串台。
     *
     * 现网调用点每侧只有一个动作,所以这条是**双动作形状唯一的可测面**;它同时钉住
     * "右侧揭示用原序 + End、左侧揭示用反序 + Start"那条推导。
     */
    @Test
    fun twoCellsPerSideMapToTheirOwnOnClickOnBothSides() {
        perSide = 2
        compose.setContent { revealHost() }
        compose.waitForIdle()

        yieldContentLeftBy(60.dp)
        compose.waitUntil("right side must settle open") { reports.contains(ChatSwipeDirection.EndToStart) }
        compose.waitForIdle()
        // 贴右缘 24 = 第二格(边缘那格);再往里 48 = 第一格(离内容那格)。
        compose.onNodeWithTag("reveal").performTouchInput {
            down(Offset(centerRight.x - 24f, centerRight.y))
            up()
        }
        compose.onNodeWithTag("reveal").performTouchInput {
            down(Offset(centerRight.x - 72f, centerRight.y))
            up()
        }
        assertEquals(
            "edge cell is actions[1], content-side cell is actions[0]",
            listOf("end-1", "end-0"),
            cellFires.toList(),
        )

        closeReveal()
        cellFires.clear()

        yieldContentRightBy(60.dp)
        compose.waitUntil("left side must settle open") { reports.contains(ChatSwipeDirection.StartToEnd) }
        compose.waitForIdle()
        compose.onNodeWithTag("reveal").performTouchInput {
            down(Offset(centerLeft.x + 24f, centerLeft.y))
            up()
        }
        compose.onNodeWithTag("reveal").performTouchInput {
            down(Offset(centerLeft.x + 72f, centerLeft.y))
            up()
        }
        assertEquals(
            "mirrored: edge cell is actions[1], content-side cell is actions[0]",
            listOf("start-1", "start-0"),
            cellFires.toList(),
        )
    }

    /**
     * T21:揭示态下点**正文区**(shield 覆盖的那一片)→ 上报 `null`(收回),而正文自己的
     * `onClick` **零**次(D19/W12:点正文只收回,不进会话)。
     *
     * 这一条同时是 §3.15 那三问的第一问:shield 接住了点击,且没有把事件漏给正文。对照组是
     * [disabledRevealKeepsTheBodyClickable]——不画 shield 时同一位置的点击归正文。
     *
     * 序列里**两个** `null` 是这套契约的固有形状,不是重复上报:第一条是 shield 的**意图**(它只能
     * 经 `onRevealedChange` 说话),第二条是**拉**那条 Effect 走完 `animateTo` 之后 `settledValue`
     * 真的落回 `None` 的那一次(推流对每一条落位都报告,T24 的"落回 None 时报告 null"要它)。
     * 对 Screen 而言两条都是同一个幂等写回。
     */
    @Test
    fun tappingTheBodyWhileRevealedClosesInsteadOfOpeningTheConversation() {
        compose.setContent { revealHost() }
        compose.waitForIdle()

        yieldContentLeftBy(60.dp)
        compose.waitUntil("the row must settle open") { reports.contains(ChatSwipeDirection.EndToStart) }
        compose.waitForIdle()

        compose.onNodeWithTag("reveal").performTouchInput {
            down(center)
            up()
        }
        compose.waitForIdle()
        repeat(3) { compose.waitForIdle() }
        assertEquals(
            listOf<ChatSwipeDirection?>(ChatSwipeDirection.EndToStart, null, null),
            reports.toList(),
        )
        assertEquals("the body tap must be swallowed by the shield", emptyList<String>(), bodyEvents)
        assertEquals("and it must not execute an action either", emptyList<String>(), cellFires)
        // 收回之后行真的回到静置位:右缘又变回内容底色。
        assertEquals(ContentWhite.toInt(), sampleFromRight(2))
    }

    /**
     * T21b:揭示态下**长按**正文区 → 正文的 `onLongClick` **不**被调用。
     *
     * 这是 D19 那条尾巴的正脸记账:shield 只挂 `clickable`,所以开着的时候长按**没有接收者**,
     * 行操作浮层不弹(§3.15 末句、W12)。行为是"收回",不是"什么都不知道",所以序列与 T21 同形
     * (两条 `null`:shield 的意图 + 落回 `None` 的事实)。
     */
    @Test
    fun longPressWhileRevealedReachesNobodyButStillCloses() {
        compose.setContent { revealHost() }
        compose.waitForIdle()

        yieldContentLeftBy(60.dp)
        compose.waitUntil("the row must settle open") { reports.contains(ChatSwipeDirection.EndToStart) }
        compose.waitForIdle()

        compose.onNodeWithTag("reveal").performTouchInput { longClick() }
        compose.waitForIdle()
        repeat(3) { compose.waitForIdle() }
        assertTrue(
            "the body's long press must not fire while the shield is up, got $bodyEvents",
            bodyEvents.none { it == "body-long" },
        )
        assertEquals(
            "a long press still closes (it is a tap as far as the shield is concerned)",
            listOf<ChatSwipeDirection?>(ChatSwipeDirection.EndToStart, null, null),
            reports.toList(),
        )
    }

    /**
     * 揭示态下从正文那一片**反手往右**划:指针位移 = slop + [yield]。起点取左缘往里 40,整笔都落在
     * shield 自己的命中区里(右侧揭示时它让出去的正是右缘那一条)。
     */
    private fun reverseDragOverBody(yield: Dp) {
        compose.onNodeWithTag("reveal").performTouchInput {
            down(Offset(centerLeft.x + 40f, centerLeft.y))
            moveTo(
                position = Offset(centerLeft.x + 40f + touchSlopPx + yield.toPx(), centerLeft.y),
            )
            up()
        }
    }

    /**
     * T22:揭示态下从正文区**反手一划**——两个行程各测一次,因为"开着"意味着位移是从 `-revealLimit`
     * 起算的(§3.15 第 4 行 + §17.4 T22 的"换边"):
     *
     *  - **短程**(让出 60dp → 实时 offset 回到 -36)离静置位最近 → 落回 `None`,报告 `null`;
     *    这就是 §3.15 那条实测"反手一划能关回去"。
     *  - **长程**(让出 160dp → 实时 offset 到 +64)越过 `+threshold`(56)那道门 → **换边驻留**,
     *    报告 `StartToEnd` 恰好一次。从一侧换到另一侧要走的距离是 `revealLimit + threshold`,
     *    不是 `threshold`——这一条就是 §17.4 原文"过线"两个字在这里的真实含义。
     *
     * 这一整条是 shield 上那只 `anchoredDraggable` 的存在理由:开着的时候手势归 shield 持有。
     */
    @Test
    fun aReverseSwipeOverTheBodyClosesOnShortTravelAndSwitchesSidesOnLongTravel() {
        compose.setContent { revealHost() }
        compose.waitForIdle()

        yieldContentLeftBy(60.dp)
        compose.waitUntil("the row must settle open to the right side") {
            reports.contains(ChatSwipeDirection.EndToStart)
        }
        compose.waitForIdle()

        reverseDragOverBody(60.dp)
        compose.waitForIdle()
        repeat(3) { compose.waitForIdle() }
        assertEquals(
            "a short reverse travel falls back to rest and reports null",
            listOf<ChatSwipeDirection?>(ChatSwipeDirection.EndToStart, null),
            reports.toList(),
        )
        assertEquals(ContentWhite.toInt(), sampleFromRight(2))

        // 再开一次右侧,然后走够换边的行程。
        yieldContentLeftBy(60.dp)
        compose.waitUntil("the row must settle open again") {
            reports.count { it == ChatSwipeDirection.EndToStart } == 2
        }
        compose.waitForIdle()

        reverseDragOverBody(160.dp)
        compose.waitUntil("the long reverse travel must report the other side") {
            reports.contains(ChatSwipeDirection.StartToEnd)
        }
        compose.waitForIdle()
        assertEquals(
            "one reverse gesture switches sides and reports the new side exactly once",
            1,
            reports.count { it == ChatSwipeDirection.StartToEnd },
        )
        assertEquals(emptyList<String>(), cellFires)
        // 换边之后是**左侧**那一格在画着,右缘回到内容底色。
        assertEquals(StartCell0.toInt(), sampleFromLeft(2))
        assertEquals(ContentWhite.toInt(), sampleFromRight(2))
    }

    /**
     * T23:**驻留**的像素证据(W11 的正面锁)。过线停稳、`waitForIdle` 之后,右缘那一条仍是格底色,
     * 再往里 36 仍是图标 tint。
     *
     * 采样点用 `width-2` 与 `width-36`——`width-36` 是 backgroundPadding 24 + iconSize 半宽 12
     * 的图标中心列(`width-24` 落在图标外缘的那一侧,不稳)。两个值都要 `toArgb()` 式的 ARGB int,
     * `Color(0x…).value.toInt()` 打出来是 0(AGENTS.md Testing Quirks)。
     */
    @Test
    fun theRevealedStripStaysPaintedWhileTheRowIsAtRest() {
        compose.setContent { revealHost() }
        compose.waitForIdle()

        yieldContentLeftBy(60.dp)
        compose.waitUntil("the row must settle open") { reports.contains(ChatSwipeDirection.EndToStart) }
        compose.waitForIdle()
        repeat(3) { compose.waitForIdle() }

        assertEquals(
            "cell background must still be at the right edge while settled",
            EndCell0.toInt(),
            sampleFromRight(2),
        )
        assertEquals(
            "the icon must still be painted at its column while settled",
            IconTint.toInt(),
            sampleFromRight(IconCenterFromEdge),
        )
    }

    /**
     * T24:一次手势只报告一次;落回 `None` 时报告 `null`。
     *
     * 新变异 = 把推 Effect 上的 `distinctUntilChanged()` 删掉 → 同一方向会被报告两次(锚点吸附
     * 过程中 `settledValue` 的中间态会重发)。这里靠"手势之后多轮 idle,计数仍是一条"锁它。
     */
    @Test
    fun oneGestureIsReportedOnceAndClosingIsReportedAsNull() {
        compose.setContent { revealHost() }
        compose.waitForIdle()

        yieldContentLeftBy(60.dp)
        compose.waitUntil("the direction must be reported") {
            reports.contains(ChatSwipeDirection.EndToStart)
        }
        repeat(5) { compose.waitForIdle() }
        assertEquals(
            listOf<ChatSwipeDirection?>(ChatSwipeDirection.EndToStart),
            reports.toList(),
        )

        closeReveal()
        assertEquals(
            "falling back to rest must be reported as null",
            listOf<ChatSwipeDirection?>(ChatSwipeDirection.EndToStart, null),
            reports.toList(),
        )
    }

    /**
     * T25:**受控开合**(D17 的拉半边):没有任何手势,外部把 `revealed` 从 `null` 置成
     * `EndToStart` → 行**自己**滑开并驻留。
     *
     * 新变异 = 删掉拉那条 `LaunchedEffect(revealed, state)`,则外部怎么写都不动,这条立刻红。
     * 这也是"点删除之后 Screen 想主动收回"这条道的另一半(§17.5 的 `revealedRow = null`)。
     *
     * 这一条**不能**用 `waitUntil` 等:它是全表唯一没有手势参与的开合,而实测(⑦-r3)在这种等法下
     * 1000ms 超时——行确实开了(像素与节点都在),落位报告就是到不了。换成 `waitForIdle` 轮次之后
     * 报告与像素都到。给阈值门加不加例外读数一样(那道闩是空转的机器,已删),病因在等法本身。
     */
    @Test
    fun anExternalRevealedValueOpensTheRowByItself() {
        compose.setContent { revealHost() }
        compose.waitForIdle()
        compose.onNodeWithContentDescription("end-0").assertDoesNotExist()

        revealed.value = ChatSwipeDirection.EndToStart
        compose.waitForIdle()
        repeat(5) { compose.waitForIdle() }
        compose.onNodeWithContentDescription("end-0").assertExists()
        assertEquals(
            listOf<ChatSwipeDirection?>(ChatSwipeDirection.EndToStart),
            reports.toList(),
        )
        assertEquals(EndCell0.toInt(), sampleFromRight(2))
    }

    /**
     * T26:lambda 稳定性(旧 T12 迁移,形状不变)——重组后换了**新**的 `onRevealedChange` 与
     * **新**的一套 `actions`,再滑一次只报告给新的那套、点格只调新的 `onClick`。
     *
     * 若组件把 lambda 写进 `LaunchedEffect(…)`,`distinctUntilChanged` 的记忆会随重启丢掉;若没用
     * `rememberUpdatedState`,旧 lambda 会吞掉这一次(旧 onClick 同理被迟绑)。
     *
     * 两套 handler 都还要 `reportAsScreen`:它们是 Screen 的那半边权威,不写回则下一次手势之前行
     * 收不回去(见 [reportAsScreen] 的实测记账)。
     */
    @Test
    fun recomposedHandlerAndActionsAreTheOnesThatRun() {
        val staleReports = mutableStateListOf<ChatSwipeDirection?>()
        val freshReports = mutableStateListOf<ChatSwipeDirection?>()
        val staleFires = mutableStateListOf<String>()
        val freshFires = mutableStateListOf<String>()
        handler = {
            reportAsScreen(it)
            staleReports += it
        }
        cellSink = staleFires
        compose.setContent { revealHost() }
        compose.waitForIdle()

        compose.onNodeWithTag("reveal").performTouchInput { swipeLeft() }
        compose.waitUntil("the original handler must run first") {
            staleReports.contains(ChatSwipeDirection.EndToStart)
        }
        compose.waitForIdle()

        // 换一整套 lambda 并逼出一次重组(enabled 是 composable 读过的 state,切它即重组)。
        handler = {
            reportAsScreen(it)
            freshReports += it
        }
        cellSink = freshFires
        enabled.value = false
        enabled.value = true
        compose.waitForIdle()

        closeReveal()
        compose.onNodeWithTag("reveal").performTouchInput { swipeLeft() }
        compose.waitUntil("the recomposed handler must be the one that runs") {
            freshReports.contains(ChatSwipeDirection.EndToStart)
        }
        compose.waitForIdle()
        assertEquals(
            "the stale handler must not receive the second gesture",
            1,
            staleReports.count { it == ChatSwipeDirection.EndToStart },
        )

        // 命中必须按**坐标**打:`contentDescription` 挂在 `Icon` 上,而 Icon 是 `clickable` 那层的
        // 子节点,语义合并之后 `onNodeWithContentDescription("end-0")` 解析到的是**整只动作格**,它的
        // 中心是行的中点——那一片正被 shield 盖着,于是 `performClick()` 只收回、不执行
        // (实测 `freshFires` 为空)。手法照 T19:往让出来的那一条里、距右缘 24 打真实的 down/up。
        compose.onNodeWithTag("reveal").performTouchInput {
            down(Offset(centerRight.x - 24f, centerRight.y))
            up()
        }
        compose.waitForIdle()
        assertEquals(listOf("end-0"), freshFires.toList())
        assertEquals(
            "the stale action list must not be the one that executes",
            emptyList<String>(),
            staleFires,
        )
    }

    /**
     * T27(⑦ §18):**首次组合不上报**。`snapshotFlow` 一起手就发当前值,而 `None` 在 r3 之后是
     * 合法上报内容,于是每只**新**组合的行都会在组合那一帧推一个 `null`;同屏已经开着的那一行被
     * 这一下抹回静置位——现网现象是"滑开第二行两行一起关"和"列表一滚就关"。
     *
     * 只有空表这一半没有牙(把推流整条删掉同样得到空表),所以后半补一次过线手势证明通道是活的、
     * 记账从**第一次真实落位**才开始。变异 = 删 `drop(1)` → 前半立刻红。
     */
    @Test
    fun aFreshCompositionReportsNothingUntilTheRowActuallySettles() {
        compose.setContent { revealHost() }
        compose.waitForIdle()
        repeat(5) { compose.waitForIdle() }
        assertEquals(
            "the first frame is not a change, so it must not be reported",
            emptyList<ChatSwipeDirection?>(),
            reports.toList(),
        )

        yieldContentLeftBy(60.dp)
        compose.waitUntil("the push channel must still be live") {
            reports.contains(ChatSwipeDirection.EndToStart)
        }
        compose.waitForIdle()
        assertEquals(
            "and reporting starts at the first real settlement",
            listOf<ChatSwipeDirection?>(ChatSwipeDirection.EndToStart),
            reports.toList(),
        )
    }
}
