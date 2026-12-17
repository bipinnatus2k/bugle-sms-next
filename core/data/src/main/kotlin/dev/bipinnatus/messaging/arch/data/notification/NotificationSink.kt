package dev.bipinnatus.messaging.arch.data.notification

/** One message line for MessagingStyle rendering. */
data class NotificationMessage(
    val sender: String?,
    val text: String,
    val timestamp: Long,
)

/** Platform-neutral rendered notification consumed by the app's NotificationSink adapter. */
data class RenderedNotification(
    val tag: String,
    val id: Int,
    val conversationId: Long? = null,
    val title: String,
    val lines: List<String>,
    val summary: Boolean = false,
    val redacted: Boolean = false,
    /** Message ids included in this render; lets diagnostics/trace assertions map alerts to messages. */
    val messageIds: List<Long> = emptyList(),
    /** Message ids that caused this post to alert (empty for silent posts). */
    val alertMessageIds: List<Long> = emptyList(),
    /** Structured content for MessagingStyle; empty for summary/error/redacted renders. */
    val messages: List<NotificationMessage> = emptyList(),
)

/**
 * Thin system facade. The publisher only ever posts/cancels individual keys, never
 * cancel-all; [activeKeys] represents the shade as last observed (at least-once rebuild).
 */
interface NotificationSink {
    fun post(notification: RenderedNotification, alert: Boolean)
    fun cancel(tag: String, id: Int)
    fun activeKeys(): Set<Pair<String, Int>>
    fun isEnabled(): Boolean = true
}
