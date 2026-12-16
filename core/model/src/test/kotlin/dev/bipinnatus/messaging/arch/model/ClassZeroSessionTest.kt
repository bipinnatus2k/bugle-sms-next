package dev.bipinnatus.messaging.arch.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ClassZeroSessionTest {

    private fun message(id: Long, body: String = "body-$id") = ClassZeroMessage(
        id = id,
        sender = "+1555000$id",
        body = body,
        receivedAt = 0L,
        subId = 1,
        uri = "content://sms/$id",
    )

    @Test
    fun enqueueFirst_emitsShowAndStartsAutoSaveTimer() {
        val session = ClassZeroSession()
        val first = message(1L)
        val now = 1_000_000L

        val events = session.enqueue(first, now)

        assertEquals(listOf(ClassZeroEvent.Show(first)), events)
        assertEquals(first, session.visible)
        assertTrue(session.queued.isEmpty())
        assertEquals(now + ClassZeroSession.DEFAULT_AUTO_SAVE_MS, session.autoSaveAt)
        assertEquals(5L * 60L * 1000L, ClassZeroSession.DEFAULT_AUTO_SAVE_MS)
    }

    @Test
    fun enqueueSecondWhileFirstVisible_queuesWithoutEvents() {
        val session = ClassZeroSession()
        val first = message(1L)
        val second = message(2L)
        val now = 1_000L
        session.enqueue(first, now)

        val events = session.enqueue(second, now + 1_000L)

        assertTrue(events.isEmpty())
        assertEquals(first, session.visible)
        assertEquals(listOf(second), session.queued)
        assertEquals(now + ClassZeroSession.DEFAULT_AUTO_SAVE_MS, session.autoSaveAt)
    }

    @Test
    fun tickBeforeDeadline_returnsEmpty() {
        val session = ClassZeroSession()
        val first = message(1L)
        val now = 1_000L
        session.enqueue(first, now)
        val deadline = now + ClassZeroSession.DEFAULT_AUTO_SAVE_MS

        val events = session.tick(deadline - 1L)

        assertTrue(events.isEmpty())
        assertEquals(first, session.visible)
        assertEquals(deadline, session.autoSaveAt)
    }

    @Test
    fun tickAtDeadline_autoSavesFirstAndShowsSecond() {
        val session = ClassZeroSession()
        val first = message(1L)
        val second = message(2L)
        val now = 1_000L
        session.enqueue(first, now)
        session.enqueue(second, now + 1_000L)
        val deadline = now + ClassZeroSession.DEFAULT_AUTO_SAVE_MS

        val events = session.tick(deadline)

        assertEquals(
            listOf<ClassZeroEvent>(
                ClassZeroEvent.AutoSaved(first),
                ClassZeroEvent.Show(second),
            ),
            events,
        )
        assertEquals(second, session.visible)
        assertTrue(session.queued.isEmpty())
        assertEquals(deadline + ClassZeroSession.DEFAULT_AUTO_SAVE_MS, session.autoSaveAt)
    }

    @Test
    fun userSaved_advancesToNextQueuedMessage() {
        val session = ClassZeroSession()
        val first = message(1L)
        val second = message(2L)
        val now = 1_000L
        session.enqueue(first, now)
        session.enqueue(second, now + 500L)
        val savedAt = now + 2_000L

        val events = session.userSaved(savedAt)

        assertEquals(listOf<ClassZeroEvent>(ClassZeroEvent.Show(second)), events)
        assertEquals(second, session.visible)
        assertTrue(session.queued.isEmpty())
        assertEquals(savedAt + ClassZeroSession.DEFAULT_AUTO_SAVE_MS, session.autoSaveAt)
    }

    @Test
    fun discard_dropsVisibleMessageAndShowsNext() {
        val session = ClassZeroSession()
        val first = message(1L)
        val second = message(2L)
        val now = 1_000L
        session.enqueue(first, now)
        session.enqueue(second, now + 500L)
        val discardedAt = now + 2_000L

        val events = session.discard(discardedAt)

        assertEquals(listOf<ClassZeroEvent>(ClassZeroEvent.Show(second)), events)
        assertEquals(second, session.visible)
        assertTrue(session.queued.isEmpty())
        assertEquals(discardedAt + ClassZeroSession.DEFAULT_AUTO_SAVE_MS, session.autoSaveAt)
    }

    @Test
    fun savingLastMessage_returnsEmptyAndClearsVisible() {
        val session = ClassZeroSession()
        val only = message(1L)
        session.enqueue(only, 1_000L)

        val events = session.userSaved(2_000L)

        assertTrue(events.isEmpty())
        assertNull(session.visible)
        assertTrue(session.queued.isEmpty())
        assertNull(session.autoSaveAt)
    }

    @Test
    fun discardingLastMessage_returnsEmptyAndClearsVisible() {
        val session = ClassZeroSession()
        val only = message(1L)
        session.enqueue(only, 1_000L)

        val events = session.discard(2_000L)

        assertTrue(events.isEmpty())
        assertNull(session.visible)
        assertTrue(session.queued.isEmpty())
        assertNull(session.autoSaveAt)
    }

    @Test
    fun queueIsFifoAcrossThreeMessages() {
        val session = ClassZeroSession()
        val first = message(1L)
        val second = message(2L)
        val third = message(3L)
        val now = 1_000L
        val deadline = now + ClassZeroSession.DEFAULT_AUTO_SAVE_MS

        assertEquals(listOf<ClassZeroEvent>(ClassZeroEvent.Show(first)), session.enqueue(first, now))
        assertTrue(session.enqueue(second, now + 10L).isEmpty())
        assertTrue(session.enqueue(third, now + 20L).isEmpty())
        assertEquals(listOf(second, third), session.queued)

        val tickEvents = session.tick(deadline)
        assertEquals(
            listOf<ClassZeroEvent>(
                ClassZeroEvent.AutoSaved(first),
                ClassZeroEvent.Show(second),
            ),
            tickEvents,
        )
        assertEquals(listOf(third), session.queued)

        val nextEvents = session.userSaved(deadline + 100L)
        assertEquals(listOf<ClassZeroEvent>(ClassZeroEvent.Show(third)), nextEvents)
        assertEquals(third, session.visible)
        assertTrue(session.queued.isEmpty())

        val lastEvents = session.discard(deadline + 200L)
        assertTrue(lastEvents.isEmpty())
        assertNull(session.visible)
    }

    @Test
    fun customAutoSaveMs_controlsDeadline() {
        val session = ClassZeroSession(autoSaveMs = 1_000L)
        val only = message(1L)

        val events = session.enqueue(only, 5_000L)

        assertEquals(listOf(ClassZeroEvent.Show(only)), events)
        assertEquals(6_000L, session.autoSaveAt)
        assertTrue(session.tick(5_999L).isEmpty())

        val tickEvents = session.tick(6_000L)
        assertEquals(listOf<ClassZeroEvent>(ClassZeroEvent.AutoSaved(only)), tickEvents)
        assertNull(session.visible)
        assertNull(session.autoSaveAt)
    }
}
