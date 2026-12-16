package dev.bipinnatus.messaging.arch.model

/** One unread-eligible row joined with its persistent notification ledger. */
data class NotificationRow(
    val messageId: Long,
    val conversationId: Long,
    val conversationTitle: String,
    val text: String,
    val sender: String?,
    val receivedTimestamp: Long,
    val read: Boolean,
    val seen: Boolean,
    val suppressedAlert: Boolean,
    val intercepted: Boolean,
    val alertedAt: Long? = null,
    val dismissedAt: Long? = null,
)

data class ConversationNotificationDecision(
    val conversationId: Long,
    /** Presence in the shade: at least one eligible unread, non-dismissed row. */
    val visible: Boolean,
    /** Message ids that are part of the notification content. */
    val contentMessageIds: List<Long>,
    /** Message ids that still need one alert (never alerted, unseen, not suppressed). */
    val alertMessageIds: Set<Long>,
) {
    val shouldAlert: Boolean get() = visible && alertMessageIds.isNotEmpty()
}

/**
 * Pure notification projection policy:
 *  - presence is derived from unread rows + dismissal ledger (at-least-once rebuildable);
 *  - alert is derived from the alerted_at ledger (at-most-once).
 */
object NotificationPolicy {
    fun evaluate(
        rows: List<NotificationRow>,
        cutoffMillis: Long,
        focusedConversationId: Long? = null,
    ): Map<Long, ConversationNotificationDecision> {
        val eligible = rows.filter { !it.intercepted && !it.read && it.receivedTimestamp >= cutoffMillis }
        val byConversation = eligible.groupBy { it.conversationId }
        return byConversation.mapValues { (convId, all) ->
            val nonDismissed = all.filter { it.dismissedAt == null }
            val visible = nonDismissed.isNotEmpty()
            val alertable = if (convId == focusedConversationId) {
                emptySet()
            } else {
                nonDismissed
                    .filter { !it.seen && !it.suppressedAlert && it.alertedAt == null }
                    .map { it.messageId }
                    .toSet()
            }
            ConversationNotificationDecision(
                conversationId = convId,
                visible = visible,
                contentMessageIds = all.sortedWith(compareBy({ it.receivedTimestamp }, { it.messageId }))
                    .map { it.messageId },
                alertMessageIds = alertable,
            )
        }
    }

    /** Failure notification is alert-worthy only for failure epochs newer than the ledger. */
    fun failureAlertRequired(failureEpoch: Int, failureAlertedEpoch: Int?, suppressed: Boolean): Boolean =
        !suppressed && failureEpoch > (failureAlertedEpoch ?: 0)
}
