package dev.bipinnatus.messaging.core.chatui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.EaseOutCubic
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.util.lerp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import dev.bipinnatus.messaging.core.designsystem.MessagingOverlay
import dev.bipinnatus.messaging.core.designsystem.MessagingShapes
import dev.bipinnatus.messaging.core.designsystem.MessagingSpacing
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/** 浮层自发布的测试锚(③草案 §4.5:卡层像素脸、点外面、预览几何脸)。 */
object ChatBubbleActionOverlayTags {
    /** 全窗面(压暗层 = 「外」)。点外关闭用绝对坐标打它的边缘(PT-R1 手法迁窗)。 */
    const val surface: String = "chat_bubble_action_overlay_surface"

    /** 消息预览框(视口;正文叶子在 unmerged 树)。 */
    const val preview: String = "chat_bubble_action_overlay_preview"

    /** 动作卡层(像素脸的采样容器;文本叶子中心是字形色,采样避开)。 */
    const val card: String = "chat_bubble_action_overlay_card"
}

/**
 * R5 锚定摆放的纵向目标(px,2026-10-26 真机反馈修订,③草案 §11):预览顶 = 快照顶,
 * 窗内 clamp——上不过 [marginPx],下保证「预览 + 间距 + 动作卡」整栈在窗底 margin 之上
 * (底越界 = 整体上移)。[anchorTop] 为 null(调用点没带快照)时回退**垂直居中**
 * (③草案 §4.1 被推翻前的语义,仅作降级路径保留)。`internal` 纯函数:几何与 clamp
 * 规则有脱离 Compose 的单测脸。
 */
internal fun anchoredOverlayOffsetY(
    anchorTop: Float?,
    windowHeightPx: Int,
    stackHeightPx: Int,
    marginPx: Int,
): Int {
    val maxY = (windowHeightPx - marginPx - stackHeightPx).coerceAtLeast(marginPx)
    return if (anchorTop != null && windowHeightPx > 0) {
        anchorTop.roundToInt().coerceIn(marginPx, maxY)
    } else {
        ((windowHeightPx - stackHeightPx) / 2).coerceAtLeast(marginPx)
    }
}

/**
 * 浮层里的一条动作。label / [stateDescription] 由调用点从资源串取:chatui 不持有任何
 * 字符串资源(I-6);图标由调用点交 [ImageVector](D20,本模块不引用任何具名图标)。
 * [destructive] 驱动错误强调色(文本+图标同色,③草案 §4.3);朗读里的破坏性提示 =
 * [stateDescription](③草案 §4.4);禁用项走禁用内容色 + 不可点。
 */
@Immutable
data class ChatBubbleAction(
    val label: String,
    val onClick: () -> Unit,
    val icon: ImageVector? = null,
    val destructive: Boolean = false,
    val stateDescription: String? = null,
    val enabled: Boolean = true,
)

/** 浮层相位机(③草案 §4.2/§5.2)。Closed ⇄ (expanded 驱动) Entering → Open → Exiting → Closed。 */
private enum class OverlayPhase {
    Closed,
    Entering,
    Open,
    Exiting,
}

/**
 * 长按气泡后的操作浮层(③草案 §4):**全屏覆盖窗**——全屏 Dialog + 组合层压暗
 * ([MessagingOverlay.dimAlpha])+ 消息预览(复用 [ChatBubbleCore] 三层原语)+ 动作卡。
 * m3 DropdownMenu 路线随 Q5 作废(ADR-0006)。
 *
 * 状态所有权(C10 裁定 A):`expanded` 等价物仍由**行**持有;[anchor](行容器的窗口坐标
 * 矩形,长按归口在打开前取的**值**)与方向/聚簇作为打开事件载荷交进来。预览是复制品:
 * 浮层开着期间列表滚动不追随,快照不更新(③草案 §4.2)。
 *
 * 关闭路径(四条,全部经同一相位机):点窗外(全窗面静默点击面,无涟漪)、点动作项
 * (动作 onClick 之后本组件自行收场——调用点的 onClick **不需要**也不能再关 expanded,
 * 否则绕过出窗动画)、点预览(预览上的透明点击面,不进语义树)、系统返回(Dialog 自带)。
 * **出窗动画播完才回调** [onDismissRequest];单飞闸:进窗期间与出窗动画期间,后续关闭
 * 触发被吞(③草案 §5.2-3:「窗还在,只是不再响应」)。
 *
 * 共享元素过渡:PT-N3 实测 SharedTransitionLayout 与 Dialog 不同渲染树
 * (`layouts are not part of the same hierarchy`)→ **C6-B 手动插值**:预览在
 * graphicsLayer 上按 [anchor]→实测位移插值,相位与数字同 ③草案 §5.3(300ms 快出慢入;
 * 退场延迟 80ms;附随轨淡入 180ms/延迟 150ms、淡出 120ms、滑入 24dp)。量测点放在
 * graphicsLayer 之前的 onGloballyPositioned 上(PT-N6:读数不含层位移)。
 * 快照为值 + 预览为复制品 ⇒ 「滚动补偿」在此形态下天然成立(预览不随列表动)。
 * R5 真机反馈修订:插值**目标** = 锚定摆放位置(预览顶对齐快照顶、方向侧内缩),
 * 不再是屏中心(③草案 §11)。
 *
 * R5 锚定摆放(2026-10-26 真机反馈,③草案 §4.1 垂直居中推翻):预览 + 动作卡的摆放以
 * [anchor](快照矩形)为基准——垂直:预览顶 = 快照顶,越界在窗内 clamp([anchoredOverlayOffsetY]);
 * 水平:按消息方向对齐同侧(出向贴右缘内缩 [MessagingOverlay.previewEndInset]、入向贴左缘
 * 内缩 [MessagingOverlay.previewStartInset],沿用 §4.3 两侧内缩语义)。动作卡贴预览下方
 * ([MessagingOverlay.previewCardGap]),底越界整体上移 clamp。[anchor] == null 时回退
 * 垂直居中(降级路径)。真机复核条款(③草案 §11):快照是**应用窗口**坐标而本窗体是
 * 独立 Dialog 窗,两窗原点差(状态栏等)在真机上的表现需复核。
 *
 * 文本选择菜单 provider 的预览集成本票**不做**(③草案 §10 PT-N1 只量读数:locals 穿透
 * Dialog,provider 将来可挂屏根;实施登记 §9 另段),预览不带选择容器;正文的
 * `SelectionContainer` 由调用点经 [preview] 自带(R6 真机反馈修订)。
 *
 * @param paneTitle 窗面的朗读标题(③草案 §4.4;串由调用点资源给)。
 * @param preview 被长按那条的内容(附件 + 正文;meta 不写在这里——R7 后它走
 *   [previewFooter])。空槽 = 无正文面(附件型消息照常出浮层)。
 * @param previewFooter 预览气泡**下方**的外部说明件槽(R7 真机反馈修订:与列表行同款
 *   的 meta 说明件由调用点渲染;聚簇抑制判断在调用点)。null = 不渲染。
 */
@Composable
fun ChatBubbleActionOverlay(
    expanded: Boolean,
    onDismissRequest: () -> Unit,
    actions: List<ChatBubbleAction>,
    outgoing: Boolean,
    cluster: ChatBubbleCluster,
    anchor: Rect?,
    paneTitle: String,
    modifier: Modifier = Modifier,
    previewFooter: (@Composable ColumnScope.() -> Unit)? = null,
    preview: @Composable ColumnScope.() -> Unit = {},
) {
    var phase by remember { mutableStateOf(OverlayPhase.Closed) }
    // C6-B 位移进度:0 = 在快照位,1 = 到位(进) / 0 = 归位(退)。初值 0 = 首帧即起于快照位。
    val progress = remember { Animatable(0f) }
    val dim = remember { Animatable(0f) }

    // expanded 边沿 → 相位:开启 = 进场;外部直落收起(如进多选)= 无出窗动画,即时撤窗
    // (出窗动画只属于「关闭路径」,③草案 §4.2;Exiting 期间外部收起不动它,播完自灭)。
    LaunchedEffect(expanded) {
        when {
            expanded && (phase == OverlayPhase.Closed || phase == OverlayPhase.Exiting) ->
                phase = OverlayPhase.Entering
            !expanded && (phase == OverlayPhase.Open || phase == OverlayPhase.Entering) ->
                phase = OverlayPhase.Closed
            else -> Unit
        }
    }

    // 单飞闸:只有 Open 响应关闭;进窗不响应点外 = 同一扇闸,出窗期间后续触发被吞。
    val beginExit: () -> Unit = {
        if (phase == OverlayPhase.Open) {
            phase = OverlayPhase.Exiting
        }
    }

    if (expanded || phase == OverlayPhase.Exiting) {
        Dialog(
            onDismissRequest = beginExit, // 系统返回(Dialog 窗体自带)也走相位机
            properties = DialogProperties(
                usePlatformDefaultWidth = false,
                dismissOnClickOutside = false, // 「外」= 全窗面,由压暗层自己承担
            ),
        ) {
            // PT-N4:窗体自带平台压暗(dimAmount 0.6)+ 平台窗动画,与裁定(0.7 组合层 +
            // 平台动画关)不符 → 组合内清零,压暗由本组合层承担。
            val view = LocalView.current
            SideEffect {
                (view.parent as? DialogWindowProvider)?.window?.let { window ->
                    window.attributes = window.attributes.apply {
                        windowAnimations = 0
                        dimAmount = 0f
                    }
                }
            }

            LaunchedEffect(phase) {
                when (phase) {
                    OverlayPhase.Entering -> {
                        progress.snapTo(0f)
                        dim.snapTo(0f)
                        launch {
                            dim.animateTo(
                                1f,
                                tween(MessagingOverlay.durationMoveMs, easing = EaseOutCubic),
                            )
                        }
                        progress.animateTo(
                            1f,
                            tween(MessagingOverlay.durationMoveMs, easing = EaseOutCubic),
                        )
                        phase = OverlayPhase.Open
                    }

                    OverlayPhase.Exiting -> {
                        launch {
                            dim.animateTo(
                                0f,
                                tween(
                                    MessagingOverlay.durationMoveMs,
                                    delayMillis = MessagingOverlay.moveExitDelayMs,
                                    easing = EaseOutCubic,
                                ),
                            )
                        }
                        // 「卡片先走,气泡归位」:位移轨延迟一拍(③草案 §5.2-2)。
                        delay(MessagingOverlay.moveExitDelayMs.toLong())
                        progress.animateTo(
                            0f,
                            tween(MessagingOverlay.durationMoveMs, easing = EaseOutCubic),
                        )
                        onDismissRequest()
                        phase = OverlayPhase.Closed
                    }

                    else -> Unit
                }
            }

            Box(modifier = Modifier.fillMaxSize()) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .semantics { this.paneTitle = paneTitle }
                        .testTag(ChatBubbleActionOverlayTags.surface)
                        .background(Color.Black.copy(alpha = MessagingOverlay.dimAlpha * dim.value))
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null, // 点外静默关闭,无涟漪(③草案 §4.4)
                            onClick = beginExit,
                        ),
                )
                OverlayContent(
                    outgoing = outgoing,
                    cluster = cluster,
                    anchor = anchor,
                    actions = actions,
                    phase = phase,
                    progress = progress,
                    beginExit = beginExit,
                    paneModifier = modifier,
                    previewFooter = previewFooter,
                    preview = preview,
                )
            }
        }
    }
}

/**
 * 浮层内容列(R5 锚定摆放,③草案 §11):垂直 = 快照顶锚定 + 窗内 clamp(不再垂直居中);
 * 水平对齐 = 消息方向(出向 End / 入向 Start)+ 两侧内缩沿用 §4.3。窗尺寸与整栈高度在
 * 布局期回读,`offset` 延迟读,改值不触发重组。预览可滚(内容高于视口在框内滚);
 * 动作卡走附随轨(淡入 + 滑入 / 淡出,数字见 ③草案 §5.3 裁定值)。
 */
@Composable
private fun OverlayContent(
    outgoing: Boolean,
    cluster: ChatBubbleCluster,
    anchor: Rect?,
    actions: List<ChatBubbleAction>,
    phase: OverlayPhase,
    progress: Animatable<Float, AnimationVector1D>,
    beginExit: () -> Unit,
    paneModifier: Modifier,
    previewFooter: (@Composable ColumnScope.() -> Unit)?,
    preview: @Composable ColumnScope.() -> Unit,
) {
    // C6-B:预览的实测目标矩形(窗口坐标;量测点在 graphicsLayer 之前,PT-N6)。
    var previewBounds by remember { mutableStateOf<Rect?>(null) }
    // 附随轨:进场首组合即播(MutableTransitionState 初值 false → target true)。
    val attachedVisible = remember { MutableTransitionState(false) }
    attachedVisible.targetState = phase != OverlayPhase.Exiting && phase != OverlayPhase.Closed
    val slideOffsetPx = with(LocalDensity.current) {
        MessagingOverlay.attachedSlideOffset.roundToPx()
    }
    // R5 锚定摆放的两组布居期读数:窗高与整栈(预览 + 间距 + 动作卡)高。
    var windowHeightPx by remember { mutableStateOf(0) }
    var stackHeightPx by remember { mutableStateOf(0) }
    val marginPx = with(LocalDensity.current) { MessagingOverlay.windowMargin.roundToPx() }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .onSizeChanged { windowHeightPx = it.height },
    ) {
        Column(
            modifier = Modifier
                .align(if (outgoing) Alignment.TopEnd else Alignment.TopStart)
                // 垂直目标 = 锚定摆放(见 [anchoredOverlayOffsetY]);offset 在 padding 之前,
                // 预览(列首元素)的顶 = 列顶 = offset 落点。
                .offset {
                    IntOffset(
                        0,
                        anchoredOverlayOffsetY(
                            anchorTop = anchor?.top,
                            windowHeightPx = windowHeightPx,
                            stackHeightPx = stackHeightPx,
                            marginPx = marginPx,
                        ),
                    )
                }
                .onSizeChanged { stackHeightPx = it.height }
                .padding(start = MessagingOverlay.windowMargin, end = MessagingOverlay.windowMargin)
                .then(paneModifier),
            horizontalAlignment = if (outgoing) Alignment.End else Alignment.Start,
        ) {
            // [槽位,本票不实现] 反应排(→ C11;参照在预览上方)。
            Box(
                modifier = Modifier
                    .weight(1f, fill = false) // 内容高于视口 → 在框内滚,不撑破浮层
                    .padding(
                        start = if (!outgoing) MessagingOverlay.previewStartInset else MessagingSpacing.none,
                        end = if (outgoing) MessagingOverlay.previewEndInset else MessagingSpacing.none,
                    ),
            ) {
                Box(
                    modifier = Modifier
                        .onGloballyPositioned { previewBounds = it.boundsInWindow() }
                        .graphicsLayer {
                            val target = previewBounds
                            if (target != null && anchor != null) {
                                // 水平分量按方向取边:哪侧贴边就对哪侧(③草案 §5.2-1);
                                // 目标位 = 锚定摆放位置(R5 修订,不再是屏中心)。
                                val anchorEdge = if (outgoing) anchor.right else anchor.left
                                val targetEdge = if (outgoing) target.right else target.left
                                translationX = lerp(anchorEdge - targetEdge, 0f, progress.value)
                                translationY = lerp(anchor.top - target.top, 0f, progress.value)
                            }
                        }
                        .verticalScroll(rememberScrollState())
                        // 预览的透明点击面:点预览也关闭;pointerInput 无语义,不进语义树(③草案 §4.4)。
                        // 实施注记(偏离草案 §4.1 的「上盖一层」兄弟层):落地探针实测,盖在滚动框
                        // **之上**的 pointerInput 兄弟层会把框内拖拽整个截走——预览在框内滚失效
                        // (连被动等 up 的形状也如此;10dp 不遮盖的层则无害)。故点击面与滚动共栖
                        // **同一个节点**:拖拽被滚动消费时 waitForUpOrCancellation 取消,不误关;
                        // 命中 tap 时消费 up,事件不再落到窗面(点预览恰好触发一次关闭路径)。
                        .pointerInput(Unit) {
                            awaitEachGesture {
                                awaitFirstDown(requireUnconsumed = false)
                                val up = waitForUpOrCancellation()
                                if (up != null) {
                                    up.consume()
                                    beginExit()
                                }
                            }
                        }
                        .testTag(ChatBubbleActionOverlayTags.preview),
                ) {
                    // 预览 = 气泡三层原语(无手势、无选中;页脚由调用点走 previewFooter)。
                    ChatBubbleCore(
                        outgoing = outgoing,
                        cluster = cluster,
                        footer = previewFooter,
                    ) {
                        preview()
                    }
                }
            }
            Spacer(modifier = Modifier.height(MessagingOverlay.previewCardGap))
            AnimatedVisibility(
                visibleState = attachedVisible,
                enter = fadeIn(
                    tween(MessagingOverlay.attachedFadeInMs, delayMillis = MessagingOverlay.attachedDelayMs),
                ) + slideInVertically(
                    tween(MessagingOverlay.attachedFadeInMs, delayMillis = MessagingOverlay.attachedDelayMs),
                ) { slideOffsetPx },
                exit = fadeOut(tween(MessagingOverlay.attachedFadeOutMs)),
            ) {
                OverlayActionCard(actions = actions, beginExit = beginExit)
            }
        }
    }
}

/**
 * 动作卡(③草案 §4.1/§4.3):Surface 圆角 8dp、背景高一档表面色、投影 4dp、发丝描边
 * 1.2dp;卡宽 = 最长项的 intrinsic min(项最小 250dp);项 = 48dp 命中容器 + 40dp 视觉
 * 内容居中(PT-N2 的补偿面),分隔线左右满宽、上下 4dp。
 */
@Composable
private fun OverlayActionCard(
    actions: List<ChatBubbleAction>,
    beginExit: () -> Unit,
) {
    Surface(
        modifier = Modifier.testTag(ChatBubbleActionOverlayTags.card),
        shape = MessagingShapes.overlayCard,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        shadowElevation = MessagingOverlay.cardShadow,
        border = BorderStroke(MessagingOverlay.cardStroke, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(modifier = Modifier.width(IntrinsicSize.Min)) {
            actions.forEachIndexed { index, action ->
                if (index > 0) {
                    ActionDivider()
                }
                ActionItem(action = action, beginExit = beginExit)
            }
        }
    }
}

/** 分隔线:左右满宽、上下 [MessagingOverlay.dividerSpacing]、次级描边色;厚度复用发丝档。 */
@Composable
private fun ActionDivider() {
    Box(
        modifier = Modifier
            .padding(vertical = MessagingOverlay.dividerSpacing)
            .fillMaxWidth()
            .height(MessagingOverlay.cardStroke)
            .background(MaterialTheme.colorScheme.outlineVariant),
    )
}

@Composable
private fun ActionItem(
    action: ChatBubbleAction,
    beginExit: () -> Unit,
) {
    val disabledColor = MaterialTheme.colorScheme.onSurface.copy(alpha = MessagingOverlay.itemDisabledAlpha)
    val contentColor = when {
        !action.enabled -> disabledColor
        action.destructive -> MaterialTheme.colorScheme.error
        else -> MaterialTheme.colorScheme.onSurface
    }
    val iconColor = when {
        !action.enabled -> disabledColor
        action.destructive -> MaterialTheme.colorScheme.error
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minWidth = MessagingOverlay.itemMinWidth)
            .heightIn(min = MessagingOverlay.itemHitTarget)
            .clickable(
                enabled = action.enabled,
                onClick = {
                    action.onClick()
                    beginExit() // 动作自己关闭:onClick 之后相位机收场,出窗动画播完才回调 dismiss
                },
            )
            .semantics {
                if (action.destructive && action.stateDescription != null) {
                    this.stateDescription = action.stateDescription.orEmpty()
                }
            },
        contentAlignment = Alignment.CenterStart,
    ) {
        // 视觉 40dp 行(内容档),在 48dp 命中容器内居中;尾图标槽留在文本之后(本票无数据源)。
        Row(
            modifier = Modifier
                .heightIn(min = MessagingOverlay.itemMinHeight)
                .padding(horizontal = MessagingOverlay.itemPaddingH),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(MessagingOverlay.iconTextGap),
        ) {
            if (action.icon != null) {
                Icon(
                    imageVector = action.icon,
                    contentDescription = null, // 朗读面 = 文本(③草案 §4.4;图标可空)
                    tint = iconColor,
                    modifier = Modifier.size(MessagingOverlay.itemIconSize),
                )
            }
            Text(
                text = action.label,
                style = MaterialTheme.typography.bodyMedium,
                color = contentColor,
                modifier = Modifier.weight(1f),
            )
        }
    }
}
