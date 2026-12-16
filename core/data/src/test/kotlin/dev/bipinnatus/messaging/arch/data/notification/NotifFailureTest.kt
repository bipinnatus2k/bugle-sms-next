package dev.bipinnatus.messaging.arch.data.notification

import android.app.Application
import dev.bipinnatus.messaging.arch.data.db.ValidationDatabase
import dev.bipinnatus.messaging.arch.data.store.MessageStore
import dev.bipinnatus.messaging.arch.data.store.ReadQueries
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class NotifFailureTest {
    private lateinit var db: ValidationDatabase
    private lateinit var store: MessageStore
    private lateinit var queries: ReadQueries
    private lateinit var clock: TestClock
    private lateinit var sink: FakeSink

    @Before
    fun setUp() {
        val app: Application = RuntimeEnvironment.getApplication()
        db = ValidationDatabase.inMemory(app)
        store = MessageStore(db)
        queries = ReadQueries(db)
        clock = TestClock()
        sink = FakeSink()
    }

    @After
    fun tearDown() {
        db.close()
    }

    private suspend fun seedReadConversation(): Long {
        val outcome = seedIncoming(store, 1L, "Alice", "seed", clock.now, "content://sms/inbox/seed-1")
        store.markConversationRead(outcome.conversationId)
        return outcome.conversationId
    }

    private suspend fun failNewOutgoing(conversationId: Long, body: String, reason: String): Long {
        val id = store.createOutgoing(
            conversationId = conversationId,
            body = body,
            subId = 1,
            simId = "sim-1",
            now = clock.now,
        )!!
        assertEquals(1, db.outboxDao().markFailed(id, clock.now, 8, reason))
        return id
    }

    private suspend fun ledgerEpoch(messageId: Long): Int =
        db.notificationDao().failureAlertedEpoch(messageId) ?: 0

    @Test
    fun notif6_failureAlertsOncePerEpochAndClearsSilently() = runBlocking {
        val convId = seedReadConversation()
        val firstId = failNewOutgoing(convId, "first", "NO_SERVICE")
        val publisher = NotificationPublisher(db, clock, sink)

        publisher.reconcile(unlocked())

        assertEquals(1, sink.posts.size)
        val first = sink.posts.single()
        assertTrue(first.alert)
        assertEquals(NotificationPublisher.ERROR_TAG, first.notification.tag)
        assertEquals(NotificationPublisher.ERROR_ID, first.notification.id)
        assertEquals("Messages not sent", first.notification.title)
        assertEquals(listOf("Alice: NO_SERVICE"), first.notification.lines)
        assertFalse(first.notification.summary)
        assertEquals(setOf(NotificationPublisher.ERROR_TAG to NotificationPublisher.ERROR_ID), sink.activeKeys())
        assertEquals(1, ledgerEpoch(firstId))

        // Same failure on repeated reconcile: no new alert (and no redundant post).
        publisher.reconcile(unlocked())
        assertEquals(1, sink.posts.size)
        assertEquals(1, sink.alertPosts().size)

        // A second message failing has its own failure epoch -> one new alert.
        clock.now += 1_000
        val secondId = failNewOutgoing(convId, "second", "TIMEOUT")
        publisher.reconcile(unlocked())
        assertEquals(2, sink.posts.size)
        val second = sink.posts.last()
        assertTrue(second.alert)
        assertEquals(listOf("Alice: NO_SERVICE", "Alice: TIMEOUT"), second.notification.lines)
        assertEquals(1, ledgerEpoch(secondId))
        publisher.reconcile(unlocked())
        assertEquals(2, sink.posts.size)
        assertEquals(2, sink.alertPosts().size)

        // Resend/fail the same message: failure_epoch increments to 2 -> one new alert.
        clock.now += 1_000
        assertTrue(store.resend(secondId, clock.now))
        assertEquals(1, db.outboxDao().markFailed(secondId, clock.now, 8, "GENERIC_FAILURE"))
        publisher.reconcile(unlocked())
        assertEquals(3, sink.posts.size)
        val third = sink.posts.last()
        assertTrue(third.alert)
        assertEquals(listOf("Alice: NO_SERVICE", "Alice: GENERIC_FAILURE"), third.notification.lines)
        assertEquals(2, ledgerEpoch(secondId))
        publisher.reconcile(unlocked())
        assertEquals(3, sink.posts.size)
        assertEquals(3, sink.alertPosts().size)

        // Deleting the failed rows cancels the error notification without alerting.
        store.deleteMessage(firstId)
        store.deleteMessage(secondId)
        publisher.reconcile(unlocked())
        assertEquals(3, sink.posts.size)
        assertEquals(3, sink.alertPosts().size)
        assertEquals(1, sink.cancelsFor(NotificationPublisher.ERROR_TAG, NotificationPublisher.ERROR_ID).size)
        assertTrue(sink.activeKeys().isEmpty())
    }

    @Test
    fun notif6_focusedConversationFailureIsSuppressedWhileFocused() = runBlocking {
        val convId = seedReadConversation()
        val messageId = failNewOutgoing(convId, "first", "NO_SERVICE")
        val publisher = NotificationPublisher(db, clock, sink)

        publisher.reconcile(unlocked(focusedConversationId = convId))
        assertEquals(1, sink.posts.size)
        assertFalse(sink.posts.single().alert)
        assertEquals(0, ledgerEpoch(messageId))

        publisher.reconcile(unlocked())
        assertEquals(2, sink.posts.size)
        assertTrue(sink.posts.last().alert)
        assertEquals(1, ledgerEpoch(messageId))
        assertEquals(1, sink.alertPosts().size)

        publisher.reconcile(unlocked())
        assertEquals(2, sink.posts.size)
        assertEquals(1, sink.alertPosts().size)
    }
}
