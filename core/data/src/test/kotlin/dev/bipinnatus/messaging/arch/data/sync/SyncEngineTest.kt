package dev.bipinnatus.messaging.arch.data.sync

import dev.bipinnatus.messaging.arch.data.db.ValidationDatabase
import dev.bipinnatus.messaging.arch.data.store.IncomingSms
import dev.bipinnatus.messaging.arch.data.store.MessageStore
import dev.bipinnatus.messaging.arch.data.store.ReadQueries
import dev.bipinnatus.messaging.arch.model.EngineClock
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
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
class SyncEngineTest {

    private lateinit var db: ValidationDatabase
    private lateinit var store: MessageStore
    private lateinit var queries: ReadQueries

    @Before
    fun setUp() {
        db = ValidationDatabase.inMemory(RuntimeEnvironment.getApplication())
        store = MessageStore(db)
        queries = ReadQueries(db)
    }

    @After
    fun tearDown() {
        db.close()
    }

    private fun engine(provider: TelephonyProviderSource, pageSize: Int = 2): SyncEngine =
        SyncEngine(db, store, provider, SyncEngineTestClock(), pageSize)

    private fun row(
        id: Long,
        date: Long,
        threadId: Long = 1L,
        address: String = "+15550001",
        body: String = "body-$id",
        subId: Int = 0,
    ): ProviderSmsRow = ProviderSmsRow(
        id = id,
        threadId = threadId,
        address = address,
        body = body,
        dateMillis = date,
        subId = subId,
    )

    private fun rowCount(table: String): Int =
        db.openHelper.readableDatabase.query("SELECT COUNT(*) FROM $table").use { cursor ->
            cursor.moveToFirst()
            cursor.getInt(0)
        }

    private fun childCount(table: String, messageId: Long): Int =
        db.openHelper.readableDatabase
            .query("SELECT COUNT(*) FROM $table WHERE message_id = ?", arrayOf(messageId))
            .use { cursor ->
                cursor.moveToFirst()
                cursor.getInt(0)
            }

    @Test
    fun data5_syncOncePagesAndDeduplicatesByUri() = runBlocking {
        val provider = SyncEngineFakeProvider(
            listOf(
                row(id = 10, date = 1_000, threadId = 1, body = "m1", subId = 3),
                row(id = 11, date = 2_000, threadId = 1, body = "m2"),
                row(id = 12, date = 2_000, threadId = 2, address = "+15550002", body = "m3"),
                row(id = 13, date = 3_000, threadId = 2, address = "+15550002", body = "m4"),
                row(id = 14, date = 4_000, threadId = 1, body = "m5"),
            ),
        )
        val engine = engine(provider, pageSize = 2)

        val inserted = engine.syncOnce()

        assertEquals(5, inserted)
        assertEquals(5, rowCount("messages"))
        assertEquals(5, db.syncDao().allProviderSmsUris().size)
        assertEquals(2, db.conversationDao().all().size)
        val thread1 = db.conversationDao().findByThreadId(1L)!!
        val thread2 = db.conversationDao().findByThreadId(2L)!!
        assertEquals(3, db.messageDao().allForConversation(thread1.id).size)
        assertEquals(2, db.messageDao().allForConversation(thread2.id).size)

        val msg10 = db.messageDao().findByUri("content://sms/10")!!
        assertEquals("+15550001", msg10.sender)
        assertEquals(3, msg10.selfSubId)
        assertEquals(1_000L, msg10.receivedTimestamp)
        assertEquals("m1", queries.message(msg10.id)!!.text)
        val msg11 = db.messageDao().findByUri("content://sms/11")!!
        assertEquals("m2", db.messageDao().partsForMessage(msg11.id).single().text)

        // Keyset paging: the same-date row id 12 must not be skipped on page 2.
        assertEquals(3, provider.calls.size)
        assertEquals(-1L, provider.calls[0].afterDate)
        assertEquals(-1L, provider.calls[0].afterId)
        assertEquals(2, provider.calls[0].limit)
        assertEquals(2_000L, provider.calls[1].afterDate)
        assertEquals(11L, provider.calls[1].afterId)
        assertEquals(3_000L, provider.calls[2].afterDate)
        assertEquals(13L, provider.calls[2].afterId)
        assertEquals("4000", db.syncDao().getState("sms_last_date"))
        assertEquals("14", db.syncDao().getState("sms_last_id"))

        // Re-run without moving the watermark: nothing new.
        assertEquals(0, engine.syncOnce())

        // Replay the whole provider window: every URI already exists locally.
        db.syncDao().setState("sms_last_date", "-1")
        db.syncDao().setState("sms_last_id", "-1")
        assertEquals(0, engine.syncOnce())
        assertEquals(5, rowCount("messages"))
        assertEquals(5, db.syncDao().allProviderSmsUris().size)
        assertEquals("4000", db.syncDao().getState("sms_last_date"))
        assertEquals("14", db.syncDao().getState("sms_last_id"))
    }

    @Test
    fun data5_incrementalFetchesOnlyRowsAfterWatermark() = runBlocking {
        val provider = SyncEngineFakeProvider(
            listOf(
                row(id = 1, date = 1_000, threadId = 1, body = "old-1"),
                row(id = 2, date = 2_000, threadId = 1, body = "old-2"),
            ),
        )
        val engine = engine(provider, pageSize = 2)

        assertEquals(2, engine.syncOnce())
        assertEquals("2000", db.syncDao().getState("sms_last_date"))
        assertEquals("2", db.syncDao().getState("sms_last_id"))
        provider.calls.clear()

        provider.rows.add(row(id = 3, date = 3_000, threadId = 1, body = "new-3"))
        provider.rows.add(row(id = 4, date = 4_000, threadId = 1, body = "new-4"))
        engine.requestSync()
        assertEquals("1", db.syncDao().getState("dirty"))

        val ingested = engine.syncLoop()

        assertEquals(2, ingested)
        assertEquals("0", db.syncDao().getState("dirty"))
        val firstCall = provider.calls.first()
        assertEquals(2_000L, firstCall.afterDate)
        assertEquals(2L, firstCall.afterId)
        assertEquals(2, firstCall.limit)
        assertTrue(provider.calls.none { it.afterDate == -1L })
        assertEquals(4, rowCount("messages"))
        assertEquals("new-3", queries.message(db.messageDao().findByUri("content://sms/3")!!.id)!!.text)
        assertEquals("new-4", queries.message(db.messageDao().findByUri("content://sms/4")!!.id)!!.text)
    }

    @Test
    fun data5_trailingEventDuringSyncRerunsLoop() = runBlocking {
        val provider = SyncEngineFakeProvider(
            listOf(row(id = 1, date = 1_000, threadId = 1, body = "first")),
        )
        lateinit var syncEngine: SyncEngine
        var hookFired = false
        provider.onSmsAfter = { callNumber ->
            if (!hookFired && callNumber == 1) {
                hookFired = true
                provider.rows.add(row(id = 2, date = 2_000, threadId = 1, body = "arrived-mid-run"))
                syncEngine.requestSync()
            }
        }
        syncEngine = engine(provider, pageSize = 2)
        syncEngine.requestSync()

        val total = syncEngine.syncLoop()

        assertEquals(2, total)
        assertEquals("0", db.syncDao().getState("dirty"))
        assertEquals(2, rowCount("messages"))
        assertNotNull(db.messageDao().findByUri("content://sms/2"))
        // First pass saw only row 1; the dirty flag forced a second pass that fetched row 2.
        assertEquals(2, provider.calls.size)
        assertEquals(-1L, provider.calls[0].afterDate)
        assertEquals(-1L, provider.calls[0].afterId)
        assertEquals(1_000L, provider.calls[1].afterDate)
        assertEquals(1L, provider.calls[1].afterId)
    }

    @Test
    fun data5_existingUriIsSkippedButWatermarkAdvances() = runBlocking {
        val provider = SyncEngineFakeProvider(
            listOf(
                row(id = 1, date = 1_000, threadId = 1, body = "provider-1"),
                row(id = 2, date = 2_000, threadId = 1, body = "provider-2"),
                row(id = 3, date = 3_000, threadId = 1, body = "provider-3"),
            ),
        )
        val preExisting = store.ingestIncoming(
            IncomingSms(
                threadId = 1,
                sender = "+15550001",
                body = "already-local",
                receivedAt = 2_000,
                subId = 0,
                uri = "content://sms/2",
            ),
        )
        assertTrue(preExisting.inserted)

        val engine = engine(provider, pageSize = 10)
        val inserted = engine.syncOnce()

        assertEquals(2, inserted)
        assertEquals(3, rowCount("messages"))
        assertEquals("3000", db.syncDao().getState("sms_last_date"))
        assertEquals("3", db.syncDao().getState("sms_last_id"))
        val existing = db.messageDao().findByUri("content://sms/2")!!
        assertEquals(preExisting.messageId, existing.id)
        assertEquals("already-local", queries.message(existing.id)!!.text)
        assertNotNull(db.messageDao().findByUri("content://sms/1"))
        assertNotNull(db.messageDao().findByUri("content://sms/3"))
    }

    @Test
    fun data5_fullReconcileDeletesMissingProviderRowsAndChildren() = runBlocking {
        val provider = SyncEngineFakeProvider(
            listOf(
                row(id = 1, date = 1_000, threadId = 1, body = "remove me"),
                row(id = 2, date = 2_000, threadId = 2, address = "+15550002", body = "keep me"),
            ),
        )
        val engine = engine(provider, pageSize = 10)
        assertEquals(2, engine.syncOnce())
        val removed = db.messageDao().findByUri("content://sms/1")!!
        assertTrue(childCount("parts", removed.id) > 0)
        assertTrue(childCount("message_bigrams", removed.id) > 0)
        val liveUri = "content://mms/incoming/live-99"
        val live = store.ingestIncoming(
            IncomingSms(
                threadId = 3,
                sender = "+15550003",
                body = "live",
                receivedAt = 2_500,
                subId = 0,
                uri = liveUri,
            ),
        )
        assertTrue(live.inserted)

        provider.rows.removeAll { it.id == 1L }

        val deleted = engine.fullReconcile()

        assertEquals(1, deleted)
        assertNull(db.messageDao().findByUri("content://sms/1"))
        assertEquals(0, childCount("parts", removed.id))
        assertEquals(0, childCount("message_bigrams", removed.id))
        assertNull(db.conversationDao().findByThreadId(1L))
        assertNotNull(db.messageDao().findByUri("content://sms/2"))
        assertNotNull(db.messageDao().findByUri(liveUri))
        assertEquals(0, engine.fullReconcile())
    }

    @Test
    fun data5_syncedRowsAreMarkedSuppressAlert() = runBlocking {
        val provider = SyncEngineFakeProvider(
            listOf(
                row(id = 1, date = 1_000, threadId = 1, body = "silent-1"),
                row(id = 2, date = 2_000, threadId = 2, address = "+15550002", body = "silent-2"),
            ),
        )
        val engine = engine(provider, pageSize = 10)

        assertEquals(2, engine.syncOnce())

        val first = db.messageDao().findByUri("content://sms/1")!!
        val second = db.messageDao().findByUri("content://sms/2")!!
        assertEquals(1, first.suppressAlert)
        assertEquals(1, second.suppressAlert)
        val notificationRows = db.notificationDao().unreadRows(0L)
        assertEquals(2, notificationRows.size)
        assertTrue(notificationRows.all { it.suppressAlertInt == 1 })
    }
}

private class SyncEngineTestClock(var now: Long = 10_000L) : EngineClock {
    override fun nowMillis(): Long = now
}

private data class SyncEngineProviderCall(
    val afterDate: Long,
    val afterId: Long,
    val limit: Int,
)

private class SyncEngineFakeProvider(rows: List<ProviderSmsRow>) : TelephonyProviderSource {
    val rows: MutableList<ProviderSmsRow> = rows.toMutableList()
    val calls: MutableList<SyncEngineProviderCall> = mutableListOf()
    var onSmsAfter: (suspend (Int) -> Unit)? = null

    override suspend fun smsAfter(
        afterDateMillis: Long,
        afterId: Long,
        limit: Int,
    ): List<ProviderSmsRow> {
        val callNumber = calls.size + 1
        calls.add(SyncEngineProviderCall(afterDateMillis, afterId, limit))
        val snapshot = rows
            .sortedWith(compareBy<ProviderSmsRow> { it.dateMillis }.thenBy { it.id })
            .filter {
                it.dateMillis > afterDateMillis ||
                    (it.dateMillis == afterDateMillis && it.id > afterId)
            }
            .take(limit)
        onSmsAfter?.invoke(callNumber)
        return snapshot
    }

    override suspend fun allSmsIds(): List<Long> = rows.map { it.id }
}
