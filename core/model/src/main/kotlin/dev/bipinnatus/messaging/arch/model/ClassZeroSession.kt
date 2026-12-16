package dev.bipinnatus.messaging.arch.model

/** A Class 0 (flash) SMS waiting to be shown/saved/discarded. */
data class ClassZeroMessage(
    val id: Long,
    val sender: String,
    val body: String,
    val receivedAt: Long,
    val subId: Int,
    val uri: String,
)

sealed interface ClassZeroEvent {
    data class Show(val message: ClassZeroMessage) : ClassZeroEvent
    data class AutoSaved(val message: ClassZeroMessage) : ClassZeroEvent
}

/**
 * Pure Class 0 session state machine: FIFO queue, one visible message, 5 minute
 * auto-save timer (legacy DEFAULT_TIMER). Saving/discarding advances to the next message.
 */
class ClassZeroSession(
    private val autoSaveMs: Long = DEFAULT_AUTO_SAVE_MS,
) {
    private val queue = ArrayDeque<ClassZeroMessage>()
    private var current: ClassZeroMessage? = null
    private var timerDeadline: Long = 0L

    val visible: ClassZeroMessage? get() = current
    val queued: List<ClassZeroMessage> get() = queue.toList()
    val autoSaveAt: Long? get() = if (current == null) null else timerDeadline

    /** Enqueue an arriving message; emits Show if nothing was visible. */
    fun enqueue(message: ClassZeroMessage, now: Long): List<ClassZeroEvent> {
        if (current == null) {
            current = message
            timerDeadline = now + autoSaveMs
            return listOf(ClassZeroEvent.Show(message))
        }
        queue.addLast(message)
        return emptyList()
    }

    /** User pressed Save for the visible message: caller persists it, then advances. */
    fun userSaved(now: Long): List<ClassZeroEvent> = advance(now)

    /** User pressed Cancel/Discard: drop visible message and advance. */
    fun discard(now: Long): List<ClassZeroEvent> = advance(now)

    /** Advance timer; if expired, emit AutoSaved for the visible message then show next. */
    fun tick(now: Long): List<ClassZeroEvent> {
        val shown = current ?: return emptyList()
        if (now < timerDeadline) return emptyList()
        val events = ArrayList<ClassZeroEvent>()
        events.add(ClassZeroEvent.AutoSaved(shown))
        current = null
        timerDeadline = 0L
        events.addAll(showNext(now))
        return events
    }

    private fun advance(now: Long): List<ClassZeroEvent> {
        current = null
        timerDeadline = 0L
        return showNext(now)
    }

    private fun showNext(now: Long): List<ClassZeroEvent> {
        val next = queue.removeFirstOrNull() ?: return emptyList()
        current = next
        timerDeadline = now + autoSaveMs
        return listOf(ClassZeroEvent.Show(next))
    }

    companion object {
        const val DEFAULT_AUTO_SAVE_MS: Long = 5L * 60L * 1000L
    }
}
