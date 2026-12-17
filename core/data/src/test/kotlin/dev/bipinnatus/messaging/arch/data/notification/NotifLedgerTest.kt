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
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class NotifLedgerTest {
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
    fun notif3_dismissedConversationStaysGoneUntilNewMessage() = runBlocking {
        val first = seedIncoming(store, 1L, "Alice", "first", clock.now, "content://sms/inbox/d1")
        val convId = first.conversationId
        val id = convId.toInt()
        val publisher = NotificationPublisher(db, clock, sink)
        publisher.reconcile(unlocked())
        assertEquals(1, sink.posts.size)
        assertTrue(sink.alertPosts().single().alert)
        assertTrue((NotificationPublisher.MESSAGES_TAG to id) in sink.activeKeys())

        clock.now += 1_000
        publisher.dismissConversation(convId)

        // Dismissal touches only the ledger; messages.read stays 0.
        assertFalse(queries.message(first.messageId)!!.read)
        assertNotNull(db.notificationDao().unreadRows(0).single().dismissedAt)

        publisher.reconcile(unlocked())
        assertFalse((NotificationPublisher.MESSAGES_TAG to id) in sink.activeKeys())
        assertEquals(1, sink.cancelsFor(NotificationPublisher.MESSAGES_TAG, id).size)
        assertEquals(1, sink.posts.size)

        // Reconcile again: still gone, no revival.
        publisher.reconcile(unlocked())
        assertEquals(1, sink.posts.size)
        assertEquals(1, sink.cancelsFor(NotificationPublisher.MESSAGES_TAG, id).size)

        // A new message in the same conversation resurfaces the notification and alerts once.
        clock.now += 1_000
        seedIncoming(store, 1L, "Alice", "second", clock.now, "content://sms/inbox/d2")
        publisher.reconcile(unlocked())
        assertEquals(2, sink.posts.size)
        assertTrue(sink.posts.last().alert)
        assertTrue((NotificationPublisher.MESSAGES_TAG to id) in sink.activeKeys())

        publisher.reconcile(unlocked())
        assertEquals(2, sink.posts.size)
        assertEquals(2, sink.alertPosts().size)
    }

    @Test
    fun notif4_crashBeforeAlertPostLosesAlertButKeepsPresenceOnNextReconcile() = runBlocking {
        val outcome = seedIncoming(store, 1L, "Alice", "hello", clock.now, "content://sms/inbox/crash-1")
        val id = outcome.conversationId.toInt()
        var shouldThrow = true
        val crashingPublisher = NotificationPublisher(
            db = db,
            clock = clock,
            sink = sink,
            beforeAlertPost = {
                if (shouldThrow) {
                    shouldThrow = false
                    throw IllegalStateException("simulated crash before notify")
                }
            },
        )

        try {
            crashingPublisher.reconcile(unlocked())
            fail("expected simulated crash")
        } catch (expected: IllegalStateException) {
            assertEquals("simulated crash before notify", expected.message)
        }

        // Ledger was committed write-ahead; nothing reached the shade.
        assertEquals(clock.now, db.notificationDao().unreadRows(0).single().alertedAt ?: -1L)
        assertTrue(sink.posts.isEmpty())
        assertTrue(sink.activeKeys().isEmpty())

        // Fresh publisher (simulating a process restart) restores presence silently.
        val restarted = NotificationPublisher(db, clock, sink)
        restarted.reconcile(unlocked())
        assertEquals(1, sink.posts.size)
        assertFalse(sink.posts.single().alert)
        assertEquals(listOf("Alice: hello"), sink.posts.single().notification.lines)
        assertEquals(setOf(NotificationPublisher.MESSAGES_TAG to id), sink.activeKeys())
        assertTrue(sink.alertPosts().isEmpty())
    }

    @Test
    fun notif5_lockedRedactedThenUnlockSilentUpdateThenRebootSilentRebuild() = runBlocking {
        val alice = seedIncoming(store, 1L, "Alice", "secret one", clock.now, "content://sms/inbox/l1")
        val bob = seedIncoming(store, 2L, "Bob", "secret two", clock.now, "content://sms/inbox/l2")
        val aliceId = alice.conversationId.toInt()
        val bobId = bob.conversationId.toInt()

        val publisher = NotificationPublisher(db, clock, sink)
        publisher.reconcile(locked())

        val aliceLocked = sink.postsFor(aliceId).single()
        assertTrue(aliceLocked.alert)
        assertTrue(aliceLocked.notification.redacted)
        assertEquals("新消息", aliceLocked.notification.title)
        assertEquals(listOf("内容已隐藏"), aliceLocked.notification.lines)
        val bobLocked = sink.postsFor(bobId).single()
        assertTrue(bobLocked.alert)
        assertTrue(bobLocked.notification.redacted)
        assertEquals(2, sink.alertPosts().size)
        val summaryLocked = sink.postsFor(NotificationPublisher.SUMMARY_ID).single()
        assertFalse(summaryLocked.alert)
        assertEquals(listOf("2"), summaryLocked.notification.lines)

        // Unlock: content is restored under the same keys, silently.
        clock.now += 1_000
        publisher.reconcile(unlocked())
        val aliceUnlocked = sink.postsFor(aliceId).last()
        assertFalse(aliceUnlocked.alert)
        assertFalse(aliceUnlocked.notification.redacted)
        assertEquals(listOf("Alice: secret one"), aliceUnlocked.notification.lines)
        assertEquals("Alice", aliceUnlocked.notification.title)
        val bobUnlocked = sink.postsFor(bobId).last()
        assertFalse(bobUnlocked.alert)
        assertFalse(bobUnlocked.notification.redacted)
        assertEquals(2, sink.alertPosts().size)
        assertEquals(setOf(
            NotificationPublisher.MESSAGES_TAG to aliceId,
            NotificationPublisher.MESSAGES_TAG to bobId,
            NotificationPublisher.MESSAGES_TAG to NotificationPublisher.SUMMARY_ID,
        ), sink.activeKeys())

        // Reboot: shade cleared in the system and a fresh publisher in the new process.
        sink.clearShade()
        val postsBeforeReboot = sink.posts.size
        val rebooted = NotificationPublisher(db, clock, sink)
        rebooted.reconcile(unlocked())

        assertEquals(3, sink.posts.size - postsBeforeReboot)
        assertTrue(sink.posts.drop(postsBeforeReboot).none { it.alert })
        assertEquals(2, sink.alertPosts().size)
        val rebuiltAlice = sink.activeNotification(NotificationPublisher.MESSAGES_TAG, aliceId)
        assertNotNull(rebuiltAlice)
        assertEquals(listOf("Alice: secret one"), rebuiltAlice!!.lines)
        val rebuiltBob = sink.activeNotification(NotificationPublisher.MESSAGES_TAG, bobId)
        assertNotNull(rebuiltBob)
        assertEquals(listOf("Bob: secret two"), rebuiltBob!!.lines)
        assertNotNull(
            sink.activeNotification(NotificationPublisher.MESSAGES_TAG, NotificationPublisher.SUMMARY_ID),
        )
        assertTrue(sink.posts.filter { it.notification.summary }.none { it.alert })
        assertTrue(sink.alertPosts().none { it.notification.summary })
    }
}
