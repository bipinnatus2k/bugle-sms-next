package dev.bipinnatus.messaging.arch.data.notification

import android.app.Application
import dev.bipinnatus.messaging.arch.data.db.ValidationDatabase
import dev.bipinnatus.messaging.arch.data.store.MessageStore
import dev.bipinnatus.messaging.arch.data.store.ReadQueries
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class NotifConcurrencyTest {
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
    fun notif7_fiveConcurrentReconcilesAlertExactlyOnce() = runBlocking {
        val outcome = seedIncoming(store, 1L, "Alice", "hello", clock.now, "content://sms/inbox/conc-1")
        val conversationId = outcome.conversationId.toInt()
        val publisher = NotificationPublisher(db, clock, sink)

        val jobs = List(5) {
            launch(Dispatchers.Default) { publisher.reconcile(unlocked()) }
        }
        jobs.joinAll()

        assertEquals(1, sink.alertPosts().size)
        assertEquals(1, sink.posts.size)
        assertEquals(1, sink.alertPostsFor(conversationId).size)
        assertEquals(setOf(NotificationPublisher.MESSAGES_TAG to conversationId), sink.activeKeys())
        assertNotNull(db.notificationDao().unreadRows(0).single().alertedAt)
    }

    @Test
    fun notif7_reconcileAndMarkReadConvergeToDbState() = runBlocking {
        val alice = seedIncoming(store, 1L, "Alice", "hi", clock.now, "content://sms/inbox/conc-2")
        val bob = seedIncoming(store, 2L, "Bob", "yo", clock.now, "content://sms/inbox/conc-3")
        val aliceId = alice.conversationId.toInt()
        val bobId = bob.conversationId.toInt()
        val publisher = NotificationPublisher(db, clock, sink)

        val jobs = listOf(
            launch(Dispatchers.Default) { publisher.reconcile(unlocked()) },
            launch(Dispatchers.Default) { store.markConversationRead(alice.conversationId) },
            launch(Dispatchers.Default) { publisher.reconcile(unlocked()) },
        )
        jobs.joinAll()

        // Settle deterministically, then verify the shade matches DB state.
        store.markConversationRead(alice.conversationId)
        publisher.reconcile(unlocked())

        assertTrue(queries.message(alice.messageId)!!.read)
        assertFalse((NotificationPublisher.MESSAGES_TAG to aliceId) in sink.activeKeys())
        assertTrue((NotificationPublisher.MESSAGES_TAG to bobId) in sink.activeKeys())
        assertTrue(sink.alertPostsFor(aliceId).size <= 1)
        assertEquals(1, sink.alertPostsFor(bobId).size)
        assertEquals(setOf(NotificationPublisher.MESSAGES_TAG to bobId), sink.activeKeys())
    }
}
