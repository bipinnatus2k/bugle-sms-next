package dev.bipinnatus.messaging.arch.data.queue

import dev.bipinnatus.messaging.arch.data.db.ValidationDatabase
import dev.bipinnatus.messaging.arch.data.store.MessageStore
import dev.bipinnatus.messaging.arch.data.store.ReadQueries
import dev.bipinnatus.messaging.arch.model.EngineClock
import dev.bipinnatus.messaging.arch.model.MessageState
import dev.bipinnatus.messaging.arch.model.MmsErrorKind
import dev.bipinnatus.messaging.arch.model.NetworkState
import dev.bipinnatus.messaging.arch.model.PlatformSnapshot
import dev.bipinnatus.messaging.arch.model.SimIdentity
import kotlinx.coroutines.delay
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
class MmsDownloadTest {

    private lateinit var db: ValidationDatabase
    private lateinit var store: MessageStore
    private lateinit var queries: ReadQueries
    private var now = 1_000_000L
    private val clock = EngineClock { now }
    private var snapshot = PlatformSnapshot(activeSims = listOf(SimIdentity(0, "sim-A")))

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

    private class FakeTransport(
        var result: MmsDownloadResult = MmsDownloadResult(),
    ) : MmsDownloadTransport {
        var calls = 0
        override suspend fun download(request: MmsDownloadRequest): MmsDownloadResult {
            calls++
            return result
        }
    }

    private class Trigger : QueueTrigger {
        var delays = ArrayList<Long>()
        override fun pokeNow(subId: Int) = Unit
        override fun pokeAfter(delayMillis: Long, subId: Int) {
            delays.add(delayMillis)
        }
    }

    private suspend fun placeholder(
        auto: Boolean = true,
        expiry: Long? = null,
        receivedAt: Long = now,
    ): Long = store.createMmsPlaceholder(
        threadId = 500,
        sender = "+1555",
        text = "mms placeholder",
        receivedAt = receivedAt,
        subId = 0,
        simId = "sim-A",
        mmsExpiry = expiry,
        autoDownload = auto,
    )

    @Test
    fun send9_expiredBeforeDispatchBecomes107() = runBlocking {
        val id = placeholder(expiry = now + 100)
        now += 200
        val transport = FakeTransport()
        val engine = MmsDownloadEngine(db, clock, { snapshot }, transport, trigger = Trigger())
        engine.reconcile()
        val row = queries.message(id)!!
        assertEquals(MessageState.INCOMING_EXPIRED_OR_NOT_AVAILABLE, row.state)
        assertEquals(0, transport.calls)
    }

    @Test
    fun send9_transientRetriesWithBackoffThenSucceeds() = runBlocking {
        val id = placeholder()
        val transport = FakeTransport(MmsDownloadResult(MmsErrorKind.AUTO_RETRY, rawStatus = 0xC2))
        val trigger = Trigger()
        val engine = MmsDownloadEngine(db, clock, { snapshot }, transport, trigger = trigger)
        engine.reconcile()
        val retry = queries.message(id)!!
        assertEquals(MessageState.INCOMING_RETRYING_AUTO_DOWNLOAD, retry.state)
        assertEquals(1, retry.budgetUsed)
        assertEquals(listOf(5_000L), trigger.delays)
        assertEquals(1, transport.calls)

        // not due yet
        now += 1_000
        engine.reconcile()
        assertEquals(1, transport.calls)

        now += 4_000
        transport.result = MmsDownloadResult()
        engine.reconcile()
        assertEquals(MessageState.INCOMING_COMPLETE, queries.message(id)!!.state)
        assertEquals(2, transport.calls)
    }

    @Test
    fun send9_permanentNoRetryBecomes107AndManualRetryBecomes106() = runBlocking {
        val noRetryId = placeholder()
        val noRetry = MmsDownloadEngine(
            db, clock, { snapshot },
            FakeTransport(MmsDownloadResult(MmsErrorKind.NO_RETRY, rawStatus = 0xE3)),
            trigger = Trigger(),
        )
        noRetry.reconcile()
        assertEquals(MessageState.INCOMING_EXPIRED_OR_NOT_AVAILABLE, queries.message(noRetryId)!!.state)

        val manualId = store.createMmsPlaceholder(501, "+1556", "mms 2", now, 0, "sim-A", null, true)
        val manual = MmsDownloadEngine(
            db, clock, { snapshot },
            FakeTransport(MmsDownloadResult(MmsErrorKind.MANUAL_RETRY, rawStatus = 0xE1)),
            trigger = Trigger(),
        )
        manual.reconcile()
        assertEquals(MessageState.INCOMING_DOWNLOAD_FAILED, queries.message(manualId)!!.state)
    }

    @Test
    fun send9_fallbackOnlyOnTransportLevelFailureAndOnlyOnce() = runBlocking {
        val id = placeholder()
        val primary = FakeTransport(MmsDownloadResult(MmsErrorKind.AUTO_RETRY, transportFailure = true))
        val fallback = FakeTransport(MmsDownloadResult())
        val engine = MmsDownloadEngine(db, clock, { snapshot }, primary, fallback, Trigger())
        engine.reconcile()
        assertEquals(1, primary.calls)
        assertEquals(1, fallback.calls)
        assertEquals(MessageState.INCOMING_COMPLETE, queries.message(id)!!.state)

        val id2 = store.createMmsPlaceholder(502, "+1557", "mms 2", now, 0, "sim-A", null, true)
        val primaryRejected = FakeTransport(MmsDownloadResult(MmsErrorKind.NO_RETRY, transportFailure = false))
        val fallback2 = FakeTransport(MmsDownloadResult())
        val engine2 = MmsDownloadEngine(db, clock, { snapshot }, primaryRejected, fallback2, Trigger())
        engine2.reconcile()
        assertEquals(1, primaryRejected.calls)
        assertEquals(0, fallback2.calls)
        assertEquals(MessageState.INCOMING_EXPIRED_OR_NOT_AVAILABLE, queries.message(id2)!!.state)
    }

    @Test
    fun send9_interruptedAutoDownloadHealsToRetryNotTerminal() = runBlocking {
        val id = placeholder()
        // simulate an old process killed while auto-downloading
        db.outboxDao().markDownloading(id, MessageState.INCOMING_AUTO_DOWNLOADING.code, "dead", 1, now)
        val transport = FakeTransport()
        val engine = MmsDownloadEngine(
            db, clock, { snapshot }, transport, trigger = Trigger(), processOwner = "fresh",
        )
        engine.reconcile()
        val healed = queries.message(id)!!
        assertEquals(MessageState.INCOMING_RETRYING_AUTO_DOWNLOAD, healed.state)
        assertEquals(0, healed.budgetUsed)
        assertEquals(0, transport.calls)
        now += 10_000
        engine.reconcile()
        assertEquals(MessageState.INCOMING_COMPLETE, queries.message(id)!!.state)
        assertEquals(1, transport.calls)
    }

    @Test
    fun send9_interruptedManualDownloadReturnsToManualWaiting() = runBlocking {
        val id = placeholder(auto = false)
        // manual request moves 101 -> 102, then dispatch moves 102 -> 103 (simulated dead owner)
        db.openHelper.writableDatabase.execSQL("UPDATE messages SET status = 102 WHERE id = $id")
        db.outboxDao().markDownloading(id, MessageState.INCOMING_MANUAL_DOWNLOADING.code, "dead", 1, now)
        assertEquals(MessageState.INCOMING_MANUAL_DOWNLOADING, queries.message(id)!!.state)
        val transport = FakeTransport()
        val engine = MmsDownloadEngine(
            db, clock, { snapshot }, transport, trigger = Trigger(), processOwner = "fresh",
        )
        engine.reconcile()
        assertEquals(MessageState.INCOMING_YET_TO_MANUAL_DOWNLOAD, queries.message(id)!!.state)
        assertEquals(0, transport.calls)
    }

    @Test
    fun send9_networkDisconnectedWaitsWithoutAttempt() = runBlocking {
        val id = placeholder()
        snapshot = snapshot.copy(networkState = NetworkState.DISCONNECTED)
        val transport = FakeTransport()
        val engine = MmsDownloadEngine(db, clock, { snapshot }, transport, trigger = Trigger())
        engine.reconcile()
        assertEquals(0, transport.calls)
        assertEquals(MessageState.INCOMING_RETRYING_AUTO_DOWNLOAD, queries.message(id)!!.state)
        snapshot = snapshot.copy(networkState = NetworkState.CONNECTED)
        engine.reconcile()
        assertEquals(MessageState.INCOMING_COMPLETE, queries.message(id)!!.state)
    }
}
