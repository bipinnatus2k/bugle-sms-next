package dev.bipinnatus.messaging.core.chatui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Modifier
import dev.bipinnatus.messaging.core.designsystem.MessagingSpacing

/** 浮层里的一条动作。label 由调用点从资源串取:chatui 不持有任何字符串资源(I-6)。 */
@Immutable
data class ChatBubbleAction(val label: String, val onClick: () -> Unit)

/**
 * 长按气泡后的操作浮层(规格 ③ D3/D14/D15)。
 *
 * 正文 = 被长按那条消息的文字,包在 [SelectionContainer] 里给系统自由复制;
 * 它是 [DropdownMenu] 的**直接子组合**,不裹成菜单项(D14)。
 * 挂在气泡自己的 Box 作用域里,expanded 状态**行局部**(D3/D5)。
 *
 * 形态选型是实测出来的,不是偏好:裸 `Popup` 的内容在本工具链**点不动**(§3.3 b1),
 * 而 `DropdownMenu` 的项可命中可点(b3/g4/h8)。m3 1.4.0 **没有任何锚定 API**
 * (无 `anchor` 形参、无 `DropdownMenuAnchor`、无 `Modifier.dropdownMenuAnchor`,§3.4 编译原文),
 * 所以本票不承诺浮层位置,也不写 `offset`(D4)。
 *
 * @param expanded 是否展开。多选态的"浮层不出现"由调用点传 `overlayOpen && !selectionMode`
 *   承担(§8.2)——该版本的 `SelectionContainer` **没有** `enabled` 形参,关不掉容器本身。
 * @param onDismissRequest 收起请求。**注意**:测试面观测不到它(§3.6 h10 实测:语义点击与
 *   真实触摸都不会点外关闭),唯一可证的关闭路径是动作项自己 `onClick` 里把它关掉(T15)。
 * @param actions 动作项,顺序由调用点决定,组件不排序也不插默认项(I-7;③ 的契约是"首项=多选",
 *   那条写在 §8.4 的调用点,不在这里)。
 * @param body 被长按那条的正文;`null` 或空串都不画正文节点(附件型消息,T11)。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ChatBubbleActionOverlay(
    expanded: Boolean,
    onDismissRequest: () -> Unit,
    actions: List<ChatBubbleAction>,
    modifier: Modifier = Modifier,
    body: String? = null,
) {
    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismissRequest,
        modifier = modifier,
    ) {
        if (!body.isNullOrEmpty()) {
            SelectionContainer {
                Text(
                    text = body,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(
                        horizontal = MessagingSpacing.s,
                        vertical = MessagingSpacing.xs,
                    ),
                )
            }
        }
        actions.forEach { action ->
            DropdownMenuItem(text = { Text(text = action.label) }, onClick = action.onClick)
        }
    }
}
