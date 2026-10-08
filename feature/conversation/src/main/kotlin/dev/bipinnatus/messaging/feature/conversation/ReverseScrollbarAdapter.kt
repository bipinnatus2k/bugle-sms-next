package dev.bipinnatus.messaging.feature.conversation

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import io.github.oikvpqya.compose.fastscroller.ScrollbarAdapter
import io.github.oikvpqya.compose.fastscroller.rememberScrollbarAdapter

/**
 * reverseLayout 懒列表的快滚条适配器(方向翻转包装;S10/T10.2 快滚条方向修复)。
 *
 * fastscroller 0.3.x 的 LazyListScrollbarAdapter 以"布局起点"度量 scrollOffset——
 * reverseLayout 起点在视觉**底部**(DESC 消息流的最新端),进度从底往上长;而
 * VerticalScrollbar 的 thumb 从**顶**往下画,两轴方向相反(旧现象:消息流反向、
 * 快滚条正向,拖拽滚动位置与列表内容对不上)。本包装把进度轴翻转为"从顶(最旧端)
 * 度量":scrollOffset = max − delegate.scrollOffset,scrollTo 同取反。
 *
 * thumb 尺寸/位置的稳定性不靠本类(靠 enablePlaceholders=true,见
 * RoomConversationRepository.observeMessagesPaged):行总数 = 全量行数后,
 * delegate.contentSize 恒定,thumb 不再随分页加载进度重算漂移;快滚跳转由
 * jumpThreshold + Room getRefreshKey 环绕落点装载。
 */
internal class ReverseScrollbarAdapter(
    private val delegate: ScrollbarAdapter,
) : ScrollbarAdapter {
    // maxScrollOffset 沿用接口默认实现((contentSize − viewportSize).coerceAtLeast(0))。

    override val scrollOffset: Double
        get() = maxScrollOffset - delegate.scrollOffset

    override val contentSize: Double
        get() = delegate.contentSize

    override val viewportSize: Double
        get() = delegate.viewportSize

    override suspend fun scrollTo(scrollOffset: Double) {
        delegate.scrollTo(maxScrollOffset - scrollOffset)
    }
}

/** [ReverseScrollbarAdapter] 的 remember 面(委托适配器随 [listState] 记忆)。 */
@Composable
internal fun rememberReverseScrollbarAdapter(listState: LazyListState): ScrollbarAdapter {
    val delegate = rememberScrollbarAdapter(listState)
    return remember(delegate) { ReverseScrollbarAdapter(delegate) }
}
