package dev.bipinnatus.messaging.feature.conversation.port.ui.conversation.screen

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import dev.bipinnatus.messaging.feature.conversation.port.data.conversation.model.ConversationId
import dev.bipinnatus.messaging.feature.conversation.port.util.PortAppContext

/**
 * 移植层的应用上下文注入点(`:app` 进程启动时调用一次)。
 *
 * 移植兼容 util 里少数从 legacy `Factory.get().getApplicationContext()` 取上下文的
 * 实现(附件预览/时长嗅探/副用户判定)经此拿到 Context。
 */
fun initializeConversationPort(context: Context) {
    PortAppContext.initialize(context)
}

/**
 * 会话页移植的 public 入口(`:app` 唯一可见面)。
 *
 * 内部类型(ConversationId/VM/屏幕契约)不外泄:参数只有 String/lambda 与公开的
 * [PortComposerSlot];VM 由组合内 `hiltViewModel` 携 assisted 参数从 Hilt 图解析。
 */
@Composable
fun PortConversationScreenEntry(
    conversationId: String,
    focusMessageId: String?,
    initialText: String?,
    composerSlot: PortComposerSlot,
    modifier: Modifier = Modifier,
    onNavigateBack: () -> Unit,
    onAddPeopleClick: () -> Unit = {},
    onConversationDetailsClick: () -> Unit = {},
    onOpenAttachment: ((uri: String, contentType: String) -> Unit)? = null,
    onFirstContentPresented: () -> Unit = {},
) {
    val viewModel = hiltViewModel<PortConversationViewModel, PortConversationViewModel.Factory>(
        creationCallback = { factory ->
            factory.create(
                conversationId = conversationId,
                focusMessageId = focusMessageId,
                initialText = initialText,
            )
        },
    )

    PortConversationScreen(
        screenModel = viewModel,
        composerSlot = composerSlot,
        modifier = modifier,
        conversationId = ConversationId(conversationId),
        onNavigateBack = onNavigateBack,
        onAddPeopleClick = onAddPeopleClick,
        onConversationDetailsClick = onConversationDetailsClick,
        onOpenAttachment = onOpenAttachment,
        onFirstContentPresented = onFirstContentPresented,
    )
}
