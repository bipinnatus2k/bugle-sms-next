package dev.bipinnatus.messaging.core.chatui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.bipinnatus.messaging.core.designsystem.MessagingBubble
import dev.bipinnatus.messaging.core.designsystem.MessagingCorner
import dev.bipinnatus.messaging.core.designsystem.MessagingSpacing

/**
 * 气泡在它所属聚簇里的位置。视觉轴按现网 `LazyColumn(reverseLayout = true)` 的落位定义:
 * index 越大越靠**上**,所以"更旧一条"在上方、"更新一条"在下方。
 */
enum class ChatBubbleCluster {
    /** 不与任何邻居同簇:四角全圆,meta 区段照常显示。 */
    Isolated,

    /** 同簇最上(最旧)的一条:与更新一条同簇(meta 抑制),形状全圆。 */
    Top,

    /** 同簇中间一条:上下都与邻居同簇(meta 抑制),形状全圆。 */
    Middle,

    /** 同簇最下(最新)的一条:对齐侧底角收尾角,meta 照常显示。 */
    Bottom,
}

/**
 * 是否与**更新一条**同簇(下缘相邻)。③草案 C2 之后它喂两处:**meta 抑制**
 * ([showsMeta])与**底部垫高档**(组内 2dp vs 组末/隔离 4dp),不再参与角收紧——
 * 「meta 抑制/垫高」与「收紧」就此脱钩(③草案 §3.1:`Top` 档角不收紧但 meta 仍隐藏)。
 */
internal val ChatBubbleCluster.tightBottom: Boolean
    get() = this == ChatBubbleCluster.Middle || this == ChatBubbleCluster.Top

/**
 * 是否显示 meta 区段(时间 + SIM 卡号)。聚簇抑制的唯一真相:
 * 与更新一条同簇(下缘相邻)时整段不显示——旧 ConversationMessageView 的抑制语义,
 * ③草案 C2 后独立保留(D7 的可见性规则不动)。
 */
val ChatBubbleCluster.showsMeta: Boolean get() = !tightBottom

/** 是否收尾角。③草案 C2:只有组内最新一条([ChatBubbleCluster.Bottom])在对齐侧底角收 [MessagingBubble.tailCorner]。 */
internal val ChatBubbleCluster.hasTailCorner: Boolean
    get() = this == ChatBubbleCluster.Bottom

/**
 * 气泡形状的单一真相(③草案 C2):基线全圆([MessagingCorner.bubble]);只有
 * [ChatBubbleCluster.Bottom] 在对齐侧的**底角**收到 [MessagingBubble.tailCorner],
 * 其余三角保持基线圆角——`Top`/`Middle` 不再收紧任何角。
 * 由 [ChatBubbleCore] 与浮层预览共用,调用点交不进第二份形状真相。
 */
internal fun chatBubbleShape(outgoing: Boolean, cluster: ChatBubbleCluster): Shape {
    val base = MessagingCorner.bubble
    val tail = MessagingBubble.tailCorner
    return RoundedCornerShape(
        topStart = base,
        topEnd = base,
        bottomStart = if (cluster.hasTailCorner && !outgoing) tail else base,
        bottomEnd = if (cluster.hasTailCorner && outgoing) tail else base,
    )
}

/**
 * 气泡本体的「三层原语」核(③草案 §3.1/§3.3):方向色、聚簇形状、宽度上限、内容列的
 * 上下 8dp 与底部垫高。**无手势、无选中语义**——手势层住满宽行容器(调用点
 * [ChatBubble] 的 Box),浮层预览复用本核时同样不带指针面。
 *
 * 内容列无 `verticalArrangement`:分区间隙由各自的顶距表达(③ §5.2 既有决定,避免双算);
 * 底部垫高([MessagingBubble.bottomLift] / [MessagingBubble.bottomLiftClustered])由本核
 * 追加为最后一元素——它按聚簇派生,调用点交不进第三份真相。
 */
@Composable
internal fun ChatBubbleCore(
    outgoing: Boolean,
    cluster: ChatBubbleCluster,
    modifier: Modifier = Modifier,
    border: BorderStroke? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val cap = LocalConfiguration.current.screenWidthDp.dp * MessagingBubble.maxWidthFraction
    Surface(
        modifier = modifier.widthIn(max = cap),
        shape = chatBubbleShape(outgoing = outgoing, cluster = cluster),
        color = if (outgoing) {
            MaterialTheme.colorScheme.primaryContainer
        } else {
            MaterialTheme.colorScheme.surfaceVariant
        },
        border = border,
    ) {
        Column(
            modifier = Modifier
                .padding(top = MessagingSpacing.s, bottom = MessagingSpacing.s),
            content = {
                content()
                // 底部垫高(③草案 §3.1):组末/隔离 4dp,组内 2dp——内容区 8dp 之外的呼吸层。
                Spacer(
                    modifier = Modifier.height(
                        if (cluster.tightBottom) MessagingBubble.bottomLiftClustered else MessagingBubble.bottomLift,
                    ),
                )
            },
        )
    }
}

/**
 * 会话页的一条气泡(规格 ③草案 §3)。
 *
 * 手势层住**满宽行容器**(③草案 §3.1,PT-B7 实测:长按文本/空侧坐标都可达父级手势层),
 * `selected` 语义与 [modifier] 留在**气泡本体**上——所以 `modifier` 上的 TestTag 只存在于
 * unmerged 语义树,查询一律 `useUnmergedTree = true`(PT-B9:tag 不上收、`selected` 上收);
 * 语义合并后整行是同一个可点面(单击/长按的真值表 = ③ §8.1,归口在调用点)。
 *
 * @param outgoing 唯一的方向真相——对齐侧、container 色、尾角在哪一侧都由它派生(I-2)。
 *   不是 bool 开关"选颜色用",而是"这一条是谁发的"。
 * @param onLongClick **无默认值**:长按出浮层是本组件存在的理由,不给就编译不过。
 *   长按触觉归调用点的长按归口(③草案 §3.2:触觉只发一次;本票不新增触觉面)。
 * @param onClick 有默认值 `{}`:非多选态下单击本就没动作(①§9.1"tap 行为维持现状")。
 * @param selected 选中态。它单向驱动两处——语义 `selected` 与描边存在性(I-4);
 *   描边**不加底色**,因为入向 container 恰是会话列表的选中色,同色不可辨(D9)。
 * @param cluster 聚簇位置。`Isolated` 档的几何**等于**现网(I-5):四角仍 12dp、无描边。
 * @param modifier 挂在**气泡本体**上,不是行容器——满宽与手势由组件持有。
 * @param content `ColumnScope`:调用点在里面写各分区(附件/正文/状态/meta),
 *   分区顶距用 [MessagingBubble.sectionGap](首个分区贴内容区不取)、正文左右
 *   [MessagingBubble.bodyPaddingH]。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ChatBubble(
    outgoing: Boolean,
    onLongClick: () -> Unit,
    modifier: Modifier = Modifier,
    onClick: () -> Unit = {},
    selected: Boolean = false,
    cluster: ChatBubbleCluster = ChatBubbleCluster.Isolated,
    content: @Composable ColumnScope.() -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .combinedClickable(onClick = onClick, onLongClick = onLongClick),
    ) {
        ChatBubbleCore(
            outgoing = outgoing,
            cluster = cluster,
            modifier = modifier
                .align(if (outgoing) Alignment.CenterEnd else Alignment.CenterStart)
                .semantics { this.selected = selected },
            border = if (selected) {
                BorderStroke(MessagingBubble.selectionStroke, MaterialTheme.colorScheme.primary)
            } else {
                null
            },
            content = content,
        )
    }
}
