package dev.bipinnatus.messaging.core.chatui

import androidx.compose.foundation.combinedClickable
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics

/**
 * 列表行原语(规格 ⑦ §5):会话列表页那一条行的可复用形状,material3 `ListItem` 的
 * 本仓门面。
 *
 * 形状契约是**指针栈只有一层**(⑦ D1):`combinedClickable` 独占触摸,选中态走
 * `Modifier.semantics { selected = … }`。旧 `:core:components.ListItem` 在
 * `combinedClickable` 之后又叠了一个 `selectable`,后者把整个触摸流吃掉,长按永远到不了
 * `combinedClickable`(⑦ §3.1 的 2×2 探针证死,点击"看着还能用"只是因为 `selectable`
 * 的 `onClick` 恰好传同一个回调)——本组件的存在就是那个 bug 的修法。
 *
 * @param onClick 单击回调,无默认值(行的主语义是"打开")。
 * @param headlineContent 标题槽,无默认值。槽位名沿用 m3 `ListItem`,不再用旧包装那个
 *   `content` 别名(⑦ §5.1)。
 * @param onLongClick 长按回调;传 null 即"没有长按"——`combinedClickable` 的该形参本就
 *   可空,不写第二条 `clickable` 分支(⑦ §5.2)。
 * @param selected 选中态。它同时驱动读屏语义与选中底色(不变式 I-2),两处只能从这一个
 *   形参派生。
 */
@Composable
fun ChatListRow(
    onClick: () -> Unit,
    headlineContent: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
    selected: Boolean = false,
    leadingContent: @Composable (() -> Unit)? = null,
    supportingContent: @Composable (() -> Unit)? = null,
    trailingContent: @Composable (() -> Unit)? = null,
) {
    // D11:选中底色只能走 containerColor(⑦ §3.8 路 B);挂 Modifier.background 会被
    // ListItem 自己的不透明 Surface container 盖掉(§3.8 路 A 实测红)。
    val containerColor = if (selected) {
        MaterialTheme.colorScheme.surfaceVariant
    } else {
        MaterialTheme.colorScheme.surface // = m3 1.4.0 的默认 container(§3.2 第 3 点),像素不变
    }
    ListItem(
        modifier = modifier
            .combinedClickable(onClick = onClick, onLongClick = onLongClick, role = Role.Button)
            .semantics { this.selected = selected },
        colors = ListItemDefaults.colors(containerColor = containerColor),
        headlineContent = headlineContent,
        leadingContent = leadingContent,
        supportingContent = supportingContent,
        trailingContent = trailingContent,
    )
}
