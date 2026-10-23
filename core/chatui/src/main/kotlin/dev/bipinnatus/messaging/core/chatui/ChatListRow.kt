package dev.bipinnatus.messaging.core.chatui

import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Constraints
import dev.bipinnatus.messaging.core.designsystem.MessagingRow

/**
 * 列表行原语(规格 ⑦ §5 签名 + §16 实现裁定):会话列表页那一条行的可复用形状,**自实现布局**。
 *
 * 签名与 §5.1 逐字未动(槽位名仍是调用点已经写下的那四个),换掉的只有实现体:
 * ⑦ §16 裁定行**不铺在 m3 `ListItem` 上**——那一层给不了尾列的整高(§16.1),而它自己的
 * 尺寸档(OneLine 56 / TwoLine 72 / ThreeLine 88dp)是 m3 的设计资产,会随版本漂(§16.2)。
 * 现在行的每一个 dp 都来自 [MessagingRow],几何不再由仓库外的组件决定。
 *
 * 形状契约两条,都不因换实现而松动:
 * - **指针栈只有一层**(⑦ D1):`combinedClickable` 独占触摸,选中态走
 *   `Modifier.semantics { selected = … }`。旧 `:core:components.ListItem` 在
 *   `combinedClickable` 之后又叠了一个 `selectable`,后者把整个触摸流吃掉,长按永远到不了
 *   `combinedClickable`(⑦ §3.1 的 2×2 探针证死,点击"看着还能用"只是因为 `selectable`
 *   的 `onClick` 恰好传同一个回调)——本组件的存在就是那个 bug 的修法。
 * - **槽内容不接受它读不到的指令**:测量只看自身,`Modifier.weight(…)` 写的 parent data
 *   一律不读(⑦ §3.11 / T18)。
 *
 * 排版(LTR,⑦ §3.4 的边界不变):leading 与 body **垂直居中**,trailing **拿到行的整个
 * 内容高**,所以调用点的 `Arrangement.SpaceBetween` 真的摊得开(⑦ §16.3)。
 *
 * @param onClick 单击回调,无默认值(行的主语义是"打开")。
 * @param headlineContent 标题槽,无默认值。槽位名沿用 §5.1,不再用旧包装那个
 *   `content` 别名(⑦ §5.1)。
 * @param onLongClick 长按回调;传 null 即"没有长按"——`combinedClickable` 的该形参本就
 *   可空,不写第二条 `clickable` 分支(⑦ §5.2)。
 * @param selected 选中态。它同时驱动读屏语义与选中底色(不变式 I-2),两处只能从这一个
 *   形参派生。
 * @param clicksEnabled false 时那只 `combinedClickable` 的 `enabled` 位为假,单击与长按**都不回调**
 *   (⑦-r5 §19.2:滚动期间整行不吃点击)。它只驱动这一处,**不**新开第二层指针输入——
 *   "指针栈只有一层"(⑦ D1)是本组件存在的理由,叠一层就回到 §3.1 证死的那个形状。
 *   ⑧(拖拽快速多选)的"拖拽期不吃点击"复用这只形参,不再另找机制。
 */
@Composable
fun ChatListRow(
    onClick: () -> Unit,
    headlineContent: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
    selected: Boolean = false,
    clicksEnabled: Boolean = true,
    leadingContent: @Composable (() -> Unit)? = null,
    supportingContent: @Composable (() -> Unit)? = null,
    trailingContent: @Composable (() -> Unit)? = null,
) {
    // 底色直接挂 Modifier.background:§3.8 那条"background 会被盖掉"是 m3 ListItem 的性质
    // (Surface 自己画一层不透明 container),自实现之后背景就是背景(⑦ §16.4,取代 §3.8)。
    val containerColor = if (selected) {
        MaterialTheme.colorScheme.surfaceVariant
    } else {
        MaterialTheme.colorScheme.surface
    }
    val density = LocalDensity.current
    val horizontalPx = with(density) { MessagingRow.horizontalPadding.roundToPx() }
    val verticalPx = with(density) { MessagingRow.verticalPadding.roundToPx() }
    val minHeightPx = with(density) { MessagingRow.minHeight.roundToPx() }
    val slotGapPx = with(density) { MessagingRow.slotGap.roundToPx() }

    SubcomposeLayout(
        modifier = modifier
            .background(containerColor)
            .combinedClickable(
                enabled = clicksEnabled,
                onClick = onClick,
                onLongClick = onLongClick,
                role = Role.Button,
            )
            .semantics { this.selected = selected },
    ) { constraints ->
        val loose = constraints.copy(minWidth = 0, minHeight = 0)

        val leadingPlaceable =
            subcompose(LeadingSlot) { leadingContent?.invoke() }.firstOrNull()?.measure(loose)
        val leadingWidth = leadingPlaceable?.width ?: 0
        val leadingHeight = leadingPlaceable?.height ?: 0

        // 尾列要量两次:它的**宽**决定 body 还剩多宽,它的**高**要等于最终内容高
        // (`SpaceBetween` 才有得摊),而内容高又取决于 body。ui 1.12.1 里同一个 `Measurable`
        // 调第二次 `measure()` 直接抛 IllegalStateException,所以两个尺寸来自两个槽(⑦ §3.13)。
        val trailingDesired =
            subcompose(TrailingMeasureSlot) { trailingContent?.invoke() }
                .firstOrNull()
                ?.measure(loose)
        val trailingWidth = trailingDesired?.width ?: 0

        val gutters = horizontalPx * 2 +
            (if (leadingPlaceable != null) slotGapPx + leadingWidth else 0) +
            (if (trailingDesired != null) slotGapPx + trailingWidth else 0)
        val bodyMeasurable = subcompose(BodySlot) {
            Column {
                headlineContent()
                supportingContent?.invoke()
            }
        }.first()
        val bodyPlaceable = if (constraints.hasBoundedWidth) {
            bodyMeasurable.measure(
                Constraints(maxWidth = (constraints.maxWidth - gutters).coerceAtLeast(0)),
            )
        } else {
            bodyMeasurable.measure(loose)
        }
        val rowWidth = if (constraints.hasBoundedWidth) {
            constraints.maxWidth
        } else {
            (gutters + bodyPlaceable.width).coerceAtLeast(constraints.minWidth)
        }

        // inner = 去掉上下内缩之后的内容高。minHeight 那一档先减掉内缩再参与取最大,
        // 所以算法是"内缩 + 内容",令牌报的是行**高**。
        val inner = maxOf(
            leadingHeight,
            bodyPlaceable.height,
            trailingDesired?.height ?: 0,
            minHeightPx - verticalPx * 2,
            0,
        )
        val rowHeight = (inner + verticalPx * 2)
            .coerceAtLeast(constraints.minHeight)
            .coerceAtMost(constraints.maxHeight)
        val trailingPlaceable = if (trailingDesired == null) {
            null
        } else {
            subcompose(TrailingFillSlot) { trailingContent?.invoke() }
                .firstOrNull()
                ?.measure(Constraints.fixed(trailingWidth, inner))
        }
        // 被 constraints.minHeight 顶高时整块内容居中;常态这一半正好等于 verticalPx。
        val top = (rowHeight - inner) / 2

        layout(rowWidth, rowHeight) {
            leadingPlaceable?.place(
                horizontalPx,
                top + (inner - leadingHeight) / 2,
            )
            bodyPlaceable.place(
                horizontalPx + (if (leadingPlaceable != null) leadingWidth + slotGapPx else 0),
                top + (inner - bodyPlaceable.height) / 2,
            )
            trailingPlaceable?.place(
                rowWidth - horizontalPx - trailingWidth,
                top,
            )
        }
    }
}

// SubcomposeLayout 的槽位标识:对象身份,跨测量稳定(⑦ §3.13)。
private object LeadingSlot
private object BodySlot
private object TrailingMeasureSlot
private object TrailingFillSlot
