package dev.bipinnatus.messaging.arch.data.notification

import androidx.room.withTransaction
import dev.bipinnatus.messaging.arch.data.db.NotificationDao
import dev.bipinnatus.messaging.arch.data.db.ValidationDatabase
import dev.bipinnatus.messaging.arch.data.store.concatenatedText
import dev.bipinnatus.messaging.arch.model.EngineClock
import dev.bipinnatus.messaging.arch.model.LockState
import dev.bipinnatus.messaging.arch.model.NotificationPolicy
import dev.bipinnatus.messaging.arch.model.NotificationRow
import dev.bipinnatus.messaging.arch.model.PlatformSnapshot
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Projection of DB state onto the notification shade:
 *  - presence is at-least-once: every reconcile re-derives the desired set from Room and
 *    posts whatever is missing/changed (so a restart with an empty shade rebuilds silently);
 *  - alert is at-most-once: alerted_at is committed write-ahead before an alerting post;
 *    a crash in between only loses the alert, never duplicates it.
 *
 * One publisher instance serializes all mutations through a [Mutex]. Reconcile diffs on
 * stable keys and never calls cancel-all.
 */
class NotificationPublisher(
    private val db: ValidationDatabase,
    private val clock: EngineClock,
    private val sink: NotificationSink,
    /** Test hook fired after the alerted_at write-ahead commit and before an alerting post. */
    private val beforeAlertPost: (() -> Unit)? = null,
) {
    private val dao: NotificationDao = db.notificationDao()
    private val mutex = Mutex()
    private val lastSignatures = mutableMapOf<Long, String>()
    private var lastSummarySignature: String? = null
    private var lastErrorSignature: String? = null

    suspend fun reconcile(snapshot: PlatformSnapshot) {
        mutex.withLock {
            if (!sink.isEnabled()) return
            val now = clock.nowMillis()
            val cutoff = now - MAX_AGE_MS
            val activeKeys = sink.activeKeys().toMutableSet()

            val dbRows = dao.unreadRows(cutoff)
            val partsByMessage = if (dbRows.isEmpty()) {
                emptyMap()
            } else {
                dao.partsFor(dbRows.map { it.messageId }).groupBy { it.messageId }
            }
            val rows = dbRows.map { row ->
                val text = concatenatedText(partsByMessage[row.messageId].orEmpty()) ?: "(multimedia)"
                NotificationRow(
                    messageId = row.messageId,
                    conversationId = row.conversationId,
                    conversationTitle = row.conversationTitle,
                    text = text,
                    sender = row.sender,
                    receivedTimestamp = row.receivedTimestamp,
                    read = row.readInt != 0,
                    seen = row.seenInt != 0,
                    suppressedAlert = row.suppressAlertInt != 0,
                    intercepted = row.interceptedInt != 0,
                    alertedAt = row.alertedAt,
                    dismissedAt = row.dismissedAt,
                )
            }
            val decisions = NotificationPolicy.evaluate(rows, cutoff, snapshot.focusedConversationId)
            val desired = decisions.values.filter { it.visible }.sortedBy { it.conversationId }
            val rowsById = rows.associateBy { it.messageId }
            val titlesByConversation = rows.associate { it.conversationId to it.conversationTitle }

            for (decision in desired) {
                val conversationId = decision.conversationId
                val key = MESSAGES_TAG to conversationId.toInt()
                val redacted = snapshot.lockState == LockState.LOCKED
                val lines = if (redacted) {
                    listOf("内容已隐藏")
                } else {
                    decision.contentMessageIds.mapNotNull { messageId ->
                        val row = rowsById[messageId] ?: return@mapNotNull null
                        row.sender?.let { "$it: ${row.text}" } ?: row.text
                    }
                }
                val messages: List<NotificationMessage> = if (redacted) {
                    emptyList()
                } else {
                    decision.contentMessageIds.mapNotNull { messageId ->
                        val row = rowsById[messageId] ?: return@mapNotNull null
                        NotificationMessage(
                            sender = row.sender,
                            text = row.text,
                            timestamp = row.receivedTimestamp,
                        )
                    }
                }
                val title = if (redacted) "新消息" else (titlesByConversation[conversationId] ?: "")
                val signature = "$redacted|$title|${decision.contentMessageIds.joinToString(",")}"
                val notification = RenderedNotification(
                    tag = MESSAGES_TAG,
                    id = conversationId.toInt(),
                    conversationId = conversationId,
                    title = title,
                    lines = lines,
                    summary = false,
                    redacted = redacted,
                    messageIds = decision.contentMessageIds,
                    alertMessageIds = if (decision.shouldAlert) decision.alertMessageIds.toList() else emptyList(),
                    messages = messages,
                )
                val needsPost = key !in activeKeys ||
                    lastSignatures[conversationId] != signature ||
                    decision.shouldAlert
                if (!needsPost) continue

                if (decision.shouldAlert) {
                    db.withTransaction {
                        for (messageId in decision.alertMessageIds) {
                            dao.ensureLedger(messageId)
                            dao.markAlerted(messageId, now)
                        }
                    }
                    beforeAlertPost?.invoke()
                    sink.post(notification, alert = true)
                } else {
                    sink.post(notification, alert = false)
                }
                activeKeys.add(key)
                lastSignatures[conversationId] = signature
            }

            val desiredIds = desired.map { it.conversationId.toInt() }.toSet()
            val desiredLongIds = desired.map { it.conversationId }.toSet()
            val staleKeys = activeKeys.filter { (tag, id) ->
                tag == MESSAGES_TAG && id != SUMMARY_ID && id !in desiredIds
            }
            for ((tag, id) in staleKeys) {
                sink.cancel(tag, id)
                activeKeys.remove(tag to id)
                lastSignatures.remove(id.toLong())
            }
            lastSignatures.keys.retainAll(desiredLongIds)

            updateSummary(desired.size, activeKeys)
            updateFailures(snapshot, activeKeys)
        }
    }

    /**
     * Records the dismissal watermark for every unread incoming message of [conversationId]
     * without touching `messages.read`. The caller is expected to call [reconcile] afterwards
     * to cancel the notification; a message newer than the dismissal resurfaces visibly.
     */
    suspend fun dismissConversation(conversationId: Long) {
        mutex.withLock {
            if (!sink.isEnabled()) return
            val ids = dao.unreadIncomingIds(conversationId)
            if (ids.isEmpty()) return
            val now = clock.nowMillis()
            db.withTransaction {
                for (id in ids) {
                    dao.ensureLedger(id)
                    dao.markDismissed(id, now)
                }
            }
        }
    }

    /** Marks every currently visible unread incoming row dismissed (group summary swipe). */
    suspend fun dismissAllConversations() {
        mutex.withLock {
            if (!sink.isEnabled()) return
            val now = clock.nowMillis()
            val rows = dao.unreadRows(now - MAX_AGE_MS)
            if (rows.isEmpty()) return
            db.withTransaction {
                for (row in rows) {
                    dao.ensureLedger(row.messageId)
                    dao.markDismissed(row.messageId, now)
                }
            }
        }
    }

    private fun updateSummary(count: Int, activeKeys: MutableSet<Pair<String, Int>>) {
        val summaryKey = MESSAGES_TAG to SUMMARY_ID
        if (count > 1) {
            val signature = count.toString()
            if (summaryKey !in activeKeys || lastSummarySignature != signature) {
                sink.post(
                    RenderedNotification(
                        tag = MESSAGES_TAG,
                        id = SUMMARY_ID,
                        conversationId = null,
                        title = "Messages",
                        lines = listOf(count.toString()),
                        summary = true,
                        redacted = false,
                    ),
                    alert = false,
                )
                activeKeys.add(summaryKey)
                lastSummarySignature = signature
            }
        } else {
            if (summaryKey in activeKeys) {
                sink.cancel(MESSAGES_TAG, SUMMARY_ID)
                activeKeys.remove(summaryKey)
            }
            lastSummarySignature = null
        }
    }

    private suspend fun updateFailures(
        snapshot: PlatformSnapshot,
        activeKeys: MutableSet<Pair<String, Int>>,
    ) {
        val failed = dao.failedRows()
        val errorKey = ERROR_TAG to ERROR_ID
        if (failed.isEmpty()) {
            if (errorKey in activeKeys) {
                sink.cancel(ERROR_TAG, ERROR_ID)
                activeKeys.remove(errorKey)
            }
            lastErrorSignature = null
            return
        }

        val lines = failed.map { row -> "${row.conversationTitle}: ${row.reason ?: "failed"}" }
        val signature = failed.joinToString("|") { row ->
            "${row.messageId}:${row.failureEpoch}:${row.reason ?: "failed"}"
        }
        val alertWorthy = failed.filter { row ->
            NotificationPolicy.failureAlertRequired(
                failureEpoch = row.failureEpoch,
                failureAlertedEpoch = row.failureAlertedEpoch,
                suppressed = snapshot.focusedConversationId == row.conversationId,
            )
        }
        val shouldAlert = alertWorthy.isNotEmpty()
        val needsPost = errorKey !in activeKeys || lastErrorSignature != signature || shouldAlert
        if (!needsPost) return

        val notification = RenderedNotification(
            tag = ERROR_TAG,
            id = ERROR_ID,
            conversationId = null,
            title = "Messages not sent",
            lines = lines,
            summary = false,
            redacted = false,
            messageIds = failed.map { it.messageId },
            alertMessageIds = if (shouldAlert) alertWorthy.map { it.messageId } else emptyList(),
        )
        if (shouldAlert) {
            db.withTransaction {
                for (row in alertWorthy) {
                    dao.ensureLedger(row.messageId)
                    dao.markFailureAlerted(row.messageId, row.failureEpoch)
                }
            }
            beforeAlertPost?.invoke()
            sink.post(notification, alert = true)
        } else {
            sink.post(notification, alert = false)
        }
        activeKeys.add(errorKey)
        lastErrorSignature = signature
    }

    companion object {
        const val MESSAGES_TAG = "messages"
        const val SUMMARY_ID = 0
        const val ERROR_TAG = "error"
        const val ERROR_ID = 1
        const val MAX_AGE_MS = 3L * 24 * 60 * 60 * 1000
    }
}
