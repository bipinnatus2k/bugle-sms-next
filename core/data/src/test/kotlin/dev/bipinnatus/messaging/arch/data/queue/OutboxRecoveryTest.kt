package dev.bipinnatus.messaging.arch.data.queue

import dev.bipinnatus.messaging.arch.model.FailureReason
import dev.bipinnatus.messaging.arch.model.MessageState
import dev.bipinnatus.messaging.arch.model.RetryLimits
import dev.bipinnatus.messaging.arch.model.SmsResultCodes
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class OutboxRecoveryTest : OutboxTestBase() {

    @Test
    fun send3_processKillHealsToInterruptedWithoutConsumingBudget() = runBlocking {
        val id = newOutgoing()
        val uri = uriOf(id)
        val t0 = clock.now
        outbox.markSending(id, t0, owner = "dead-engine", bootId = 1)
        val processor = receiptProcessor()
        processor.arm(uri, 0, 1, partsTotal = 1, now = t0)

        clock.now = t0 + 2_000
        val newEngine = engine(owner = "engine-b")
        newEngine.reconcile()

        val healed = row(id)
        assertEquals(MessageState.OUTGOING_AWAITING_RETRY.code, healed.status)
        assertEquals(FailureReason.INTERRUPTED.name, healed.reason)
        assertEquals(0, healed.budgetUsed)
        assertEquals(1, healed.attemptId)
        assertEquals(t0 + RetryLimits.RECEIPT_GRACE_MS, healed.nextAttemptAt)
        assertTrue(transport.requests.isEmpty())

        // A stale receipt for the dead attempt must not settle the healed row.
        assertFalse(processor.onSentReceipt(uri, 0, 1, 1, SmsResultCodes.RESULT_OK, clock.now))
        assertEquals(MessageState.OUTGOING_AWAITING_RETRY.code, row(id).status)
        assertNull(outbox.partsTotal(uri, 0, 1))

        // Nothing is sent before the grace window elapses.
        clock.now = healed.nextAttemptAt - 1
        newEngine.drain(TEST_SUB_ID)
        assertTrue(transport.requests.isEmpty())

        clock.now = healed.nextAttemptAt
        transport.enqueueCodes(SmsResultCodes.RESULT_OK)
        newEngine.drain(TEST_SUB_ID)
        assertEquals(MessageState.OUTGOING_COMPLETE.code, row(id).status)
        assertEquals(1, transport.requests.size)
        assertEquals(2, transport.requests.last().attemptId)
    }

    @Test
    fun send3_reconcileLeavesOwnInFlightRowAlone() = runBlocking {
        val id = newOutgoing()
        val t0 = clock.now
        outbox.markSending(id, t0, owner = "engine-a", bootId = 1)

        engine(owner = "engine-a").reconcile()

        val r = row(id)
        assertEquals(MessageState.OUTGOING_SENDING.code, r.status)
        assertEquals("engine-a", r.inFlightOwner)
        assertTrue(transport.requests.isEmpty())
    }

    @Test
    fun send4_rebootStaleInFlightIsHealedByBootId() = runBlocking {
        val id = newOutgoing()
        val t0 = clock.now
        outbox.markSending(id, t0, owner = "engine-a", bootId = 1)
        snapshot = snapshot.copy(bootId = 2)
        clock.now = t0 + 1_000

        engine(owner = "engine-a").reconcile()

        val r = row(id)
        assertEquals(MessageState.OUTGOING_AWAITING_RETRY.code, r.status)
        assertEquals(FailureReason.INTERRUPTED.name, r.reason)
        assertEquals(MessageState.OUTGOING_AWAITING_RETRY, gateway.states[uriOf(id)])
        assertTrue(transport.requests.isEmpty())
    }

    @Test
    fun send4_windowExpiredBecomesFailedWindowExpired() = runBlocking {
        val id = newOutgoing()
        clock.now += RetryLimits.RESEND_WINDOW_MS

        engine().drain(TEST_SUB_ID)

        val r = row(id)
        assertEquals(MessageState.OUTGOING_FAILED.code, r.status)
        assertEquals(FailureReason.WINDOW_EXPIRED.name, r.reason)
        assertEquals(1, r.failureEpoch)
        assertEquals(MessageState.OUTGOING_FAILED, gateway.states[uriOf(id)])
        assertTrue(transport.requests.isEmpty())
    }

    @Test
    fun send4_receiptAlreadyCompleteSettlesInReconcileInsteadOfInterrupting() = runBlocking {
        val id = newOutgoing()
        val uri = uriOf(id)
        val t0 = clock.now
        outbox.markSending(id, t0, owner = "old-engine", bootId = 1)
        outbox.armExpectation(uri, 0, 1, partsTotal = 1, now = t0)
        outbox.insertReceipt(uri, 0, 1, partId = 1, code = SmsResultCodes.RESULT_OK, now = t0)
        snapshot = snapshot.copy(bootId = 2)
        clock.now = t0 + 500

        engine(owner = "new-engine").reconcile()

        val settled = row(id)
        assertEquals(MessageState.OUTGOING_COMPLETE.code, settled.status)
        assertNull(settled.reason)
        assertEquals(MessageState.OUTGOING_COMPLETE, gateway.states[uri])
        assertNull(outbox.partsTotal(uri, 0, 1))
        assertEquals(0, outbox.receiptCount(uri, 0, 1))
        assertTrue(transport.requests.isEmpty())
    }

    @Test
    fun send4_lateReceiptBeforeReconcileSettlesInFlightRow() = runBlocking {
        val id = newOutgoing()
        val uri = uriOf(id)
        val t0 = clock.now
        outbox.markSending(id, t0, owner = "old-engine", bootId = 1)
        snapshot = snapshot.copy(bootId = 2)
        val processor = receiptProcessor()
        processor.arm(uri, 0, 1, partsTotal = 1, now = t0)

        assertTrue(processor.onSentReceipt(uri, 0, 1, 1, SmsResultCodes.RESULT_OK, clock.now))

        assertEquals(MessageState.OUTGOING_COMPLETE.code, row(id).status)
        assertEquals(MessageState.OUTGOING_COMPLETE, gateway.states[uri])
        engine(owner = "new-engine").reconcile()
        assertEquals(MessageState.OUTGOING_COMPLETE.code, row(id).status)
        assertTrue(transport.requests.isEmpty())
    }
}
