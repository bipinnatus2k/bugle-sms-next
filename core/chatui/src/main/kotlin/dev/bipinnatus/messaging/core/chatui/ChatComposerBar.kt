package dev.bipinnatus.messaging.core.chatui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedIconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import coil3.compose.SubcomposeAsyncImage
import dev.bipinnatus.messaging.core.designsystem.MessagingChip
import dev.bipinnatus.messaging.core.designsystem.MessagingComposer
import dev.bipinnatus.messaging.core.designsystem.MessagingShapes
import dev.bipinnatus.messaging.core.designsystem.MessagingSpacing

/**
 * 账号位的数据形状:会话页给什么就画什么,chatui 不解释 subId。
 */
data class ChatComposerAccount(
    val label: String,
    val onClick: () -> Unit,
)

/**
 * 底部输入区原语(规格 ⑤):账号位 / 输入框 / 附件 / 发送。
 *
 * 不变式(规格 ⑤ §5.3;I-2 已按 7d02824e 的用户裁定改写):
 *  - [I-1] 组件不持有文案与图标:两者全部来自形参。新增需求若需要第三个图标,改签名,不改内部。
 *  - [I-2] 发送键的可见性 = `text.isNotEmpty()`(显隐,非透明度);[sendEnabled] 是它
 *    enabled 态的唯一输入。旧口径"组件不看文本"作废。
 *  - [I-3] [account] 为 null 时账号位节点**不存在**,不是"存在但隐藏"。
 *
 * 组件内**不收** `disabledHint` 这类文案形参(规格 ⑤ D13):禁用态的提示由调用点经
 * [placeholder] 表达。输入框的 testTag 与 `Modifier.weight(1f)` 落在同一个节点上——§5.2
 * 把这枚 weight 定在输入框本身(PT-1 实测:去掉它会把这行的尾按钮挤成 0 宽),
 * 于是"自己的节点"就是这枚输入框;`chat_compose_bar` 落在不带 weight 的外壳 `Row` 上。
 *
 * [enabled] 是**用户 2026-10-23 的追加裁定**:§5.2 原写"组件内不出现 `enabled` 形参",
 * 但那样非默认短信应用时输入框会从"灰掉不可编辑"变成"可编辑",属 §12 白名单外的行为变更。
 * 裁定 = 保留今天的禁用观感,所以这一枚形参回来(无默认值),由调用点传发送面可用性。
 *
 * 尺寸全部走 `:core:designsystem` 令牌,组件内零 dp/sp 字面量;图标由调用方以
 * `ImageVector` 传入(chatui 不 import 图标集,规格 ⑤ P4)。
 */
@Composable
fun ChatComposerBar(
    text: String,
    onTextChange: (String) -> Unit,
    onSend: () -> Unit,
    onAttach: () -> Unit,
    enabled: Boolean,
    sendEnabled: Boolean,
    placeholder: String,
    attachLabel: String,
    sendLabel: String,
    attachIcon: ImageVector,
    sendIcon: ImageVector,
    modifier: Modifier = Modifier,
    account: ChatComposerAccount? = null,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .testTag("chat_compose_bar")
            .padding(
                horizontal = MessagingComposer.horizontalPadding,
                vertical = MessagingComposer.verticalPadding,
            )
        ,
        verticalAlignment = Alignment.CenterVertically
//        verticalAlignment = Alignment.Bottom,
//        horizontalArrangement = Arrangement.spacedBy(MessagingComposer.gap),
    ) {
        OutlinedIconButton(
            onClick = onAttach,
            enabled = enabled,
            modifier = Modifier
                .wrapContentHeight()
                .testTag("chat_compose_attach")
        ) {
            Icon(imageVector = attachIcon, contentDescription = attachLabel)
        }
        OutlinedTextField(
            value = text,
            onValueChange = onTextChange,
            modifier = Modifier.weight(1f).testTag("chat_compose_input"),
            placeholder = { Text(placeholder) },
            maxLines = MessagingComposer.maxLines,
            enabled = enabled,
            shape = MessagingShapes.pill,
            trailingIcon = {
                Row(
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (account != null) {
                        TextButton(
                            onClick = account.onClick,
                            modifier = Modifier
                                .widthIn(max = MessagingComposer.accountLabelMaxWidth)
                                .testTag("chat_compose_account"),
                        ) {
                            Text(text = account.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    AnimatedVisibility(text.isNotEmpty()) {
                        FilledIconButton(
                            onClick = onSend,
                            enabled = sendEnabled,
                            modifier = Modifier.testTag("chat_compose_send"),
                        ) {
                            Icon(imageVector = sendIcon, contentDescription = sendLabel)
                        }
                    }

                }

            }
        )

    }
}

/**
 * 待发附件 chip 的数据形状。`id` 是移除回调的归属键(调用点用 uri);
 * [leadingImageUri] 为 null = 不画 leading(规格 ⑤ D12:不画 MIME 文本徽标)。
 */
data class ChatChipSpec(
    val id: String,
    val label: String,
    val leadingImageUri: String? = null,
)

/**
 * 待发附件 chips 行原语(规格 ⑤ §6)。三态常驻由**调用点**决定画在哪(本组件只管自己不空转)。
 *
 * - 空列表 → 整行不组合(调用点少一个分支,两处都幂等);
 * - 单颗 = `Surface(shape = MessagingShapes.chip)`(`MessagingShapes.chip` 的第一个生产调用点),
 *   高度 = [MessagingChip.height];
 * - leading 有 uri 才画(圆形 Coil 图,加载中/失败画空白占位,**不画首字母**——chip 不是头像);
 * - trailing = IconButton,`contentDescription` 由 [removeLabel] 传入(组件不持文案);
 * - 排列 = `Row + horizontalScroll`:PT-3 实测 10 条 chip 在 411dp 下溢出可滚、屏外 chip 仍
 *   findable,而且 `chipRowH` 恒等于 [MessagingChip.height],不吃 composer 的高度。
 */
@Composable
fun ChatChipRow(
    chips: List<ChatChipSpec>,
    onRemove: (String) -> Unit,
    closeIcon: ImageVector,
    removeLabel: String,
    modifier: Modifier = Modifier,
) {
    if (chips.isEmpty()) return
    Row(
        modifier = modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .testTag("chat_chip_row"),
        horizontalArrangement = Arrangement.spacedBy(MessagingComposer.gap),
    ) {
        chips.forEach { chip ->
            Surface(
                shape = MessagingShapes.chip,
                color = MaterialTheme.colorScheme.surfaceVariant,
                modifier = Modifier.testTag("chat_chip_${chip.id}"),
            ) {
                Row(
                    modifier = Modifier
                        .height(MessagingChip.height)
                        .padding(MessagingChip.innerPadding),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(MessagingSpacing.xs),
                ) {
                    val leading = chip.leadingImageUri
                    if (leading != null) {
                        SubcomposeAsyncImage(
                            model = leading,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            loading = { },
                            error = { },
                            modifier = Modifier
                                .size(MessagingChip.leadingSize)
                                .clip(MessagingShapes.avatar),
                        )
                    }
                    if (chip.label.isNotEmpty()) {
                        Text(text = chip.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    IconButton(
                        onClick = { onRemove(chip.id) },
                        modifier = Modifier.size(MessagingChip.leadingSize),
                    ) {
                        Icon(imageVector = closeIcon, contentDescription = removeLabel)
                    }
                }
            }
        }
    }
}