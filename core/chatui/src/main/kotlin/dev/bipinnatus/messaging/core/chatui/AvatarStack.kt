package dev.bipinnatus.messaging.core.chatui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import dev.bipinnatus.messaging.core.designsystem.MessagingAvatarStack
import dev.bipinnatus.messaging.core.designsystem.MessagingShapes

/**
 * 一位成员的头像形状(规格 ②b D4)。它就是 [ChatAvatar] 已有的两个形参的形状——原语自己的
 * 词汇,不是域概念:本模块因此**不**依赖 `:core:domain`,解析器与渲染面各自持有同形状的小类,
 * 映射一行发生在调用点(`AvatarTile -> ChatAvatarSpec`)。
 *
 * 已知代价在规格 ②b D4 里明确接受:两个 4 行数据类形状相同。换来的是 chatui 保持
 * "只认形状、不认读模型",后续票往 chatui 加原语时不必把 domain 拖进来。
 */
data class ChatAvatarSpec(
    val name: String?,
    val photoUri: String?,
)

/**
 * 群聊头像叠层(规格 ②b §6):≤[MessagingAvatarStack.maxLayers] 位成员的盘按层叠放,
 * 每盘仍由 [ChatAvatar] 渲染(本组件不新写渲染器),超出者以 `+N` 徽标表达。
 *
 * **外框恒等于 [size]**(不变式 I1/I2):内部按 `layer = size * layerRatio`、
 * `stride = (size - layer) / (slots - 1)` 切分,最后一格的右缘恰为 `size`。stride 由公式
 * 得出而不是再开一个令牌,是为了让 `layerRatio` 改动时外框不会溢出 `size`。
 *
 * **单层直接委托 [ChatAvatar]**(I3):`layers.size == 1` 时不走叠层路径,直径就是调用点
 * 传入的档,也不画分隔环——1:1 会话行的头像因此像素级不变,行的 leading 槽宽度也不变。
 *
 * 尺寸出处(I6,`size` 无默认值的读法):[size] 必须是调用点所选的 `MessagingAvatarSize.*` 档;
 * 叠层路径里传给 [ChatAvatar] 的 `layer` 是"调用点所选档 × `MessagingAvatarStack.layerRatio`",
 * 尺寸的**唯一出处仍是调用点传入的令牌**,组件内部只做比例换算,不引入任何新的裸 `.dp`,
 * 也不读 `MessagingAvatarSize` 的任何档做内部换算(§6.5)——因此这不构成 P4 违约。
 *
 * @param layers 成员形状,顺序即显示顺序:[layers] 的第 0 位画在**最上层**且最靠左(D9);
 *   超过 `maxLayers` 的部分由徽标代表。长度 ≥1 由 `:core:domain` 的解析器保证(§5.3),
 *   本组件不写空列表的防御分支(② 同款克制)。
 * @param totalParticipantCount 该会话的**他人**总数(列表族传 `participantCount`,不含 self)。
 *   徽标算术靠它而不是靠 `layers.size`——协议里的 `p=` 被写侧截到 4,而参与者数是真实值(D6/E3a)。
 *   传 0 或负数 → 按 `layers.size` 兜底,即不显示徽标。
 * @param size 外框直径,**无默认值**且必须是 `MessagingAvatarSize.*` 令牌之一。
 * @param modifier **不得携带尺寸**(P4 同 [ChatAvatar]);padding / testTag / clickable 可以。
 *
 * 无障碍(D10):层盘不做 `contentDescription`(旁边就是会话名文本,加标签会重复朗读,
 * 与 [ChatAvatar] 三条分支同一判定);`+N` 徽标是信息,所以它是一个普通 [Text],TalkBack 会读。
 */
@Composable
fun AvatarStack(
    layers: List<ChatAvatarSpec>,
    totalParticipantCount: Int,
    size: Dp,
    modifier: Modifier = Modifier,
) {
    if (layers.size == 1) {
        // I3:唯一的单层形态直接委托,尺寸原样透传。
        val single = layers.first()
        ChatAvatar(
            name = single.name,
            photoUri = single.photoUri,
            size = size,
            modifier = modifier,
        )
        return
    }

    val visible = layers.take(MessagingAvatarStack.maxLayers)
    val totalCount = if (totalParticipantCount > 0) totalParticipantCount else layers.size
    val hidden = (totalCount - visible.size).coerceAtLeast(0)
    val slots = visible.size + if (hidden > 0) 1 else 0
    val layer = size * MessagingAvatarStack.layerRatio
    // slots ≥ 2 到这里恒成立(上面已在 layers.size == 1 时返回,而 maxLayers ≥ 2),故不写 else 分支。
    val stride = (size - layer) / (slots - 1)

    Box(modifier = modifier.size(size), contentAlignment = Alignment.CenterStart) {
        // I5:绘制顺序 = 组合顺序,而组合顺序是反索引的——末格(徽标)先组合、index 0 最后,
        // 于是 index 0 压在最上层(D9)。
        if (hidden > 0) {
            OverflowBadge(count = hidden, diameter = layer, slot = visible.size, stride = stride)
        }
        StackLayers(specs = visible, diameter = layer, stride = stride)
    }
}

/**
 * 展开的层盘(§6.2 I4 + §6.3)。每格直径 = [diameter]、垂直居中、水平位移 `stride * slot`;
 * 格内是 [ChatAvatar](`size = diameter`),其上再叠一层 surface 描边作分隔环——环必须是
 * **画在盘之后的兄弟节点**:容器 modifier 的描边会被自己的子节点盖住,只有后置的兄弟描边
 * 真的看得见。
 *
 * [BoxScope] 接收者是为了用 `Modifier.align` 把每格按 `Alignment.CenterStart` 定位——
 * `align` 是 [Box] 的 `BoxScope` 成员扩展函数,离开接收者就取不到它(组件自己的 [Box]
 * 已经是 `size(size)` 的外框,§6.2 I1 的"外框恒等于 [size]"由此保持)。
 */
@Composable
private fun BoxScope.StackLayers(
    specs: List<ChatAvatarSpec>,
    diameter: Dp,
    stride: Dp,
) {
    for (slot in specs.lastIndex downTo 0) {
        Box(
            modifier = Modifier
                .align(Alignment.CenterStart)
                .offset(x = stride * slot)
                .size(diameter),
        ) {
            val spec = specs[slot]
            ChatAvatar(
                name = spec.name,
                photoUri = spec.photoUri,
                size = diameter,
                modifier = Modifier.testTag(AVATAR_STACK_LAYER_TAG + slot),
            )
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .border(
                        width = MessagingAvatarStack.ringWidth,
                        color = MaterialTheme.colorScheme.surface,
                        shape = MessagingShapes.avatar,
                    ),
            )
        }
    }
}

/**
 * `+N` 徽标(§6.4)。它表达的是**人数**(还有 [count] 位成员没露脸),不是某位成员的身份,
 * 所以不是一位成员的 tile、不占解析结果的位置(D7),只是叠层最后一格里的一枚盘。
 */
@Composable
private fun BoxScope.OverflowBadge(
    count: Int,
    diameter: Dp,
    slot: Int,
    stride: Dp,
) {
    Box(
        modifier = Modifier
            .align(Alignment.CenterStart)
            .offset(x = stride * slot)
            .size(diameter)
            .background(color = MaterialTheme.colorScheme.surfaceVariant, shape = MessagingShapes.avatar)
            .testTag(AVATAR_STACK_BADGE_TAG),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = "+$count",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/**
 * 测试 tag 由组件内部提供(D11)——这是 ② 那条"tag 归调用点"契约的**唯一例外**,
 * 理由:N 个内部子节点调用点无法命名。tag 不进生产语义、不影响布局。
 */
internal const val AVATAR_STACK_LAYER_TAG = "chat_avatar_stack_layer_"
internal const val AVATAR_STACK_BADGE_TAG = "chat_avatar_stack_badge"
