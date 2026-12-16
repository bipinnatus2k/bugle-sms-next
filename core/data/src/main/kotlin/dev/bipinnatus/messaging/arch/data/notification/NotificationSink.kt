package dev.bipinnatus.messaging.arch.data.notification

/** Platform-neutral rendered notification consumed by the app's NotificationSink adapter. */
data class RenderedNotification(
    val tag: String,
    val id: Int,
    val conversationId: Long? = null,
    val title: String,
    val lines: List<String>,
    val summary: Boolean = false,
    val redacted: Boolean = false,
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
