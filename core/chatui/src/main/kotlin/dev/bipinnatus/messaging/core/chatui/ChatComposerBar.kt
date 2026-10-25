package dev.bipinnatus.messaging.core.chatui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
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
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import coil3.compose.SubcomposeAsyncImage
import dev.bipinnatus.messaging.core.designsystem.MessagingChip
import dev.bipinnatus.messaging.core.designsystem.MessagingComposer
import dev.bipinnatus.messaging.core.designsystem.MessagingShapes
import dev.bipinnatus.messaging.core.designsystem.MessagingSpacing
import dev.bipinnatus.messaging.core.util.rememberKeyboardVisibleState

/**
 * 禁用文本/占位档的透明度(m3 禁用口径 = onSurface @ 38%)。provenance = `m3-default`
 * (⑤草案 §2.3 色彩表"冷却/禁用"行的取值半边;另一候选 `outline` 未采——真机复核后可调)。
 */
private const val DisabledContentAlpha = 0.38f

/**
 * 账号位的数据形状:会话页给什么就画什么,chatui 不解释 subId。
 */
data class ChatComposerAccount(
    val label: String,
    val onClick: () -> Unit,
)

/**
 * 底部输入区原语(规格 ⑤ + ⑤草案"composer 胶囊自绘"切片):账号位 / 附件键 / 胶囊输入 / 发送键。
 *
 * 自绘路线(ADR-0006:m3 输入框/按钮家族禁直用,本件零 m3 输入框与按钮符号):
 *  - 胶囊 = `BasicTextField` + 自绘容器(Surface:1dp 常描边 → 24dp 裁角 → 表面色填充 →
 *    容器内缩 16/8;decoration 盒再叠 16/12 文本行距,两层各司其职)。**无焦点态**(C2):
 *    描边/背景恒定,输入可用性只由 [enabled] 表达(禁发态文本灰掉,⑤ 落地纪要第 6 条)。
 *  - 占位与正文**同盒叠放**(decoration 盒 `CenterStart` 对齐,⑤草案 §2.2);空态时正文
 *    为零尺寸,占位可见——占位文案在空态由调用点换成禁发提示(⑤ D13 语义)。
 *  - 发送键状态机(C3):`sendEnabled` 为真才组合,否则**槽位消失**(胶囊右侧自然收拢)——
 *    "不可用"从旧的"灰键"改成"不显示"。组件不自看文本:合法性判据(文本非空白 || 有附件)
 *    由调用点折进 [sendEnabled](⑤ D9 同式)。槽 48dp 是命中面,内缩 8dp 后的 32dp 实心圆
 *    只是视觉(§2.4-3 视觉/触达分离)。
 *  - 附件键(C4):[enabled] 为假(不可发)→ 整键不组合;面板请求态下图标旋转
 *    [MessagingComposer.attachIconRotation](加号→叉观感)。**面板请求态是组件内部状态**:
 *    接口无面板形参(⑤ D5 把 [onAttach] 钉在 `COLLAPSED → HALF` 的开方向),所以只在
 *    点击时置真、键盘可见时复位(§4 联动一的组件侧镜像——键盘一弹,调用点收面板,
 *    本件把叉转回加号)。已知限界:面板被拖拽收起时调用点无下行通道,本态不回退,
 *    图标保持叉观感直到下一次点击或键盘弹出(登记限界,非缺陷修复面)。
 *  - 账号位(C7,⑤ D6 维持):[account] 为 null 时节点**不存在**,不是"存在但隐藏";
 *    文本形态可点件,最小触达高 48dp 槽。
 *
 * 不变式:
 *  - [I-1] 组件不持有文案与图标:两者全部来自形参。新增需求若需要第三个图标,改签名,不改内部。
 *  - [I-2] 发送键的组合与否 = [sendEnabled] 的唯一投影(C3):组件不自看文本,不新增
 *    effect 面;可见性变化走平台默认切换动画(⑤草案 §4 PT-N7:参照未量出交叉淡化时长,
 *    登记 `us(平台默认)`)。
 *  - [I-3] [account] 为 null 时账号位节点**不存在**。
 *  - [I-4] 附件键的组合与否 = [enabled] 的唯一投影(C4"不可发→整键隐藏")。
 *
 * 排列(⑤草案 §2.1):外壳 `Row` 底对齐;账号位 → 附件键 → 胶囊(权重 1)→ 发送键,
 * 两个都不可见时 leading 槽整体不组合(各自条件组合,无空占位)。附件键与账号位同占
 * leading 槽的先后顺序为待实测 PT-N6,当前按草案树面(账号位最左,C7)落地。
 *
 * 尺寸全部走 `:core:designsystem` 令牌,组件内零 dp/sp 字面量;图标由调用方以
 * [ImageVector] 传入(chatui 不 import 图标集,规格 ⑤ P4)。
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
    // 附件键的面板请求态(C4 旋转的驱动源):点击置真(调用点同步把面板开到 HALF),
    // 键盘可见即复位(联动一的组件侧镜像,§4)。见组件 KDoc 的已知限界。
    var panelRequested by remember { mutableStateOf(false) }
    val keyboardVisible by rememberKeyboardVisibleState()
    LaunchedEffect(keyboardVisible) {
        if (keyboardVisible) {
            panelRequested = false
        }
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .testTag("chat_compose_bar")
            .padding(
                horizontal = MessagingComposer.horizontalPadding,
                vertical = MessagingComposer.verticalPadding,
            ),
        verticalAlignment = Alignment.Bottom,
    ) {
        if (account != null) {
            AccountSlot(account = account)
        }
        AnimatedContent(
            targetState = enabled,
            label = "chat_compose_attach_slot",
        ) { attachComposed ->
            if (attachComposed) {
                // 附件键右侧 8dp(⑤草案 §2.3)随键生灭:键不组合时间距也不残留。
                Box(modifier = Modifier.padding(end = MessagingSpacing.s)) {
                    AttachKey(
                        icon = attachIcon,
                        label = attachLabel,
                        rotated = panelRequested,
                        onClick = {
                            panelRequested = true
                            onAttach()
                        },
                    )
                }
            }
        }
        ComposerCapsule(
            text = text,
            onTextChange = onTextChange,
            enabled = enabled,
            placeholder = placeholder,
            modifier = Modifier.weight(1f),
        )
        AnimatedVisibility(visible = sendEnabled) {
            SendKey(
                icon = sendIcon,
                label = sendLabel,
                onClick = onSend,
            )
        }
    }
}

/**
 * 胶囊输入区(⑤草案 §2.1/§2.2/§2.3)。绘制/结构层:1dp 常描边 → 24dp 裁角 → 表面色
 * (与页面底错一档:`surfaceContainerLow`,PT-N8 同批真机复核)→ 容器内缩(16/8)→
 * decoration 盒(16/12 + `CenterStart`)。占位与正文同盒叠放:空态时正文为零尺寸,
 * 占位自然可见(非"二选一"的布局分支——占位自身的组合门只是空态门,不影响结构)。
 *
 * `chat_compose_input` 落在 [BasicTextField] 节点本身(可编辑语义所在;胶囊容器另挂
 * `chat_compose_capsule` 供几何断言)——⑤ 原票"testTag 与 weight 同节点"的锁随结构
 * 作废:weight 现在钉在胶囊容器(§2.1"胶囊(权重 1)"),不在文本节点上。
 *
 * 正文风格 = `bodyMedium` + 主文本色 + 文本方向随内容(PT-N9:本工具链无测试脸,
 * 真机复核条款);光标 = 主色;禁发态文本/占位灰掉([DisabledContentAlpha])。
 */
@Composable
private fun ComposerCapsule(
    text: String,
    onTextChange: (String) -> Unit,
    enabled: Boolean,
    placeholder: String,
    modifier: Modifier = Modifier,
) {
    val bodyColor = if (enabled) {
        MaterialTheme.colorScheme.onSurface
    } else {
        MaterialTheme.colorScheme.onSurface.copy(alpha = DisabledContentAlpha)
    }
    val placeholderColor = if (enabled) {
        MaterialTheme.colorScheme.onSurfaceVariant
    } else {
        MaterialTheme.colorScheme.onSurface.copy(alpha = DisabledContentAlpha)
    }
    Surface(
        shape = MessagingShapes.capsule,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(MessagingComposer.capsuleStroke, MaterialTheme.colorScheme.outlineVariant),
        modifier = modifier
            .heightIn(min = MessagingComposer.inputMinHeight)
            .testTag("chat_compose_capsule"),
    ) {
        Box(
            modifier = Modifier.padding(
                horizontal = MessagingComposer.capsulePaddingH,
                vertical = MessagingComposer.capsulePaddingV,
            ),
        ) {
            BasicTextField(
                value = text,
                onValueChange = onTextChange,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("chat_compose_input"),
                enabled = enabled,
                maxLines = MessagingComposer.maxLines,
                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                textStyle = MaterialTheme.typography.bodyMedium.copy(
                    color = bodyColor,
                    textDirection = TextDirection.Content,
                ),
                decorationBox = { innerTextField ->
                    Box(
                        modifier = Modifier.padding(
                            start = MessagingComposer.textPaddingH,
                            top = MessagingComposer.textPaddingV,
                            end = MessagingComposer.textPaddingH,
                            bottom = MessagingComposer.textPaddingV,
                        ),
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        if (text.isEmpty()) {
                            Text(
                                text = placeholder,
                                style = MaterialTheme.typography.bodyMedium,
                                color = placeholderColor,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        innerTextField()
                    }
                },
            )
        }
    }
}

/**
 * 附件键(⑤草案 §0 C4/§2.3):48dp 圆 = 命中面,1dp 描边 + 高一档表面色填充,
 * 图标次级文本色。面板请求态([rotated])下图标旋转 [MessagingComposer.attachIconRotation]
 * (加号→叉观感;PT-N11:Robolectric 下 graphicsLayer 旋转无像素差则只锁显隐与状态位,
 * 旋转记真机复核)。状态描述(§2.4-2"开/合两种状态描述"):面板请求态走语义 `selected`
 * 位——组件不持文案(P14 同族),开合差用平台本地化的选中态播报承担。
 */
@Composable
private fun AttachKey(
    icon: ImageVector,
    label: String,
    rotated: Boolean,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .size(MessagingComposer.actionSlot)
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .border(MessagingComposer.capsuleStroke, MaterialTheme.colorScheme.outlineVariant, CircleShape)
            .clickable(onClick = onClick)
            .semantics { selected = rotated }
            .testTag("chat_compose_attach"),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.graphicsLayer {
                rotationZ = if (rotated) MessagingComposer.attachIconRotation else 0f
            },
        )
    }
}

/**
 * 发送键(⑤草案 §0 C3/§2.3):48dp 槽 = 命中面(`clickable` 在槽上),槽内 8dp 内缩后的
 * 32dp 主色实心圆只是视觉(§2.4-3);图标主色上的内容色。C3 后它只在可发时组合,
 * 所以**没有**禁用观感面。
 */
@Composable
private fun SendKey(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .size(MessagingComposer.actionSlot)
            .clip(CircleShape)
            .clickable(onClick = onClick)
            .testTag("chat_compose_send"),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .padding(MessagingSpacing.s)
                .fillMaxSize()
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.primary),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = MaterialTheme.colorScheme.onPrimary,
            )
        }
    }
}

/**
 * 账号位(⑤ D6/C7 维持:最左;文本形态可点件;标签最大宽 = [MessagingComposer.accountLabelMaxWidth])。
 * 最小触达高 = [MessagingComposer.actionSlot](§2.4-3:现网 TextButton 48dp 等价面,
 * 自绘后由 Modifier 保);文本色取主色(TextButton 的等价内容色)。
 */
@Composable
private fun AccountSlot(account: ChatComposerAccount) {
    Box(
        modifier = Modifier
            .widthIn(max = MessagingComposer.accountLabelMaxWidth)
            .heightIn(min = MessagingComposer.actionSlot)
            .clickable(onClick = account.onClick)
            .padding(end = MessagingComposer.gap)
            .testTag("chat_compose_account"),
        contentAlignment = Alignment.CenterStart,
    ) {
        Text(
            text = account.label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.primary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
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
 * - trailing = 自绘移除件(`clickable` + Modifier;IconButton 家族禁直用,ADR-0006——
 *   视觉不变,命中面与改前同为紧约束下的 [MessagingChip.leadingSize]);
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
                    Box(
                        modifier = Modifier
                            .size(MessagingChip.leadingSize)
                            .clickable { onRemove(chip.id) },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(imageVector = closeIcon, contentDescription = removeLabel)
                    }
                }
            }
        }
    }
}
