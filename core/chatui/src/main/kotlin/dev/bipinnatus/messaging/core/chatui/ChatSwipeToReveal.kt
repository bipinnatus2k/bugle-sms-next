package dev.bipinnatus.messaging.core.chatui

import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.AnchoredDraggableState
import androidx.compose.foundation.gestures.DraggableAnchors
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.anchoredDraggable
import androidx.compose.foundation.gestures.animateTo
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import dev.bipinnatus.messaging.core.designsystem.MessagingSwipe
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.launch

/** 一次滑动的方向:StartToEnd = 向右(+x),EndToStart = 向左(-x)。裸像素,不随 RTL 翻转(⑦ §3.4)。 */
enum class ChatSwipeDirection { StartToEnd, EndToStart }

/** 一侧的揭示外观。icon 由调用方传入,chatui 不 import 任何图标集(⑦ D5)。 */
@Immutable
data class ChatSwipeAction(
    val icon: ImageVector,
    val backgroundColor: Color,
    val contentDescription: String? = null,
)

private enum class RevealValue { StartToEnd, None, EndToStart }

/**
 * 会话行的 reveal-in-place 侧滑(规格 ⑦ §6):行内容最多让出 [revealLimit],背景动作层从
 * 让出的那一侧揭示,**永不整行划出屏**——这是本组件取代 m3 `SwipeToDismissBox`(行被划走、
 * 需要数据失效才能撤行)的核心理由(⑦ D2/D4)。
 *
 * 触发时机在**松手停稳**之后,且一次手势恰好一次回调(⑦ §6.4);拖拽途中背景就已经露出来
 * (⑦ §3.6-4 实测:`targetValue` 在手指未抬时已翻到该侧,而 `settledValue` 仍是 `None`)。
 * 手势起点到行真的开始让位之间还有一段 `ViewConfiguration.touchSlop`(⑦-b 实测 16.0,本测试环境
 * density = 1.0),它**不计入**让出量,所以"让出 threshold"的手势实际要把指针拖过 slop + threshold。
 *
 * @param startToEndAction 向右(+x)滑出的一侧外观,即行左侧的动作。必填:让调用点显式表态
 *   两侧各是什么(⑦ D6 的偏好真值表靠这个)。
 * @param endToStartAction 向左(-x)滑出的一侧外观,即行右侧的动作。
 * @param revealLimit 锚点离静置位的距离 = 行最多让出的距离。**无默认值**,调用点必须传
 *   `MessagingSwipe.revealLimit`(⑦ P1/D3)。
 * @param threshold 触发阈值 = **行至少要让出的距离**。同样**无默认值**,调用点传
 *   `MessagingSwipe.threshold`;让出不足它的拖拽在落位前就被 `confirmValueChange` 否决,行直接
 *   回弹、不回调(实测原因见下方注释)。
 * @param onTriggered 停稳后回调一次。用 `rememberUpdatedState` 取最新值,所以**不**作为
 *   内部 `LaunchedEffect` 的 key(⑦ §6.4 lambda 稳定性)。
 * @param enabled false 时手势被 `anchoredDraggable` 挡掉(多选态用它停侧滑),触发收集器照跑,
 *   因为那时 `settledValue` 根本不会离开 `None`。
 * @param content 被拖走的那一层,通常是 [ChatListRow]。
 */
@Composable
fun ChatSwipeToReveal(
    startToEndAction: ChatSwipeAction,
    endToStartAction: ChatSwipeAction,
    revealLimit: Dp,
    threshold: Dp,
    onTriggered: (ChatSwipeDirection) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    content: @Composable () -> Unit,
) {
    val density = LocalDensity.current
    val limitPx = with(density) { revealLimit.toPx() }
    val thresholdPx = with(density) { threshold.toPx() }
    // ⑦-b 实测(foundation 1.12.1):抬手后的落位**只看"离哪个锚点近"**,边界恒等于
    // revealLimit/2——把 threshold 令牌从 56dp 改成 20dp,触发边界一动不动(48dp),而
    // `positionalThreshold` 两头都是死的:4 形参构造器不接受它(编译器原文
    // `No parameter with name 'positionalThreshold' found.`),接受它的 6 形参工厂整只
    // @Deprecated、按其提示再传给 `AnchoredDraggableDefaults.flingBehavior(..)`,边界仍是
    // 48dp(逐档探针数据见 ⑦ §3.10)。唯一能改这条规则的公开入口是 `confirmValueChange`(同样
    // @Deprecated,"without replacement",官方替代是动态锚点),它在落位前读到的是
    // **手势瞬间的实时位移**,所以阈值判定写在这里。副作用要记账:它只能让"过半即吸附"变**严**,
    // 不能让边界低到 revealLimit/2 以下——⑦ §7 的 `threshold >= revealLimit / 2` 不变式就是这条的保险。
    // 锚点与阈值都是从**首帧**的 px 快照里长出来的,所以两个量必须是 remember 的 key:
    // 否则 density 变了(显示大小/字体缩放/换屏)而 key 缺席,行会按旧 px 落位。
    val state = remember(limitPx, thresholdPx) {
        lateinit var self: AnchoredDraggableState<RevealValue>
        val initialState = AnchoredDraggableState(
            initialValue = RevealValue.None,
            anchors = DraggableAnchors {
                RevealValue.StartToEnd at limitPx
                RevealValue.None at 0f
                RevealValue.EndToStart at -limitPx
            },
            confirmValueChange = { next ->
                next == RevealValue.None || abs(self.requireOffset()) >= thresholdPx
            },
        )
        self = initialState
        initialState
    }

    val latestOnTriggered by rememberUpdatedState(onTriggered)
    val settleScope = rememberCoroutineScope()
    LaunchedEffect(state) {
        snapshotFlow { state.settledValue }
            .distinctUntilChanged()
            .filter { it != RevealValue.None }
            .collect { value ->
                latestOnTriggered(value.toChatSwipeDirection())
                // 回弹必须开在子 launch:直接 suspend 在 collect 里,下一次拖拽抢同一把 mutex
                // 时把收集器一起取消,现象 = "第二下不触发"(⑦ §3.6-3)。
                settleScope.launch { state.animateTo(RevealValue.None, spring()) }
            }
    }

    val action = when (state.targetValue) {
        RevealValue.StartToEnd -> startToEndAction
        RevealValue.EndToStart -> endToStartAction
        RevealValue.None -> null
    }
    Box(modifier = modifier.fillMaxWidth()) {
        if (action != null) {
            val revealedRight = state.targetValue == RevealValue.EndToStart
            val color = if (action.backgroundColor == Color.Unspecified) {
                MaterialTheme.colorScheme.secondaryContainer
            } else {
                action.backgroundColor
            }
            Box(
                modifier = Modifier
                    // 只能是 matchParentSize(BoxScope 的成员扩展,不 import):揭示层的尺寸要
                    // **跟着内容那一层走**。写成 `fillMaxSize()` 两处都不对,实测值见
                    // ⑦ §3.12:在 `LazyColumn` 的行里揭示层只剩 24dp(图标自己的尺寸),
                    // 行中点采到的是内容底色 —— 就是"没铺满 + 图标不居中"那条 bug;
                    // 在有限高的容器里又反过来把节点顶到父高(测试根节点下 48dp 行变 470px)。
                    .matchParentSize()
                    .background(color)
                    .padding(horizontal = MessagingSwipe.backgroundPadding),
                contentAlignment = if (revealedRight) Alignment.CenterEnd else Alignment.CenterStart,
            ) {
                Icon(
                    imageVector = action.icon,
                    contentDescription = action.contentDescription,
                    modifier = Modifier.size(MessagingSwipe.iconSize),
                )
            }
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .anchoredDraggable(
                    state = state,
                    orientation = Orientation.Horizontal,
                    reverseDirection = false,
                    enabled = enabled,
                )
                // 顺序照 ⑦ §15.2 实测:anchoredDraggable 在前、offset 在后。
                .offset { IntOffset(state.requireOffset().roundToInt(), 0) },
        ) {
            content()
        }
    }
}

/** 收集器已 `filter` 掉 `None`,所以这里只需分两路(⑦ §6.4)。 */
private fun RevealValue.toChatSwipeDirection(): ChatSwipeDirection =
    if (this == RevealValue.StartToEnd) ChatSwipeDirection.StartToEnd else ChatSwipeDirection.EndToStart
