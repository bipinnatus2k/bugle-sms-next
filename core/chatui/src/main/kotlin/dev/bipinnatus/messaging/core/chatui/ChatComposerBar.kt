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
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import coil3.compose.SubcomposeAsyncImage
import dev.bipinnatus.messaging.core.designsystem.MessagingChip
import dev.bipinnatus.messaging.core.designsystem.MessagingComposer
import dev.bipinnatus.messaging.core.designsystem.MessagingOverlay
import dev.bipinnatus.messaging.core.designsystem.MessagingShapes
import dev.bipinnatus.messaging.core.designsystem.MessagingSpacing

/**
 * 禁用文本/占位档的透明度(m3 禁用口径 = onSurface @ 38%)。provenance = `m3-default`
 * (⑤草案 §2.3 色彩表"冷却/禁用"行的取值半边;另一候选 `outline` 未采——真机复核后可调)。
 */
private const val DisabledContentAlpha = 0.38f

/**
 * 待发附件块的数据形状(⑤草案 §9 R4,2026-10-26 真机反馈):胶囊内正文上方的横滚
 * 附件块。[id] 是移除回调的归属键(调用点用 uri);[imageUri] 非空 = 画缩略图,
 * 空 = 非图片(画调用点给的类型图标面);[label] 是块的朗读文案(空 = 不挂语义),
 * chatui 不解释 contentType。
 */
data class ChatComposerAttachment(
    val id: String,
    val imageUri: String? = null,
    val label: String = "",
)

/**
 * SIM 尾部按钮/选择器的数据形状(⑤草案 §9 R3):chatui 不解释 subId,[id] 由调用点
 * 定义(语义 id 或 subId 串),选择回调按原样归还;[label] 同时是按钮与选择行的文案。
 */
data class ChatComposerSim(
    val id: String,
    val label: String,
)

/**
 * 底部输入区原语(规格 ⑤ + ⑤草案"composer 胶囊自绘"切片;2026-10-26 真机反馈 R1-R4
 * 修订版,修订裁定见 ⑤草案 §9):
 * 附件键 / 胶囊(附件块行 + 正文 + [可选] SIM 尾部按钮)/ 发送键。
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
 *  - 附件键(C4,R2 修订):[enabled] 为假(不可发)→ 整键不组合;面板展开态下图标旋转
 *    [MessagingComposer.attachIconRotation](加号→叉观感)。**面板态是真实下行**:[panelExpanded]
 *    由调用点传(ConversationScreen 持有 expansion 状态), [onAttach] 语义 = **切换请求**——
 *    面板开时调用点收面板、关时展开,判向在调用点。组件内不再持有面板请求假态
 *    (原 `panelRequested` 的"拖拽收起后叉态残留"限界随之消灭,⑤草案 §9 R2)。
 *  - 待发附件块行(R4):[attachments] 非空才组合,在胶囊内、正文上方横滚(缩略图 /
 *    类型图标面 + 块角移除 ×);× 点击经 [onRemoveAttachment](id 归还,调用点接既有
 *    `removeAttachment(uri)` 链)。面板只管选择,入框展示在这里(⑤草案 §9 R4)。
 *  - SIM 尾部按钮(R3 修订):[sims] 非空才组合(可见门 = 调用点的多卡判定,⑤ D8 照旧),
 *    在胶囊内正文右侧,显示当前 SIM 指示([selectedSimLabel]);点击弹出**锚定按钮上方的
 *    小卡选择器**(复用 ③ 浮层动作卡的 Surface 形状语言;focusable Popup,外点即收 =
 *    legacy"点外关"行为重述)。选中回调 [onSimSelect] 关卡并上抛。原 leading 账号位
 *    (⑤ D6/C7)随真机反馈推翻移除,`ChatComposerAccount` 一并退役。
 *
 * 不变式:
 *  - [I-1] 组件不持有文案与图标:两者全部来自形参。新增需求若需要图标,改签名,不改内部。
 *  - [I-2] 发送键的组合与否 = [sendEnabled] 的唯一投影(C3):组件不自看文本,不新增
 *    effect 面;可见性变化走平台默认切换动画(⑤草案 §4 PT-N7:参照未量出交叉淡化时长,
 *    登记 `us(平台默认)`)。
 *  - [I-3] [sims] 少于两个(可见门,由调用点的订阅集表达)或 [selectedSimLabel] 无投影时,
 *    SIM 尾部按钮与选择器节点**都不存在**。
 *  - [I-4] 附件键的组合与否 = [enabled] 的唯一投影(C4"不可发→整键隐藏")。
 *  - [I-5] [attachments] 为空时附件块行不组合;块的存在与否 = 待发集的唯一投影(R4)。
 *
 * 排列(⑤草案 §2.1,R1 修订):外壳 `Row` **垂直居中**(2026-10-26 真机反馈:原"底对齐"
 * 让 48dp 键沉到胶囊底线,子项中线不一致;legacy 等价面 = compose_message_view.xml 的
 * attach 键 `center_vertical` / 正文 `center`)。附件键 → 胶囊(权重 1)→ 发送键。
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
    panelExpanded: Boolean,
    enabled: Boolean,
    sendEnabled: Boolean,
    placeholder: String,
    attachLabel: String,
    sendLabel: String,
    attachIcon: ImageVector,
    sendIcon: ImageVector,
    attachments: List<ChatComposerAttachment>,
    onRemoveAttachment: (String) -> Unit,
    removeAttachmentLabel: String,
    attachmentRemoveIcon: ImageVector,
    attachmentTypeIcon: ImageVector,
    modifier: Modifier = Modifier,
    sims: List<ChatComposerSim> = emptyList(),
    selectedSimLabel: String? = null,
    onSimSelect: (ChatComposerSim) -> Unit = {},
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .testTag("chat_compose_bar")
            .padding(
                horizontal = MessagingComposer.horizontalPadding,
                vertical = MessagingComposer.verticalPadding,
            ),
        // R1(⑤草案 §9,2026-10-26 真机反馈):子项垂直居中,键与胶囊同轴心。
        verticalAlignment = Alignment.CenterVertically,
    ) {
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
                        rotated = panelExpanded,
                        onClick = onAttach,
                    )
                }
            }
        }
        ComposerCapsule(
            text = text,
            onTextChange = onTextChange,
            enabled = enabled,
            placeholder = placeholder,
            attachments = attachments,
            onRemoveAttachment = onRemoveAttachment,
            removeAttachmentLabel = removeAttachmentLabel,
            attachmentRemoveIcon = attachmentRemoveIcon,
            attachmentTypeIcon = attachmentTypeIcon,
            sims = sims,
            selectedSimLabel = selectedSimLabel,
            onSimSelect = onSimSelect,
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
 * 胶囊输入区(⑤草案 §2.1/§2.2/§2.3;R3/R4 修订)。绘制/结构层:1dp 常描边 → 24dp 裁角 →
 * 表面色(与页面底错一档:`surfaceContainerLow`,PT-N8 同批真机复核)→ 容器内缩(16/8)→
 * 纵列(附件块行[可选] + 文本行)。占位与正文同盒叠放:空态时正文为零尺寸,占位自然可见。
 *
 * 文本行 = 正文(decoration 盒 `CenterStart`,权重 1)+ [可选] SIM 尾部按钮(正文右侧,
 * R3):按钮 48dp 命中(§2.4-3),选择器开态归胶囊(原 D7 页面级归属针对的是 m3
 * DropdownMenu 覆盖层;胶囊内按钮自持弹层,⑤草案 §9 R3 修订登记)。
 *
 * `chat_compose_input` 落在 [BasicTextField] 节点本身(可编辑语义所在;胶囊容器另挂
 * `chat_compose_capsule` 供几何断言)——外层 `weight(1f)` 钉在胶囊容器(§2.1),文本节点
 * 的权重是胶囊内文本行的内部分配,两把 weight 不同 scope。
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
    attachments: List<ChatComposerAttachment>,
    onRemoveAttachment: (String) -> Unit,
    removeAttachmentLabel: String,
    attachmentRemoveIcon: ImageVector,
    attachmentTypeIcon: ImageVector,
    sims: List<ChatComposerSim>,
    selectedSimLabel: String?,
    onSimSelect: (ChatComposerSim) -> Unit,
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
            Column(
                verticalArrangement = Arrangement.spacedBy(MessagingComposer.gap),
            ) {
                // 待发附件块行(R4):空集整行不组合(I-5)。
                if (attachments.isNotEmpty()) {
                    AttachmentStrip(
                        attachments = attachments,
                        onRemove = onRemoveAttachment,
                        removeIcon = attachmentRemoveIcon,
                        removeLabel = removeAttachmentLabel,
                        typeIcon = attachmentTypeIcon,
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    BasicTextField(
                        value = text,
                        onValueChange = onTextChange,
                        modifier = Modifier
                            .weight(1f)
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
                    // SIM 尾部按钮(R3):多卡才组合,可见门由调用点的 sims 集表达(I-3)。
                    if (sims.isNotEmpty() && selectedSimLabel != null) {
                        SimTailButton(
                            sims = sims,
                            selectedLabel = selectedSimLabel,
                            onSimSelect = onSimSelect,
                        )
                    }
                }
            }
        }
    }
}

/**
 * 待发附件块行(R4,⑤草案 §9):胶囊内、正文上方,`Row + horizontalScroll`(PT-3 的
 * 同款手法:溢出可滚、屏外块仍 findable)。块 = [MessagingComposer.attachmentBlockSize]
 * 正方形面:图片档画 Coil 缩略图(加载中/失败画空白占位),非图片档画调用点给的类型
 * 图标面;块角叠置移除 ×(命中 [MessagingComposer.attachmentBadgeSize],ChatChipRow 的
 * × 命中同档先例),点击即 [onRemove] 上抛,展示样式 = Stream"输入框内缩略块"语义,
 * 数值 `us` 自定标(⑤草案 §9 新令牌登记)。
 */
@Composable
private fun AttachmentStrip(
    attachments: List<ChatComposerAttachment>,
    onRemove: (String) -> Unit,
    removeIcon: ImageVector,
    removeLabel: String,
    typeIcon: ImageVector,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .testTag("chat_compose_attachment_strip"),
        horizontalArrangement = Arrangement.spacedBy(MessagingComposer.gap),
    ) {
        attachments.forEach { attachment ->
            Box(
                modifier = Modifier
                    .testTag("chat_compose_attachment_${attachment.id}")
                    .semantics {
                        if (attachment.label.isNotEmpty()) {
                            contentDescription = attachment.label
                        }
                    },
            ) {
                Box(
                    modifier = Modifier
                        .size(MessagingComposer.attachmentBlockSize)
                        .clip(MessagingShapes.thumbnail)
                        .background(MaterialTheme.colorScheme.surfaceVariant),
                    contentAlignment = Alignment.Center,
                ) {
                    val imageUri = attachment.imageUri
                    if (imageUri != null) {
                        SubcomposeAsyncImage(
                            model = imageUri,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            loading = { },
                            error = { },
                            modifier = Modifier.fillMaxSize(),
                        )
                    } else {
                        Icon(
                            imageVector = typeIcon,
                            contentDescription = null, // 朗读面 = 块的 label 语义
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(MessagingComposer.attachmentTypeIconSize),
                        )
                    }
                }
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .size(MessagingComposer.attachmentBadgeSize)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                        .clickable { onRemove(attachment.id) }
                        .testTag("chat_compose_attachment_remove_${attachment.id}"),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = removeIcon,
                        contentDescription = removeLabel,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(MessagingComposer.attachmentBadgeIconSize),
                    )
                }
            }
        }
    }
}

/**
 * SIM 尾部按钮 + 锚定选择器(R3,⑤草案 §9):正文右侧的 48dp 命中件(§2.4-3 照旧),
 * 显示当前 SIM 指示;开合态走语义 `selected` 位(§2.4-2,组件不持文案)。选择器 =
 * 锚定按钮上方的小卡(focusable Popup,`BottomEnd` + 锚高负偏移 = 卡底贴按钮顶、
 * 右缘对齐——`TopEnd` 原生算术是卡顶贴按钮顶向下展开,复审实测证伪了原"上方"断言;
 * 外点即收 =
 * legacy"点选择列表外任意处关闭"的行为重述,净室申报见 ⑤草案 §9 R3)。
 */
@Composable
private fun SimTailButton(
    sims: List<ChatComposerSim>,
    selectedLabel: String,
    onSimSelect: (ChatComposerSim) -> Unit,
) {
    var selectorOpen by remember { mutableStateOf(false) }
    var anchorHeightPx by remember { mutableIntStateOf(0) }
    Box {
        Box(
            modifier = Modifier
                .heightIn(min = MessagingComposer.actionSlot)
                .widthIn(max = MessagingComposer.accountLabelMaxWidth)
                .onSizeChanged { anchorHeightPx = it.height }
                .clickable(onClick = { selectorOpen = !selectorOpen })
                .semantics { selected = selectorOpen }
                .testTag("chat_compose_sim"),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = selectedLabel,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.primary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (selectorOpen) {
            Popup(
                // 复审实测(批3):`TopEnd` 的算术 = 卡**顶**贴按钮顶(卡向下盖住 composer),
                // 不是"卡底贴按钮顶"。要卡在按钮上方:`BottomEnd` 对齐 + 锚高负偏移——
                // TL_y = anchorTop + anchorH − popupH − anchorH = anchorTop − popupH,
                // 即卡底 = 按钮顶、右缘对齐。
                alignment = Alignment.BottomEnd,
                offset = IntOffset(0, -anchorHeightPx),
                onDismissRequest = { selectorOpen = false },
                properties = PopupProperties(focusable = true),
            ) {
                SimSelectorCard(
                    sims = sims,
                    onSelect = { sim ->
                        selectorOpen = false
                        onSimSelect(sim)
                    },
                )
            }
        }
    }
}

/**
 * SIM 选择器小卡(R3):Surface 形状语言复用 ③ 浮层动作卡(overlayCard 裁角、高一档
 * 表面色、投影、发丝描边),项 = 48dp 命中 + 水平内缩,分隔线同款;卡宽 = 最长项的
 * intrinsic min(动作卡同式)。选中即回调并关卡(关卡在调用方 [SimTailButton] 侧)。
 */
@Composable
private fun SimSelectorCard(
    sims: List<ChatComposerSim>,
    onSelect: (ChatComposerSim) -> Unit,
) {
    Surface(
        shape = MessagingShapes.overlayCard,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        shadowElevation = MessagingOverlay.cardShadow,
        border = BorderStroke(MessagingOverlay.cardStroke, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.testTag("chat_compose_sim_selector"),
    ) {
        Column(modifier = Modifier.width(IntrinsicSize.Min)) {
            sims.forEachIndexed { index, sim ->
                if (index > 0) {
                    Box(
                        modifier = Modifier
                            .padding(vertical = MessagingOverlay.dividerSpacing)
                            .fillMaxWidth()
                            .height(MessagingOverlay.cardStroke)
                            .background(MaterialTheme.colorScheme.outlineVariant),
                    )
                }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = MessagingOverlay.itemHitTarget)
                        .clickable { onSelect(sim) }
                        .padding(horizontal = MessagingOverlay.itemPaddingH)
                        .testTag("chat_compose_sim_option_${sim.id}"),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    Text(
                        text = sim.label,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

/**
 * 附件键(⑤草案 §0 C4/§2.3):48dp 圆 = 命中面,1dp 描边 + 高一档表面色填充,
 * 图标次级文本色。面板展开态([rotated],真实下行 R2)下图标旋转
 * [MessagingComposer.attachIconRotation](加号→叉观感;PT-N11:Robolectric 下
 * graphicsLayer 旋转无像素差则只锁显隐与状态位,旋转记真机复核)。状态描述
 * (§2.4-2"开/合两种状态描述"):面板展开态走语义 `selected` 位——组件不持文案
 * (P14 同族),开合差用平台本地化的选中态播报承担。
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
