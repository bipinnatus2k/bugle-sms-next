package dev.bipinnatus.messaging.core.domain

/**
 * 会话消息窗口的请求形状(会话页移植 14 票;语义锚 =
 * 上游 `ConversationMessagesWindowRequest`)。
 *
 * 与分页流([ConversationRepository.observeMessagesPaged])并存的第二条读路径:
 * 会话页的滚动/跳转按"固定窗口重查"建模,而不是无限增长的 paging 页链。
 */
sealed interface MessageWindowRequest {

    /** 最新 [size] 条消息。 */
    data class Newest(
        val size: Int,
    ) : MessageWindowRequest

    /**
     * 以 [position] 为锚:含锚及其更早在内至多 [olderSize] 条,锚之后至多 [newerSize] 条。
     * 锚消息被删除后窗口仍按 (received_timestamp, _id) 键位保持不动。
     */
    data class Around(
        val position: MessageStreamOrder,
        val olderSize: Int,
        val newerSize: Int,
    ) : MessageWindowRequest
}

/**
 * 一次窗口查询的结果(会话页移植 14 票;语义锚 = 上游 `ConversationMessagesWindow`)。
 *
 * [messages] 恒为**旧→新**排序(渲染侧列表方向 + 日期分隔的输入序)。
 *
 * [hasOlder]/[hasNewer] 是**证明值**而非推断:实现按 `size + 1` 多取一行再丢弃,
 * 所以"窗口恰好装满"永远不等于"还有更多"。
 *
 * [latestMessage] 只在窗口未覆盖到最新消息时给出(用于区分"窗口移动"与"真来新消息"),
 * 此时它是会话当前最新的一条;窗口已覆盖最新时为 null。
 */
data class MessageWindow(
    val request: MessageWindowRequest,
    val messages: List<Message>,
    val hasOlder: Boolean,
    val hasNewer: Boolean = false,
    val latestMessage: Message? = null,
)
