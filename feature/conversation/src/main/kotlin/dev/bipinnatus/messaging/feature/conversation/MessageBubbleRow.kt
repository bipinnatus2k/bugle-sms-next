package dev.bipinnatus.messaging.feature.conversation

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import coil3.compose.AsyncImage
import dev.bipinnatus.messaging.core.chatui.ChatBubble
import dev.bipinnatus.messaging.core.chatui.ChatBubbleAction
import dev.bipinnatus.messaging.core.chatui.ChatBubbleActionOverlay
import dev.bipinnatus.messaging.core.chatui.ChatBubbleCluster
import dev.bipinnatus.messaging.core.chatui.showsMeta
import dev.bipinnatus.messaging.core.designsystem.MessagingBubble
import dev.bipinnatus.messaging.core.designsystem.MessagingShapes
import dev.bipinnatus.messaging.core.designsystem.MessagingSpacing
import dev.bipinnatus.messaging.core.domain.Message
import dev.bipinnatus.messaging.core.domain.MessageAttachment

/**
 * 行容器的窗口坐标矩形。布局回调高频写入,只在长按事件里读——用普通引用而不是
 * 快照状态,避免滚动期每帧每行的快照写。
 */
private class WindowBounds {
    var value: Rect? = null
}

/** 气泡内容的两种装配面(取代三个互斥布尔)。 */
private enum class BubbleSurface {
    /** 列表行:带失败/待发状态行;附件可单击/长按转传;正文裸(长按必须到达指针栈)。 */
    ROW,

    /** 浮层预览:无状态行、无手势;正文包 `SelectionContainer` 供自由选择。 */
    PREVIEW,
}

/**
 * 一条消息行:手势归口 + 锚点快照 + 浮层装配;气泡本体与内容分区见 [ChatBubble] /
 * [BubbleMessageSections]。
 *
 * 手势矩阵:
 *  - 单击正文/内边距/状态行:非多选态无动作,多选态翻选;
 *  - 长按:非多选态打开浮层(打开前取行容器的窗口矩形作**快照**),多选态翻选;
 *  - 附件槽:单击在多选态翻选、否则开大图;长按转传同一个 [onBubbleLongPress],
 *    避免嵌套 clickable 把父级长按吞成自己的点击。
 *
 * 行顶距按聚簇:与上方邻居同簇 = [MessagingBubble.clusterRowGap],否则 [MessagingBubble.rowGap]。
 * meta(时间 + 卡号)在气泡下方由 [BubbleMetaCaption] 渲染,列表行与浮层预览共用同一个
 * 小件;聚簇抑制判断在调用点(`cluster.showsMeta`)。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun MessageBubbleRow(
    message: Message,
    onOpenAttachment: (uri: String, contentType: String) -> Unit,
    simName: String?,
    cluster: ChatBubbleCluster,
    selected: Boolean,
    selectionMode: Boolean,
    onToggleSelection: () -> Unit,
    nowMillis: Long,
) {
    var overlayOpen by remember { mutableStateOf(false) }
    val rowBounds = remember { WindowBounds() }
    var anchorSnapshot by remember { mutableStateOf<Rect?>(null) }
    val context = LocalContext.current
    val onBubbleTap: () -> Unit = { if (selectionMode) onToggleSelection() }
    val onBubbleLongPress: () -> Unit = {
        if (selectionMode) {
            onToggleSelection()
        } else {
            anchorSnapshot = rowBounds.value
            overlayOpen = true
        }
    }

    fun onAttachmentTap(uri: String, contentType: String) {
        if (selectionMode) onToggleSelection() else onOpenAttachment(uri, contentType)
    }

    val rowTopGap =
        if (cluster == ChatBubbleCluster.Middle || cluster == ChatBubbleCluster.Bottom) {
            MessagingBubble.clusterRowGap
        } else {
            MessagingBubble.rowGap
        }

    // meta 说明件的同一个装配(列表行 footer 与浮层 previewFooter 共用,样式必然一致)。
    val metaCaption: (@Composable ColumnScope.() -> Unit)? =
        if (cluster.showsMeta) {
            { BubbleMetaCaption(message = message, simName = simName, nowMillis = nowMillis) }
        } else {
            null
        }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = rowTopGap)
            .onGloballyPositioned { rowBounds.value = it.boundsInWindow() },
    ) {
        ChatBubble(
            outgoing = message.state.isOutgoing,
            onLongClick = onBubbleLongPress,
            onClick = onBubbleTap,
            modifier = Modifier.testTag(ConversationTestTags.MessageBubble),
            selected = selected,
            cluster = cluster,
            footer = metaCaption,
        ) {
            BubbleMessageSections(
                message = message,
                surface = BubbleSurface.ROW,
                onAttachmentTap = ::onAttachmentTap,
                onBubbleLongPress = onBubbleLongPress,
                nowMillis = nowMillis,
            )
        }
    }

    // 动作项的 onClick 不关浮层:关闭由浮层相位机承担,出窗动画播完才回调 onDismissRequest。
    val selectAction = ChatBubbleAction(
        label = stringResource(R.string.message_action_select),
        icon = Icons.Filled.SelectAll,
        onClick = { onToggleSelection() },
    )
    val actions = if (message.canCopyToClipboard()) {
        listOf(
            selectAction,
            ChatBubbleAction(
                label = stringResource(R.string.message_action_copy_text),
                icon = Icons.Filled.ContentCopy,
                onClick = { copyMessageText(context, message.text.orEmpty()) },
            ),
        )
    } else {
        listOf(selectAction)
    }

    // 经浮层「多选」进入选择态时把行局部开关落回;否则选择态退出后浮层会被陈旧的 true 重开。
    LaunchedEffect(selectionMode) {
        if (selectionMode) {
            overlayOpen = false
        }
    }

    ChatBubbleActionOverlay(
        expanded = overlayOpen && !selectionMode,
        onDismissRequest = { overlayOpen = false },
        actions = actions,
        outgoing = message.state.isOutgoing,
        cluster = cluster,
        anchor = anchorSnapshot,
        paneTitle = stringResource(R.string.message_action_overlay_pane_title),
        previewFooter = metaCaption,
        preview = {
            BubbleMessageSections(
                message = message,
                surface = BubbleSurface.PREVIEW,
                onAttachmentTap = { _, _ -> },
                onBubbleLongPress = {},
                nowMillis = nowMillis,
            )
        },
    )
}

/** 气泡内容的一个分区(顺序 = 装配顺序)。 */
private sealed interface BubbleSection {
    data class Image(val attachment: MessageAttachment) : BubbleSection
    data class File(val attachment: MessageAttachment) : BubbleSection
    data object Body : BubbleSection
    data object FailedStatus : BubbleSection
    data object PendingStatus : BubbleSection
}

/**
 * 气泡内容列的分区装配(列表行与浮层预览共用):图片附件 → 非图片附件 → 正文 →
 * 状态行(仅 [BubbleSurface.ROW])。meta(时间 + 卡号)不在内容列里——它由调用点经
 * [ChatBubble] 的 footer 槽 / 浮层的 previewFooter 渲染在气泡下方。
 *
 * 分区间隙归**分区顶距**:首个分区贴内容区,其余 [MessagingBubble.sectionGap];正文左右
 * [MessagingBubble.bodyPaddingH]。
 */
@Composable
private fun ColumnScope.BubbleMessageSections(
    message: Message,
    surface: BubbleSurface,
    onAttachmentTap: (uri: String, contentType: String) -> Unit,
    onBubbleLongPress: () -> Unit,
    nowMillis: Long,
) {
    val interactive = surface == BubbleSurface.ROW
    val sections = buildList {
        message.attachments.forEach { attachment ->
            if (isImageContentType(attachment.contentType)) {
                add(BubbleSection.Image(attachment))
            } else {
                add(BubbleSection.File(attachment))
            }
        }
        if (message.text != null) add(BubbleSection.Body)
        if (surface == BubbleSurface.ROW) {
            when {
                message.state.isFailed -> add(BubbleSection.FailedStatus)
                message.state.isPending -> add(BubbleSection.PendingStatus)
            }
        }
    }

    sections.forEachIndexed { index, section ->
        val top = if (index == 0) Modifier else Modifier.padding(top = MessagingBubble.sectionGap)
        when (section) {
            is BubbleSection.Image -> AsyncImage(
                model = section.attachment.uri,
                contentDescription = stringResource(R.string.conversation_attachment_image),
                contentScale = ContentScale.Crop,
                modifier = top
                    .sizeIn(
                        maxWidth = MessagingBubble.attachmentMaxWidth,
                        maxHeight = MessagingBubble.attachmentMaxHeight,
                    )
                    .clip(MessagingShapes.attachment)
                    .then(
                        if (interactive) {
                            Modifier.combinedClickable(
                                onClick = {
                                    onAttachmentTap(
                                        section.attachment.uri,
                                        section.attachment.contentType,
                                    )
                                },
                                onLongClick = onBubbleLongPress,
                            )
                        } else {
                            Modifier
                        },
                    ),
            )

            is BubbleSection.File -> Text(
                text = stringResource(
                    R.string.conversation_attachment_label,
                    section.attachment.contentType,
                ),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary,
                modifier = top
                    .clip(MessagingShapes.thumbnail)
                    .then(
                        if (interactive) {
                            Modifier.combinedClickable(
                                onClick = {
                                    onAttachmentTap(
                                        section.attachment.uri,
                                        section.attachment.contentType,
                                    )
                                },
                                onLongClick = onBubbleLongPress,
                            )
                        } else {
                            Modifier
                        },
                    )
                    // 标签文字与裁切边之间的 4dp 呼吸(有意偏差,③ §8.2 登记)。
                    .padding(MessagingSpacing.xs),
            )

            BubbleSection.Body -> {
                val bodyModifier =
                    top.padding(horizontal = MessagingBubble.bodyPaddingH)
                if (surface == BubbleSurface.PREVIEW) {
                    // 预览正文可自由选择;列表行正文必须留裸(长按要到达指针栈)。
                    SelectionContainer(
                        modifier = Modifier.testTag(
                            ConversationTestTags.PreviewSelectionContainer
                        ),
                    ) {
                        Text(
                            text = message.text.orEmpty(),
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = bodyModifier,
                        )
                    }
                } else {
                    Text(
                        text = message.text.orEmpty(),
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = bodyModifier,
                    )
                }
            }

            BubbleSection.FailedStatus -> Text(
                text = stringResource(R.string.conversation_message_failed),
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.labelSmall,
                modifier = top.align(Alignment.End),
            )

            BubbleSection.PendingStatus -> Text(
                text = stringResource(R.string.conversation_message_pending),
                style = MaterialTheme.typography.labelSmall,
                modifier = top.align(Alignment.End),
            )
        }
    }
}

/**
 * 气泡外部的 meta 说明件:卡号(多订阅入向带 `to ` 前缀)+ 时间,渲染在气泡下方。
 * 列表行与浮层预览共用同一个小件,保证两类气泡的说明件样式一致;聚簇抑制由调用点判断。
 *
 * 与气泡的间距 = 说明件自带的 `padding(top)`(4dp,`us` 视觉档,03 草案 §11.3 单源);
 * 不复用气泡内部的 `bottomLift`。水平对齐由 footer 宿主按方向派生。
 */
@Composable
private fun BubbleMetaCaption(
    message: Message,
    simName: String?,
    nowMillis: Long,
) {
    val context = LocalContext.current
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(MessagingSpacing.xs),
        modifier = Modifier.padding(top = MessagingSpacing.xs),
    ) {
        if (simName != null) {
            Text(
                text = if (message.state.isIncoming) {
                    stringResource(R.string.conversation_incoming_sim_name, simName)
                } else {
                    simName
                },
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Text(
            text = messageTimeString(context, message.receivedTimestamp, nowMillis),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
