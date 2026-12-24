package dev.bipinnatus.messaging.arch.data.notification

import android.app.Application
import dev.bipinnatus.messaging.arch.data.db.ValidationDatabase
import dev.bipinnatus.messaging.arch.data.store.MessageStore
import dev.bipinnatus.messaging.arch.data.store.ReadQueries
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class NotifBasicTest {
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

    @Test
    fun notif1_backgroundUnreadAlertsOnceAndReconcilesIdempotently() = runBlocking {
        val uri = "content://sms/inbox/dup-1"
        val outcome = seedIncoming(store, 1L, "Alice", "hello", clock.now, uri)
        val publisher = NotificationPublisher(db, clock, sink)

        publisher.reconcile(unlocked())

        assertEquals(1, sink.posts.size)
        val post = sink.posts.single()
        assertTrue(post.alert)
        assertEquals(
            RenderedNotification(
                tag = NotificationPublisher.MESSAGES_TAG,
                id = outcome.conversationId.toInt(),
                conversationId = outcome.conversationId,
                title = "Alice",
                lines = listOf("Alice: hello"),
                summary = false,
                redacted = false,
                messageIds = listOf(outcome.messageId),
                alertMessageIds = listOf(outcome.messageId),
                messages = listOf(NotificationMessage("Alice", "hello", clock.now)),
            ),
            post.notification,
        )
        val key = NotificationPublisher.MESSAGES_TAG to outcome.conversationId.toInt()
        assertEquals(setOf(key), sink.activeKeys())
        assertEquals(clock.now, db.notificationDao().unreadRows(0).single().alertedAt ?: -1L)
        assertEquals("hello", queries.message(outcome.messageId)?.text)

        // Repeated reconcile with unchanged content and an already-alerted row: no post.
        publisher.reconcile(unlocked())
        assertEquals(1, sink.posts.size)
        assertEquals(1, sink.alertPosts().size)

        // Duplicate ingest of the same provider URI is idempotent and must not re-alert.
        val duplicate = seedIncoming(store, 1L, "Alice", "hello", clock.now, uri)
        assertFalse(duplicate.inserted)
        assertEquals(outcome.messageId, duplicate.messageId)
        publisher.reconcile(unlocked())
        assertEquals(1, sink.posts.size)
        assertEquals(1, sink.alertPosts().size)
        assertEquals(setOf(key), sink.activeKeys())
    }

    @Test
    fun dismissOneConversationLeavesOtherNotificationsActive() = runBlocking {
        val alice = seedIncoming(store, 1L, "Alice", "one", clock.now, "content://sms/inbox/all-1")
        val bob = seedIncoming(store, 2L, "Bob", "two", clock.now, "content://sms/inbox/all-2")
        val publisher = NotificationPublisher(db, clock, sink)
        publisher.reconcile(unlocked())
        assertEquals(2, sink.alertPosts().size)
        assertEquals(2, sink.activeKeys().size)

        publisher.dismissConversation(alice.conversationId)
        publisher.reconcile(unlocked())

        assertFalse((NotificationPublisher.MESSAGES_TAG to alice.conversationId.toInt()) in sink.activeKeys())
        assertTrue((NotificationPublisher.MESSAGES_TAG to bob.conversationId.toInt()) in sink.activeKeys())
        assertEquals(
            1,
            sink.cancelsFor(NotificationPublisher.MESSAGES_TAG, alice.conversationId.toInt()).size,
        )
        assertTrue(sink.cancelsFor(NotificationPublisher.MESSAGES_TAG, bob.conversationId.toInt()).isEmpty())
        assertEquals(2, sink.alertPosts().size)
        assertFalse(queries.message(alice.messageId)!!.read)
        assertFalse(queries.message(bob.messageId)!!.read)
    }

    @Test
    fun notif2_markConversationReadCancelsNotification() = runBlocking {
        val outcome = seedIncoming(store, 1L, "Alice", "hello", clock.now, "content://sms/inbox/read-1")
        val publisher = NotificationPublisher(db, clock, sink)
        publisher.reconcile(unlocked())
        val key = NotificationPublisher.MESSAGES_TAG to outcome.conversationId.toInt()
        assertTrue(key in sink.activeKeys())

        store.markConversationRead(outcome.conversationId)
        publisher.reconcile(unlocked())

        assertFalse(key in sink.activeKeys())
        assertEquals(
            1,
            sink.cancelsFor(NotificationPublisher.MESSAGES_TAG, outcome.conversationId.toInt()).size,
        )
        assertEquals(1, sink.posts.size)
        assertEquals(1, sink.alertPosts().size)
        assertTrue(queries.message(outcome.messageId)!!.read)
    }

    @Test
    fun notif2_seenOnlyBeforeReconcilePostsVisiblyAndSilently() = runBlocking {
        val outcome = seedIncoming(store, 1L, "Alice", "hello", clock.now, "content://sms/inbox/seen-1")
        store.markConversationSeen(outcome.conversationId)
        val publisher = NotificationPublisher(db, clock, sink)

        publisher.reconcile(unlocked())

        assertEquals(1, sink.posts.size)
        assertFalse(sink.posts.single().alert)
        val key = NotificationPublisher.MESSAGES_TAG to outcome.conversationId.toInt()
        assertEquals(setOf(key), sink.activeKeys())
        assertNull(db.notificationDao().unreadRows(0).single().alertedAt)

        publisher.reconcile(unlocked())
        assertEquals(1, sink.posts.size)
        assertEquals(0, sink.alertPosts().size)
    }

    @Test
    fun notif2_seenAfterAlertKeepsNotificationWithoutAlertingAgain() = runBlocking {
        val outcome = seedIncoming(store, 1L, "Alice", "hello", clock.now, "content://sms/inbox/seen-2")
        val publisher = NotificationPublisher(db, clock, sink)
        publisher.reconcile(unlocked())
        assertEquals(1, sink.alertPosts().size)
        val key = NotificationPublisher.MESSAGES_TAG to outcome.conversationId.toInt()

        store.markConversationSeen(outcome.conversationId)
        publisher.reconcile(unlocked())

        assertTrue(key in sink.activeKeys())
        assertTrue(sink.cancels.isEmpty())
        assertEquals(1, sink.alertPosts().size)
        assertEquals(1, sink.posts.size)
        assertNotNull(db.notificationDao().unreadRows(0).single().alertedAt)
    }

    @Test
    fun notif2_syncImportIsPresentSilentlyFromFirstReconcile() = runBlocking {
        val outcome = seedIncoming(
            store,
            1L,
            "Alice",
            "imported",
            clock.now,
            "content://sms/inbox/import-1",
            suppressAlert = true,
        )
        val publisher = NotificationPublisher(db, clock, sink)

        publisher.reconcile(unlocked())

        assertEquals(1, sink.posts.size)
        assertFalse(sink.posts.single().alert)
        assertEquals(listOf("Alice: imported"), sink.posts.single().notification.lines)
        val key = NotificationPublisher.MESSAGES_TAG to outcome.conversationId.toInt()
        assertEquals(setOf(key), sink.activeKeys())
        assertNull(db.notificationDao().unreadRows(0).single().alertedAt)

        publisher.reconcile(unlocked())
        assertEquals(1, sink.posts.size)
        assertEquals(0, sink.alertPosts().size)
        assertEquals(setOf(key), sink.activeKeys())
    }

    @Test
    fun disabledSinkWritesNoLedgerAndPostsNothing() = runBlocking {
        seedIncoming(store, 1L, "Alice", "hello", clock.now, "content://sms/inbox/disabled-1")
        sink.enabled = false
        val publisher = NotificationPublisher(db, clock, sink)

        publisher.reconcile(unlocked())

        assertTrue(sink.posts.isEmpty())
        assertTrue(sink.cancels.isEmpty())
        assertTrue(sink.activeKeys().isEmpty())
        assertNull(db.notificationDao().unreadRows(0).single().alertedAt)
    }
}
