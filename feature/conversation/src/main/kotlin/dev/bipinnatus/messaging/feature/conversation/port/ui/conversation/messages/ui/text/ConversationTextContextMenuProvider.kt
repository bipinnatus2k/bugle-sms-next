package dev.bipinnatus.messaging.feature.conversation.port.ui.conversation.messages.ui.text

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.contextmenu.data.TextContextMenuComponent
import androidx.compose.foundation.text.contextmenu.data.TextContextMenuItem
import androidx.compose.foundation.text.contextmenu.data.TextContextMenuSession
import androidx.compose.foundation.text.contextmenu.provider.TextContextMenuDataProvider
import androidx.compose.foundation.text.contextmenu.provider.TextContextMenuProvider
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import kotlinx.coroutines.channels.Channel

/**
 * 会话页的**自绘文本选择菜单 provider**(替代 foundation 的平台菜单)。
 *
 * 背景(2026-12-10 真机反馈「点击 Select message 无反应」):本仓 foundation 1.12.1 的
 * 平台菜单走 `ActionMode` 路径,`TextActionModeCallbackImpl.onActionItemClicked` 恒
 * `return false` —— 自定义项(Select message / Copy / Open)的点击**没有分发**;上游参照
 * 仓 minSdk 36 用新版悬浮工具栏,不存在该问题。这里把菜单项改为 Compose 内联渲染,
 * 点击直接调用 `TextContextMenuItem.onClick(session)`。
 *
 * 形态取自仓库既有探针(`.zcode/probe-parking/ScratchInlineContextMenuProbeTest`):
 * 同一窗口内 `Popup` 渲染项集,会话页把 provider 装进
 * `LocalTextContextMenuToolbarProvider`/`LocalTextContextMenuDropdownProvider`。
 */
internal class ConversationTextContextMenuHostState {
    var anchor by mutableStateOf(Offset.Zero)
    var components by mutableStateOf<List<TextContextMenuComponent>?>(null)
    var session: TextContextMenuSession? = null
}

internal class ConversationTextContextMenuProvider(
    private val host: ConversationTextContextMenuHostState,
) : TextContextMenuProvider {

    override suspend fun showTextContextMenu(dataProvider: TextContextMenuDataProvider) {
        val closed = Channel<Unit>(Channel.CONFLATED)
        val newSession = object : TextContextMenuSession {
            override fun close() {
                closed.trySend(Unit)
            }
        }

        host.session = newSession
        host.components = dataProvider.data().components
        try {
            closed.receive()
        } finally {
            host.components = null
            host.session = null
        }
    }
}

@Composable
internal fun ConversationTextContextMenuPopup(
    host: ConversationTextContextMenuHostState,
    modifier: Modifier = Modifier,
) {
    val components = host.components ?: return
    val session = host.session ?: return

    Popup(
        popupPositionProvider = object : PopupPositionProvider {
            override fun calculatePosition(
                anchorBounds: IntRect,
                windowSize: IntSize,
                layoutDirection: LayoutDirection,
                popupContentSize: IntSize,
            ): IntOffset {
                val maxX = (windowSize.width - popupContentSize.width).coerceAtLeast(0)
                val maxY = (windowSize.height - popupContentSize.height).coerceAtLeast(0)
                return IntOffset(
                    x = host.anchor.x.toInt().coerceIn(0, maxX),
                    y = host.anchor.y.toInt().coerceIn(0, maxY),
                )
            }
        },
    ) {
        Surface(modifier = modifier, shadowElevation = 8.dp) {
            Column {
                components.forEach { component ->
                    when (component) {
                        is TextContextMenuItem -> {
                            Text(
                                text = component.label,
                                modifier = Modifier
                                    .clickable {
                                        component.onClick(session)
                                    }
                                    .padding(horizontal = 16.dp, vertical = 12.dp),
                            )
                        }

                        else -> HorizontalDivider()
                    }
                }
            }
        }
    }
}
