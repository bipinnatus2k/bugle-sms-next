package dev.bipinnatus.messaging.arch.data.notification

import dev.bipinnatus.messaging.arch.data.store.IngestOutcome
import dev.bipinnatus.messaging.arch.data.store.IncomingSms
import dev.bipinnatus.messaging.arch.data.store.MessageStore
import dev.bipinnatus.messaging.arch.model.EngineClock
import dev.bipinnatus.messaging.arch.model.LockState
import dev.bipinnatus.messaging.arch.model.PlatformSnapshot

const val BASE_TIME = 1_700_000_000_000L

class TestClock(var now: Long = BASE_TIME) : EngineClock {
    override fun nowMillis(): Long = now
}

data class PostRecord(val notification: RenderedNotification, val alert: Boolean)

data class CancelRecord(val tag: String, val id: Int)

/** Test double for the platform shade: records every post/cancel and tracks active keys. */
class FakeSink(var enabled: Boolean = true) : NotificationSink {
    private val active = LinkedHashMap<Pair<String, Int>, RenderedNotification>()
    val posts = mutableListOf<PostRecord>()
    val cancels = mutableListOf<CancelRecord>()

    override fun post(notification: RenderedNotification, alert: Boolean) {
        posts += PostRecord(notification, alert)
        active[notification.tag to notification.id] = notification
    }

    override fun cancel(tag: String, id: Int) {
        cancels += CancelRecord(tag, id)
        active.remove(tag to id)
    }

    override fun activeKeys(): Set<Pair<String, Int>> = active.keys.toSet()

    override fun isEnabled(): Boolean = enabled

    /** Simulates a reboot/process restart clearing the shade while the DB stays intact. */
    fun clearShade() {
        active.clear()
    }

    fun activeNotification(tag: String, id: Int): RenderedNotification? = active[tag to id]

    fun alertPosts(): List<PostRecord> = posts.filter { it.alert }

    fun postsFor(id: Int): List<PostRecord> = posts.filter { it.notification.id == id }

    fun alertPostsFor(id: Int): List<PostRecord> =
        posts.filter { it.alert && it.notification.id == id }

    fun cancelsFor(tag: String, id: Int): List<CancelRecord> =
        cancels.filter { it.tag == tag && it.id == id }
}

suspend fun seedIncoming(
    store: MessageStore,
    threadId: Long,
    sender: String,
    body: String,
    receivedAt: Long,
    uri: String,
    intercepted: Boolean = false,
    suppressAlert: Boolean = false,
): IngestOutcome = store.ingestIncoming(
    IncomingSms(
        threadId = threadId,
        sender = sender,
        body = body,
        receivedAt = receivedAt,
        subId = 1,
        uri = uri,
        intercepted = intercepted,
        suppressAlert = suppressAlert,
    ),
)

fun unlocked(focusedConversationId: Long? = null): PlatformSnapshot =
    PlatformSnapshot(lockState = LockState.UNLOCKED, focusedConversationId = focusedConversationId)

fun locked(focusedConversationId: Long? = null): PlatformSnapshot =
    PlatformSnapshot(lockState = LockState.LOCKED, focusedConversationId = focusedConversationId)
