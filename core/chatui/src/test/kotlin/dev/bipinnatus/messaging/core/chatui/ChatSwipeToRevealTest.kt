package dev.bipinnatus.messaging.core.chatui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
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
 * `ChatSwipeToReveal` 的规格 ⑦ §10.2 测试(T6–T12)。
 *
 * 手势一律打在**满宽节点**上:⑦ §3.6-2 实测 `swipeLeft()` / `swipeRight()` 的位移由目标
 * 节点宽度决定(约 80%),打在半宽节点上会整体过不了阈值,现象与"手势没接上"无法区分。
 *
 * 图标一律现造空的 [ImageVector](⑦ D5:chatui 不 import 任何图标集,测试面同样不例外);
 * 揭示侧靠 `ChatSwipeAction.contentDescription` 命中,不新增 tag(⑦ §6.2 未给 tag 契约)。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ChatSwipeToRevealTest {

    @get:Rule
    val compose = createComposeRule()

    private val fired = mutableStateListOf<ChatSwipeDirection>()

    private val enabled = mutableStateOf(true)

    /** 每次重组都换一个**新** lambda:⑦ §6.4 的 `rememberUpdatedState` 才有东西可锁。 */
    private var handler: (ChatSwipeDirection) -> Unit = { fired += it }

    /** 从 composition 读到的平台 `ViewConfiguration.touchSlop`(见 [yieldContentLeftBy])。 */
    private var touchSlopPx = 0f

    @Composable
    private fun revealHost() {
        touchSlopPx = LocalViewConfiguration.current.touchSlop
        ChatSwipeToReveal(
            startToEndAction = ChatSwipeAction(
                icon = blankIcon(),
                backgroundColor = Color(0xFF112233),
                contentDescription = "start-side",
            ),
            endToStartAction = ChatSwipeAction(
                icon = blankIcon(),
                backgroundColor = Color(0xFF332211),
                contentDescription = "end-side",
            ),
            revealLimit = MessagingSwipe.revealLimit,
            threshold = MessagingSwipe.threshold,
            enabled = enabled.value,
            onTriggered = handler,
            modifier = Modifier.fillMaxWidth().testTag("reveal"),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp) // 测试替身的行高,不是交付几何(P1 只管 main 源集)
                    .background(Color(0xFFFFFFFF))
                    .testTag("content"),
            )
        }
    }

    private fun blankIcon(): ImageVector = ImageVector.Builder(
        name = "blank",
        defaultWidth = MessagingSwipe.iconSize,
        defaultHeight = MessagingSwipe.iconSize,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).build()

    /**
     * T9:揭示几何的自洽不变式(⑦ §7 `revealLimit` 那条 provenance 里写死的两条 + ⑦-b 实测
     * 补的第三条下界)。
     *
     * `revealLimit > threshold` 才有"过线即吸附到锚点"的余量;
     * `revealLimit >= backgroundPadding + iconSize` 保证行让出的距离装得下揭示出的图标;
     * `threshold >= revealLimit / 2` 是 ⑦-b 实测补的下界:foundation 1.12.1 抬手后**只按"离哪个
     * 锚点近"落位**,组件的 `confirmValueChange` 只能把这个过半边界往严的方向收,往松的方向是静默
     * 失效(探针:threshold 令牌改成 20dp,触发边界一动不动,仍停在 48dp)。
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
    }

    /**
     * T6:右滑过线 → `onTriggered` 收到 `StartToEnd` **恰好 1 次**(⑦ §3.6-3 的形状)。
     *
     * "恰好"两半都要:先 `waitUntil` 等到第 1 次(证明会发),再 `waitForIdle` 之后仍只有
     * 1 次(证明 `distinctUntilChanged` 没让它发第二下,回弹也不重发)。
     */
    @Test
    fun swipeToStartTriggersStartToEndExactlyOnce() {
        compose.setContent { revealHost() }
        compose.waitForIdle()

        compose.onNodeWithTag("reveal").performTouchInput { swipeRight() }

        compose.waitUntil("right swipe must fire StartToEnd") { fired.size == 1 }
        compose.waitForIdle()
        assertEquals(listOf(ChatSwipeDirection.StartToEnd), fired)
    }

    /**
     * T7:连续两次左滑**各**触发 1 次,第二次之后仍回弹到静置位(⑦ §3.6-3)。
     *
     * 这条锁的是"回弹开在子 `launch` 里"那一条(⑦ §6.4):把 `animateTo` 直接 suspend 在
     * `collect` 中,下一次拖拽抢同一把 mutex 会把收集器一起取消,现象正是"第二下不触发"。
     * 回弹的可观测面有两处:内容层归零,以及揭示层在 `None` 时**什么都不画**(⑦ §6.2)。
     */
    @Test
    fun twoLeftSwipesEachFireOnceAndSpringBack() {
        compose.setContent { revealHost() }
        compose.waitForIdle()

        compose.onNodeWithTag("reveal").performTouchInput { swipeLeft() }
        compose.waitUntil("first left swipe must fire") { fired.size == 1 }
        compose.waitForIdle()
        assertEquals(listOf(ChatSwipeDirection.EndToStart), fired)

        compose.onNodeWithTag("reveal").performTouchInput { swipeLeft() }
        compose.waitUntil("second left swipe must fire") { fired.size == 2 }
        compose.waitForIdle()
        assertEquals(
            listOf(ChatSwipeDirection.EndToStart, ChatSwipeDirection.EndToStart),
            fired,
        )

        // 回弹的可观测面:揭示层在 `None` 时什么都不画(⑦ §6.2),所以行右缘仍是内容底色。
        // (⑦ §10.2 原文的 `offset ≈ 0` 需要读 `settledValue`,而状态是组件内部的 file-private;
        //  ui-test 1.12.1 又实测没有 `getBoundsInRoot` / `positionInRoot` 可取——像素是这一面
        //  唯一读得到的几何证据,手法同 ChatListRowTest 的 T13。)
        compose.onNodeWithContentDescription("end-side").assertDoesNotExist()
        assertEquals(
            "content layer must spring back to rest: right edge is content, not the revealed action",
            0xFFFFFFFF.toInt(),
            sampleRevealRightEdge(),
        )
    }

    /** 取 `reveal` 节点右缘、垂直居中那一个像素(② 之后的像素断言手法)。 */
    private fun sampleRevealRightEdge(): Int {
        val bitmap = compose.onNodeWithTag("reveal").captureToImage().asAndroidBitmap()
        return bitmap.getPixel(bitmap.width - 2, bitmap.height / 2)
    }

    /**
     * T8:阈值行为门 —— 行让出 55dp **不**触发、让出 57dp 触发(⑦ §10.2;这条把 ① 的 R12 从
     * "m3 默认也是 56dp" 变成**本仓可证**的事实)。
     *
     * 距离必须自己控:`down(center)` + `moveTo(...)` + `up()`。**不能**用 `swipeLeft()`:它的
     * 位移由节点宽度决定,与 dp 阈值无关(⑦ §15.3)。指针位移还要**加一段 slop**——⑦-b 实测
     * 起手到行真的让位之间被吃掉了 16.0(本环境 density = 1.0,px 与 dp 同值)且不计入让出量,
     * 所以触发边界实测在指针位移 72dp = slop 16 + 阈值 56(逐档探针数据记在 ⑦ §3.10)。
     */
    @Test
    fun dragShorterThanThresholdDoesNotFireAndLongerDoes() {
        compose.setContent { revealHost() }
        compose.waitForIdle()

        yieldContentLeftBy(55.dp)
        compose.waitForIdle()
        assertEquals(
            "55dp is inside the 56dp threshold, must not fire",
            emptyList<ChatSwipeDirection>(),
            fired,
        )

        yieldContentLeftBy(57.dp)
        compose.waitUntil("57dp crosses the threshold and must fire once") { fired.size == 1 }
        compose.waitForIdle()
        assertEquals(listOf(ChatSwipeDirection.EndToStart), fired)
    }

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

    /**
     * T10:`enabled = false` 时左滑 → 一次都不触发(⑦ §10.2;多选态要停侧滑)。
     *
     * 手势被 `anchoredDraggable(enabled = false)` 挡掉,`settledValue` 根本不会离开 `None`,
     * 所以收集器不需要额外的开关分支(⑦ §6.2 的注)。
     */
    @Test
    fun disabledSwipesDoNotFire() {
        enabled.value = false
        compose.setContent { revealHost() }
        compose.waitForIdle()

        compose.onNodeWithTag("reveal").performTouchInput { swipeLeft() }
        compose.waitForIdle()
        repeat(5) { compose.waitForIdle() }
        assertEquals(
            "an enabled=false reveal must not fire",
            emptyList<ChatSwipeDirection>(),
            fired,
        )
        // 行也根本没让位:揭示层在 `None` 时什么都不画(⑦ §6.2)。
        compose.onNodeWithContentDescription("end-side").assertDoesNotExist()
    }

    /**
     * T11:**拖拽途中**(按住未抬)的三件事 —— 该侧动作节点已存在、对侧不存在、回调尚未发生
     * (⑦ §3.6-4 实测过的形状:揭示是"途中"露出,触发是"停稳"之后)。
     *
     * 中途抬指会把这条变成 T6/T7 的形状,所以这里 `down` + `moveTo` 之后**不写 `up()`**;
     * 让出量取 80dp,既过阈值也远不到 revealLimit,断言落在"还在拖"的那一刻。
     */
    @Test
    fun revealedActionIsPaintedMidDragWhileCallbackHasNotFired() {
        compose.setContent { revealHost() }
        compose.waitForIdle()

        compose.onNodeWithTag("reveal").performTouchInput {
            down(center)
            moveTo(position = Offset(center.x - (touchSlopPx + 80.dp.toPx()), center.y))
            // 到这里手指还按住:performTouchInput 返回时注入的指针不会抬。
        }

        compose.onNodeWithContentDescription("end-side").assertExists()
        compose.onNodeWithContentDescription("start-side").assertDoesNotExist()
        assertEquals(
            "mid-drag must not have fired the callback yet",
            emptyList<ChatSwipeDirection>(),
            fired,
        )
    }

    /**
     * T12:lambda 稳定性 —— 重组后换了**新**的 `onTriggered`,再滑一次,只有新 lambda 收到那
     * 一次(⑦ §6.4;锁 `rememberUpdatedState`,也锁"回调不作为 LaunchedEffect 的 key"这条)。
     *
     * 若组件把 `onTriggered` 写进 `LaunchedEffect(onTriggered)` 的 key,换 lambda 会**重启收集器**
     * (`settledValue` 的 distinct 记忆丢失),现象是回弹前后重复触发;若根本没用
     * `rememberUpdatedState`,旧 lambda 会吞掉这一次。
     */
    @Test
    fun recombinedCallbackReceivesTheSwipeAndTheStaleOneIsNotCalled() {
        val stale = mutableStateListOf<ChatSwipeDirection>()
        val fresh = mutableStateListOf<ChatSwipeDirection>()
        handler = { stale += it }
        compose.setContent { revealHost() }
        compose.waitForIdle()

        // 换 lambda 并逼出一次重组(enabled 是 composable 读过的 state,切换它即重组)。
        handler = { fresh += it }
        enabled.value = false
        enabled.value = true
        compose.waitForIdle()

        compose.onNodeWithTag("reveal").performTouchInput { swipeLeft() }
        compose.waitUntil("the recomposed callback must be the one that runs") { fresh.size == 1 }
        compose.waitForIdle()
        assertEquals(
            "the stale lambda must never be called",
            emptyList<ChatSwipeDirection>(),
            stale,
        )
        assertEquals(listOf(ChatSwipeDirection.EndToStart), fresh)
    }
}
