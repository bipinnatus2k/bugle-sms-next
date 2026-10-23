package dev.bipinnatus.messaging.core.chatui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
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

    /** 同簇最上(最旧)的一条:下缘收紧。 */
    Top,

    /** 同簇中间一条:上下都收紧。 */
    Middle,

    /** 同簇最下(最新)的一条:上缘收紧。 */
    Bottom,
}

/**
 * 上缘是否收紧。只有本模块的角组装读它,故 internal。
 *
 * 档名要写全(`ChatBubbleCluster.Middle`):enum 条目只在枚举体内部是隐式可见的名字,
 * 文件级扩展属性里裸 `Middle` 编译不过(③ §6.1 的逐字代码此处需要更正,实测见交付报告)。
 */
internal val ChatBubbleCluster.tightTop: Boolean
    get() = this == ChatBubbleCluster.Middle || this == ChatBubbleCluster.Bottom

/** 下缘是否收紧(= 与更新一条同簇)。 */
val ChatBubbleCluster.tightBottom: Boolean
    get() = this == ChatBubbleCluster.Middle || this == ChatBubbleCluster.Top

/**
 * 是否显示 meta 区段(时间 + SIM 卡号)。聚簇抑制的唯一真相:
 * 与更新一条同簇(下缘收紧)时整段不显示——旧 ConversationMessageView 的抑制语义。
 */
val ChatBubbleCluster.showsMeta: Boolean get() = !tightBottom

/**
 * 会话页的一条气泡(规格 ③ §5)。
 *
 * 它取代现网手写在 `ConversationScreen.kt` 里的那一套:方向、聚簇角、宽度上限、选中描边
 * 全部由 [outgoing] / [cluster] / [MessagingBubble] 令牌推导,调用点交不进第二份真相(I-2/I-3/I-4)。
 *
 * **正文不再包 `SelectionContainer`**(D1):§3.1 实测容器在场时长按永远到不了指针栈,
 * 自由复制整体搬进气泡长按出的浮层(见 [ChatBubbleActionOverlay])。
 *
 * @param outgoing 唯一的方向真相——对齐侧、container 色、尾角在哪一侧都由它派生(I-2)。
 *   不是 bool 开关"选颜色用",而是"这一条是谁发的"。
 * @param onLongClick **无默认值**:长按出浮层是本组件存在的理由,不给就编译不过。
 * @param onClick 有默认值 `{}`:非多选态下单击本就没动作(①§9.1"tap 行为维持现状")。
 * @param selected 选中态。它单向驱动两处——语义 `selected` 与描边存在性(I-4);
 *   描边**不加底色**,因为入向 container 恰是会话列表的选中色,同色不可辨(D9)。
 * @param cluster 聚簇位置。`Isolated` 档的几何**等于**现网(I-5):四角仍 12dp、无描边。
 * @param modifier 挂在**气泡本体 `Surface`** 上,不是行容器——满宽由组件持有。
 *   所以调用点写 `modifier = Modifier.testTag("message_bubble")` 打到的就是气泡本身。
 * @param content `ColumnScope`:调用点要在里面写 `Modifier.align(Alignment.End)` 摆 meta 行。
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
    val inner = MessagingCorner.bubbleClustered
    val body = MessagingCorner.bubble
    val shape = RoundedCornerShape(
        topStart = if (cluster.tightTop && !outgoing) inner else body,
        topEnd = if (cluster.tightTop && outgoing) inner else body,
        bottomStart = if (cluster.tightBottom && !outgoing) inner else body,
        bottomEnd = if (cluster.tightBottom && outgoing) inner else body,
    )
    val cap = LocalConfiguration.current.screenWidthDp.dp * MessagingBubble.maxWidthFraction
    Box(modifier = Modifier.fillMaxWidth()) {
        Surface(
            modifier = modifier
                .align(if (outgoing) Alignment.CenterEnd else Alignment.CenterStart)
                .widthIn(max = cap)
                .combinedClickable(onClick = onClick, onLongClick = onLongClick)
                .semantics { this.selected = selected },
            shape = shape,
            color = if (outgoing) {
                MaterialTheme.colorScheme.primaryContainer
            } else {
                MaterialTheme.colorScheme.surfaceVariant
            },
            border = if (selected) {
                BorderStroke(MessagingBubble.selectionStroke, MaterialTheme.colorScheme.primary)
            } else {
                null
            },
        ) {
            Column(modifier = Modifier.padding(MessagingSpacing.s), content = content)
        }
    }
}
