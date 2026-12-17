package dev.bipinnatus.messaging.arch.data.queue

import dev.bipinnatus.messaging.arch.data.db.ValidationDatabase
import dev.bipinnatus.messaging.arch.data.store.IncomingSms
import dev.bipinnatus.messaging.arch.data.store.MessageStore
import dev.bipinnatus.messaging.arch.data.store.ReadQueries
import dev.bipinnatus.messaging.arch.model.EngineClock
import dev.bipinnatus.messaging.arch.model.MessageState
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * Regression guard discovered through the TLA+ outbox model / trace fuzzing:
 * a stale delivery report must not move a queued/awaiting/sending row (new epoch)
 * to DELIVERED/FAILED, and must not downgrade DELIVERED or double-fail FAILED.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LateDeliveryReportGuardTest {

    private lateinit var db: ValidationDatabase
    private lateinit var store: MessageStore
    private lateinit var queries: ReadQueries
    private var now = 1_000_000L
    private val clock = EngineClock { now }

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

    private suspend fun outgoing(): Pair<Long, String> {
        val conv = store.ingestIncoming(
            IncomingSms(1, "+1001", "seed", now, 0, "content://sms/seed-${now}"),
        ).conversationId
        val id = store.createOutgoing(conv, "hello", 0, "sim-A", now, recipient = "+1001")!!
        val msg = queries.message(id)!!
        return id to msg.smsMessageUri!!
    }

    private suspend fun report(uri: String, code: Int, format: String? = "3gpp") =
        DeliveryReportProcessor(db, clock, object : TelephonyGateway {
            override suspend fun updateSmsStatus(messageUri: String, state: MessageState, now: Long) = true
        }).process(uri, code, format, now)

    private fun forceStatus(id: Long, status: Int) {
        db.openHelper.writableDatabase.execSQL("UPDATE messages SET status = $status WHERE id = $id")
    }

    @Test
    fun queuedRowIsNotSettledByDeliveryReport() = runBlocking {
        val (id, uri) = outgoing()
        assertEquals(MessageState.OUTGOING_YET_TO_SEND.code, queries.message(id)!!.state.code)
        assertEquals(DeliveryReportOutcome.NO_CHANGE, report(uri, code = 0))
        assertEquals(DeliveryReportOutcome.NO_CHANGE, report(uri, code = 64))
        assertEquals(MessageState.OUTGOING_YET_TO_SEND.code, queries.message(id)!!.state.code)
    }

    @Test
    fun awaitingRetryAndSendingRowsIgnoreDeliveryReports() = runBlocking {
        val (id, uri) = outgoing()
        // simulate retryable failure -> AWAITING_RETRY(7)
        db.openHelper.writableDatabase.execSQL(
            "UPDATE messages SET status = 7, budget_used = 1 WHERE id = $id",
        )
        assertEquals(DeliveryReportOutcome.NO_CHANGE, report(uri, 0))
        assertEquals(DeliveryReportOutcome.NO_CHANGE, report(uri, 64))
        assertEquals(MessageState.OUTGOING_AWAITING_RETRY.code, queries.message(id)!!.state.code)

        // simulate in-flight SENDING(5)
        db.openHelper.writableDatabase.execSQL("UPDATE messages SET status = 5 WHERE id = $id")
        assertEquals(DeliveryReportOutcome.NO_CHANGE, report(uri, 0))
        assertEquals(DeliveryReportOutcome.NO_CHANGE, report(uri, 64))
        assertEquals(MessageState.OUTGOING_SENDING.code, queries.message(id)!!.state.code)
    }

    @Test
    fun failedRowIgnoresFailureReportButAllowsLateDeliveryUpgrade() = runBlocking {
        val (id, uri) = outgoing()
        db.outboxDao().markFailed(id, now, MessageState.OUTGOING_FAILED.code, "NO_SERVICE")
        val epochBefore = failureEpoch(id)
        assertEquals(DeliveryReportOutcome.NO_CHANGE, report(uri, 64))
        assertEquals(MessageState.OUTGOING_FAILED.code, queries.message(id)!!.state.code)
        assertEquals(epochBefore, failureEpoch(id))

        // a late proof of delivery upgrades FAILED -> DELIVERED
        assertEquals(DeliveryReportOutcome.UPDATED, report(uri, 0))
        assertEquals(MessageState.OUTGOING_DELIVERED.code, queries.message(id)!!.state.code)
    }

    @Test
    fun deliveredRowStaysDeliveredOnFailureReport() = runBlocking {
        val (id, uri) = outgoing()
        forceStatus(id, MessageState.OUTGOING_SENDING.code)
        db.outboxDao().markComplete(id, now)
        assertEquals(DeliveryReportOutcome.UPDATED, report(uri, 0))
        assertEquals(MessageState.OUTGOING_DELIVERED.code, queries.message(id)!!.state.code)
        assertEquals(DeliveryReportOutcome.NO_CHANGE, report(uri, 64))
        assertEquals(MessageState.OUTGOING_DELIVERED.code, queries.message(id)!!.state.code)
    }

    @Test
    fun completeRowCanBeDowngradedToFailedByFailureReport() = runBlocking {
        val (id, uri) = outgoing()
        forceStatus(id, MessageState.OUTGOING_SENDING.code)
        db.outboxDao().markComplete(id, now)
        assertEquals(DeliveryReportOutcome.UPDATED, report(uri, 64))
        assertEquals(MessageState.OUTGOING_FAILED.code, queries.message(id)!!.state.code)
    }

    private fun failureEpoch(id: Long): Int =
        db.openHelper.readableDatabase.query(
            "SELECT failure_epoch FROM messages WHERE id = $id",
        ).use { c ->
            c.moveToFirst()
            c.getInt(0)
        }
}
