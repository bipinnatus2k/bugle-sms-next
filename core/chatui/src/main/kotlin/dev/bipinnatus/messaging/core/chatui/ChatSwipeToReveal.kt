package dev.bipinnatus.messaging.core.chatui

import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.AnchoredDraggableState
import androidx.compose.foundation.gestures.DraggableAnchors
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.anchoredDraggable
import androidx.compose.foundation.gestures.animateTo
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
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
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlin.math.abs
import kotlin.math.roundToInt

/** 一次滑动的方向:StartToEnd = 向右(+x),EndToStart = 向左(-x)。裸像素,不随 RTL 翻转(⑦ §3.4)。 */
enum class ChatSwipeDirection { StartToEnd, EndToStart }

/**
 * 一侧的一个动作:外观 + **它自己的**点击回调(⑦-r3 D16)。
 *
 * `onClick` 是必填,且刻意排在 `backgroundColor` **之前**(⑦ §17.2):旧契约
 * `ChatSwipeAction(icon, color)` 那种位置实参在改动后当场编译不过,而不是把颜色静默塞给回调。
 */
@Immutable
data class ChatSwipeAction(
    val icon: ImageVector,
    val onClick: () -> Unit,
    val backgroundColor: Color,
    val contentDescription: String? = null,
)

private enum class RevealValue { StartToEnd, None, EndToStart }

/**
 * 会话行的 reveal-in-place 侧滑,契约 = 规格 ⑦ §17(取代 §6.1/§6.2/§6.4)。
 *
 * **驻留**是这只组件存在的理由:行滑到揭示位就停在那里,动作挂在动作格自己的 `onClick` 上,
 * 松手不执行任何东西(D16;这是 ⑦-r3 对旧契约的更正,旧写法"停稳即回调 + 自动回弹"复现不了
 * 用户要的滑动样式,归因见 §17.1)。收回只有四条路:点动作格(动作自己的 `onClick` 里办,§17.5)、
 * 点正文(shield 层 → `onRevealedChange(null)`,D19)、反手一划(§3.15),或调用方换/清它的
 * `revealed`(D17)。
 *
 * 手势起点到行真的让位之间有一段 `ViewConfiguration.touchSlop`(⑦-b 实测 16.0,本测试环境
 * density = 1.0),它**不计入**让出量,所以"让出 threshold"的手势实际要把指针拖过 slop + threshold。
 *
 * @param startToEndActions 向右(+x)滑出的一侧,即行**左侧**的动作,`actions[0]` 离静置内容最近
 *   (读序是规格定义,⑦ §17.2)。不变式 `1 <= size <= 2`(D18):代码不写 `require`、不写 0 的
 *   分支——空表就是那一格都不画,那是调用点的 bug,不是组件要兜的场景。
 * @param endToStartActions 向左(-x)滑出的一侧,即行**右侧**的动作。
 * @param revealLimit 锚点离静置位的距离 = 行最多让出的距离。**无默认值**,调用点必须传
 *   `MessagingSwipe.revealLimit`(⑦ P1/D3)。
 * @param threshold 触发阈值 = **行至少要让出的距离**。同样**无默认值**,调用点传
 *   `MessagingSwipe.threshold`;让出不足它的拖拽在落位前就被 `confirmValueChange` 否决,行直接
 *   回弹、不报告方向(实测原因见下面那只 state 的注释)。
 * @param revealed **外部权威**的揭示态(⑦-r3 D17):`null` = 静置。组件不持这个真相,所以这两个
 *   形参都没有默认值——给默认值等于留一条"组件自己持真相"的后路。
 * @param onRevealedChange 每次**落位**上报一次(带 `distinctUntilChanged`)。**首帧不上报**:
 *   `snapshotFlow` 一起手就发当前值,而那不是变化——两行探针实测,列表一滚新行就把当前开着的行
 *   抹回静置位(⑦ §18)。其余每次变化都报,包括收回的 `null`(§17.3)。
 *   用 `rememberUpdatedState` 取最新值,所以**不**作为 `LaunchedEffect` 的 key(⑦ §6.4)。
 *   调用方要把收到的值**写回** [revealed]:那两半是一个闭环,不写回则"点正文收回"只改报告、
 *   行永远停在开着的位子上(⑦-r3 实测的正是这个缺口);写回时 `null` 还要**按行 id 过滤**,
 *   否则被挤回静置位的那一行会把刚开的下一行一起抹掉(同为 §18 那条探针的读数)。
 * @param enabled false 时手势被 `anchoredDraggable` 挡掉(多选态用它停侧滑),两条 Effect 照跑,
 *   因为那时 `settledValue` 根本不会离开 `None`。
 * @param content 被拖走的那一层,通常是 [ChatListRow]。
 */
@Composable
fun ChatSwipeToReveal(
    startToEndActions: List<ChatSwipeAction>,
    endToStartActions: List<ChatSwipeAction>,
    revealLimit: Dp,
    threshold: Dp,
    revealed: ChatSwipeDirection?,
    onRevealedChange: (ChatSwipeDirection?) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    content: @Composable () -> Unit,
) {
    val density = LocalDensity.current
    val limitPx = with(density) { revealLimit.toPx() }
    val thresholdPx = with(density) { threshold.toPx() }
    // ⑦-b 实测(foundation 1.12.1):抬手后的落位**只看"离哪个锚点近"**,边界恒等于
    // revealLimit/2——把 threshold 令牌从 56dp 改成 20dp,触发边界一动不动(48dp)。
    // `positionalThreshold` 在这条路上是死的:公开的构造器没有这个形参(编译器原文
    // `No parameter with name 'positionalThreshold' found.`),而接受它的那只工厂整只
    // @Deprecated、按其提示再传给 `AnchoredDraggableDefaults.flingBehavior(..)`,边界仍是
    // 48dp(逐档探针数据见 ⑦ §3.10)。唯一能改这条规则的公开入口是 `confirmValueChange`(同样
    // @Deprecated,"without replacement",官方替代是动态锚点),它在落位前读到的是
    // **手势瞬间的实时位移**,所以阈值判定写在这里。副作用要记账:它只能让"过半即吸附"变**严**,
    // 不能让边界低到 revealLimit/2 以下——⑦ §7 的 `threshold >= revealLimit / 2` 不变式就是这条的保险。
    // 这道门**不需要**为程序驱动的开关(拉那条 Effect)开例外:库把 `confirmValueChange` 问在两处
    // (拖/动画途中每次越过两锚点中点一次、动画收敛后落位前一次),途中那次被 48 < 56 否决只压住
    // `currentValue`,而收敛后那次读到的实时 offset 已经是锚点值,所以受控开合照样过门
    // (⑦-r3 实测:为它加一道门闩与不加,T25 的读数一模一样,那道闩是空转的机器)。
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

    // **推**:落位即上报,由外部决定要不要收回(D17)。旧契约在这里 `filter { it != None }` 再
    // 回弹(§6.4),⑦-r3 两条都删了:驻留期间 `None` 本身就是需要让调用方知道的事实。
    // `drop(1)` 丢掉的是**订阅那一帧的读数**,不是变化:`snapshotFlow` 一起手就发当前值,于是每只
    // 行在首次组合都推一个 `null` —— 两行探针实测(⑦ §18),列表一滚,新进视口的那一行就把
    // 当前开着的那一行抹回静置位。首帧不是变化,所以不发。
    val latestOnRevealedChange by rememberUpdatedState(onRevealedChange)
    LaunchedEffect(state) {
        snapshotFlow { state.settledValue }
            .drop(1)
            .distinctUntilChanged()
            .collect { latestOnRevealedChange(it.toChatSwipeDirectionOrNull()) }
    }

    // **拉**:外部的 `revealed` 变了就把行开过去/收回来(D17 的另一半,T25 锁它)。
    // 与上一条不冲突:这条只动 state,那条只读 state,读回来的还是同一个 settledValue 流。
    LaunchedEffect(revealed, state) {
        val target = when (revealed) {
            ChatSwipeDirection.StartToEnd -> RevealValue.StartToEnd
            ChatSwipeDirection.EndToStart -> RevealValue.EndToStart
            null -> RevealValue.None
        }
        if (state.settledValue != target) state.animateTo(target, spring())
    }

    val openSide = state.settledValue
    // 拖拽途中就露出背景(⑦ §3.6-4 实测:`targetValue` 在手指未抬时已翻到该侧,`settledValue`
    // 仍是 `None`),所以判据是 targetValue;shield 反过来只看**停稳**的那一侧。
    val actions = when (state.targetValue) {
        RevealValue.StartToEnd -> startToEndActions
        RevealValue.EndToStart -> endToStartActions
        RevealValue.None -> emptyList()
    }
    Box(modifier = modifier.fillMaxWidth()) {
        if (actions.isNotEmpty()) {
            val revealedRight = state.targetValue == RevealValue.EndToStart
            if (actions.size == 1) {
                // 一侧只有一个动作:**维持单动作今天的形状**(⑦-r3 D20):底色铺满整条,图标距行缘
                // backgroundPadding。两格形状只在真的给了两个动作时才出现,所以 actionCell 不参与
                // 这一支的几何。
                val action = actions[0]
                Box(
                    modifier = Modifier
                        // 只能是 matchParentSize(BoxScope 的成员扩展,不 import):揭示层的尺寸要
                        // **跟着内容那一层走**。写成 `fillMaxSize()` 两处都不对,实测值见
                        // ⑦ §3.12:在 `LazyColumn` 的行里揭示层只剩 24dp(图标自己的尺寸),
                        // 行中点靠右缘读到内容白 —— 就是"没铺满 + 图标不居中"那条 bug;
                        // 在有限高的容器里又反过来把节点顶到父高(测试根节点下 48dp 行变 470px)。
                        .matchParentSize()
                        .background(revealColor(action.backgroundColor))
                        .padding(horizontal = MessagingSwipe.backgroundPadding)
                        .clickable(onClick = action.onClick),
                    contentAlignment = if (revealedRight) Alignment.CenterEnd else Alignment.CenterStart,
                ) {
                    Icon(
                        imageVector = action.icon,
                        contentDescription = action.contentDescription,
                        modifier = Modifier.size(MessagingSwipe.iconSize),
                    )
                }
            } else {
                // 一侧两个动作(D18/§17.2 读序):`actions[0]` 离静置内容最近,`actions.last()`
                // 贴行边缘。右侧揭示按原序贴到 End,左侧揭示按反序贴到 Start——两侧都是"从内容
                // 往边缘数"。两格宽 = 2 × actionCell = revealLimit(§17.6 的等式,T9 钉死),
                // 所以正好铺满让出来的那一条,不留 leftover。
                Row(
                    modifier = Modifier.matchParentSize(),
                    horizontalArrangement = if (revealedRight) Arrangement.End else Arrangement.Start,
                ) {
                    val drawOrder = if (revealedRight) actions else actions.reversed()
                    drawOrder.forEach { action ->
                        Box(
                            modifier = Modifier
                                .width(MessagingSwipe.actionCell)
                                .fillMaxHeight()
                                .background(revealColor(action.backgroundColor))
                                .clickable(onClick = action.onClick),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = action.icon,
                                contentDescription = action.contentDescription,
                                modifier = Modifier.size(MessagingSwipe.iconSize),
                            )
                        }
                    }
                }
            }
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                // D22:**offset 必须排在 anchoredDraggable 之前**。`offset` 只挪绘制与子节点,
                // 本节点的命中区仍是未偏移的那一片;反过来写(`….anchoredDraggable(…).offset {…}`)
                // 拖拽层就满宽停在原位,把让出来的那一条的 down 全吃掉,揭示格与正文的 onClick
                // **双双点不动**(⑦ §3.14 第 1 轮的实测,行为锁是 T19)。
                .offset { IntOffset(state.requireOffset().roundToInt(), 0) }
                .anchoredDraggable(
                    state = state,
                    orientation = Orientation.Horizontal,
                    reverseDirection = false,
                    enabled = enabled,
                ),
        ) {
            content()
        }
        // **shield 层**:只在停稳开着时存在,画在最上,吞掉正文的点击并把它换成"收回"(D19)。
        // 扣掉的必须是**开着的那一侧**,否则揭示格自己就先被盖住了(§3.15 第四轮实测:正文点击
        // 被吞、揭示格仍可达、反手一划仍能关)。它与正文是 Box 的**兄弟**且命中区不相交,所以
        // AGENTS.md 常见坑 9("别在可点的行上叠第二层指针输入")在这一形状下不适用(§17.3 I-1)。
        // 尾巴:这一层只挂 `clickable`,所以揭示态下**长按没有接收者**,浮层不弹(T21b 钉住)。
        if (openSide != RevealValue.None) {
            val excluded = when (openSide) {
                RevealValue.StartToEnd -> Modifier.padding(start = revealLimit)
                else -> Modifier.padding(end = revealLimit)
            }
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .then(excluded)
                    .anchoredDraggable(
                        state = state,
                        orientation = Orientation.Horizontal,
                        reverseDirection = false,
                        enabled = enabled,
                    )
                    .clickable(onClick = { latestOnRevealedChange(null) }),
            )
        }
    }
}

/** `Color.Unspecified` 落到 secondaryContainer,和 ⑦ §6.2 交付的形状一致(调用点没表态时用主题色)。 */
@Composable
private fun revealColor(color: Color): Color =
    if (color == Color.Unspecified) MaterialTheme.colorScheme.secondaryContainer else color

/** 报告用:`None` 现在也是合法上报内容(收回),所以三路各一个值(⑦ §17.3)。 */
private fun RevealValue.toChatSwipeDirectionOrNull(): ChatSwipeDirection? = when (this) {
    RevealValue.StartToEnd -> ChatSwipeDirection.StartToEnd
    RevealValue.EndToStart -> ChatSwipeDirection.EndToStart
    RevealValue.None -> null
}
