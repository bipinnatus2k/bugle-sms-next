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
class NotifDiffTest {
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
    fun notif8_contentChangeUpdatesOnlyThatConversationAndSummaryStaysSilent() = runBlocking {
        val alice = seedIncoming(store, 1L, "Alice", "one", clock.now, "content://sms/inbox/diff-1")
        val bob = seedIncoming(store, 2L, "Bob", "hi", clock.now, "content://sms/inbox/diff-2")
        val aliceId = alice.conversationId.toInt()
        val bobId = bob.conversationId.toInt()
        val summaryId = NotificationPublisher.SUMMARY_ID
        val publisher = NotificationPublisher(db, clock, sink)

        publisher.reconcile(unlocked())

        // Two alerting conversations + one silent summary.
        assertEquals(3, sink.posts.size)
        assertEquals(2, sink.alertPosts().size)
        assertTrue(sink.posts.filter { it.notification.summary }.none { it.alert })
        val summary = sink.activeNotification(NotificationPublisher.MESSAGES_TAG, summaryId)
        assertNotNull(summary)
        assertTrue(summary!!.summary)
        assertEquals("Messages", summary.title)
        assertEquals(listOf("2"), summary.lines)
        assertNull(summary.conversationId)
        assertEquals(
            setOf(
                NotificationPublisher.MESSAGES_TAG to aliceId,
                NotificationPublisher.MESSAGES_TAG to bobId,
                NotificationPublisher.MESSAGES_TAG to summaryId,
            ),
            sink.activeKeys(),
        )

        // Alice receives a new message. Bob must not be cancelled or reposted.
        clock.now += 1_000
        seedIncoming(store, 1L, "Alice", "two", clock.now, "content://sms/inbox/diff-3")
        val postsBeforeAliceUpdate = sink.posts.size
        publisher.reconcile(unlocked())

        assertTrue(sink.cancels.isEmpty())
        assertEquals(1, sink.postsFor(bobId).size)
        assertEquals(1, sink.alertPostsFor(bobId).size)
        assertEquals(postsBeforeAliceUpdate + 1, sink.posts.size)
        val aliceAlert = sink.posts.last()
        assertTrue(aliceAlert.alert)
        assertEquals(aliceId, aliceAlert.notification.id)
        val aliceActive = sink.activeNotification(NotificationPublisher.MESSAGES_TAG, aliceId)
        assertNotNull(aliceActive)
        assertEquals(listOf("Alice: one", "Alice: two"), aliceActive!!.lines)
        assertTrue((NotificationPublisher.MESSAGES_TAG to bobId) in sink.activeKeys())

        // Third conversation updates the summary count silently.
        clock.now += 1_000
        val carol = seedIncoming(store, 3L, "Carol", "hey", clock.now, "content://sms/inbox/diff-4")
        val postsBeforeCarol = sink.posts.size
        publisher.reconcile(unlocked())

        assertTrue(sink.cancels.isEmpty())
        assertTrue(sink.posts.size >= postsBeforeCarol + 2)
        val summaryAfterCarol = sink.activeNotification(NotificationPublisher.MESSAGES_TAG, summaryId)
        assertNotNull(summaryAfterCarol)
        assertEquals(listOf("3"), summaryAfterCarol!!.lines)
        assertEquals(false, sink.posts.last().alert)
        assertTrue(sink.posts.last().notification.summary)
        assertTrue(sink.posts.filter { it.notification.summary }.none { it.alert })

        // Reading Bob cancels only Bob's key and lowers the summary count silently.
        store.markConversationRead(bob.conversationId)
        publisher.reconcile(unlocked())

        assertFalse((NotificationPublisher.MESSAGES_TAG to bobId) in sink.activeKeys())
        assertTrue((NotificationPublisher.MESSAGES_TAG to aliceId) in sink.activeKeys())
        assertEquals(1, sink.cancelsFor(NotificationPublisher.MESSAGES_TAG, bobId).size)
        assertEquals(
            listOf("2"),
            sink.activeNotification(NotificationPublisher.MESSAGES_TAG, summaryId)!!.lines,
        )
        assertTrue(sink.posts.filter { it.notification.summary }.none { it.alert })

        // Down to one conversation: summary is cancelled too; Alice stays active.
        store.markConversationRead(carol.conversationId)
        publisher.reconcile(unlocked())
        assertFalse((NotificationPublisher.MESSAGES_TAG to summaryId) in sink.activeKeys())
        assertEquals(
            1,
            sink.cancelsFor(NotificationPublisher.MESSAGES_TAG, summaryId).size,
        )
        assertTrue((NotificationPublisher.MESSAGES_TAG to aliceId) in sink.activeKeys())
        assertEquals(1, sink.cancelsFor(NotificationPublisher.MESSAGES_TAG, carol.conversationId.toInt()).size)
        assertTrue(sink.posts.filter { it.notification.summary }.none { it.alert })
    }

    @Test
    fun notif8_focusedConversationIsVisibleWithoutAlertThenAlertsOnceWhenUnfocused() = runBlocking {
        val alice = seedIncoming(store, 1L, "Alice", "hi", clock.now, "content://sms/inbox/focus-1")
        val bob = seedIncoming(store, 2L, "Bob", "yo", clock.now, "content://sms/inbox/focus-2")
        val aliceId = alice.conversationId.toInt()
        val bobId = bob.conversationId.toInt()
        val publisher = NotificationPublisher(db, clock, sink)

        publisher.reconcile(unlocked(focusedConversationId = alice.conversationId))

        val alicePost = sink.postsFor(aliceId).single()
        assertFalse(alicePost.alert)
        assertTrue(alicePost.notification.conversationId == alice.conversationId)
        assertEquals(listOf("Alice: hi"), alicePost.notification.lines)
        assertTrue(sink.alertPostsFor(bobId).single().alert)
        assertEquals(1, sink.alertPosts().size)
        assertNull(db.notificationDao().unreadRows(0).first { it.messageId == alice.messageId }.alertedAt)
        assertTrue(sink.posts.filter { it.notification.summary }.none { it.alert })

        // Unfocused now: Alice becomes alert-worthy once; Bob is not alerted again.
        publisher.reconcile(unlocked())
        assertEquals(2, sink.alertPosts().size)
        assertEquals(1, sink.alertPostsFor(aliceId).size)
        assertTrue(sink.alertPostsFor(aliceId).single().alert)
        assertEquals(1, sink.alertPostsFor(bobId).size)
        assertNotNull(db.notificationDao().unreadRows(0).first { it.messageId == alice.messageId }.alertedAt)

        publisher.reconcile(unlocked())
        assertEquals(2, sink.alertPosts().size)
    }
}
