package dev.bipinnatus.messaging.arch.data.queue

import dev.bipinnatus.messaging.arch.model.DeliveryReportPolicy
import dev.bipinnatus.messaging.arch.model.FailureReason
import dev.bipinnatus.messaging.arch.model.MessageState
import dev.bipinnatus.messaging.arch.model.SimIdentity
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
class OutboxCarrierTest : OutboxTestBase() {

    @Test
    fun send5_simRemovedWaitsThenSameSimResumes() = runBlocking {
        val id = newOutgoing()
        val engine = engine()
        val initial = row(id)
        snapshot = snapshot.copy(activeSims = emptyList())

        engine.drain(TEST_SUB_ID)

        assertEquals(initial, row(id))
        assertTrue(transport.requests.isEmpty())
        assertTrue(gateway.calls.isEmpty())
        assertTrue(trigger.pokesAfter.isEmpty())

        snapshot = snapshot.copy(activeSims = listOf(SimIdentity(TEST_SUB_ID, TEST_SIM_ID)))
        transport.enqueueCodes(SmsResultCodes.RESULT_OK)
        engine.drain(TEST_SUB_ID)
        assertEquals(MessageState.OUTGOING_COMPLETE.code, row(id).status)
        assertEquals(1, transport.requests.size)
    }

    @Test
    fun send5_recycledSubIdDifferentSimNeverSends() = runBlocking {
        val id = newOutgoing()
        val engine = engine()
        snapshot = snapshot.copy(activeSims = listOf(SimIdentity(TEST_SUB_ID, "sim-other")))

        engine.drain(TEST_SUB_ID)

        assertTrue(transport.requests.isEmpty())
        assertEquals(MessageState.OUTGOING_YET_TO_SEND.code, row(id).status)
        assertEquals(0, row(id).budgetUsed)

        snapshot = snapshot.copy(activeSims = listOf(SimIdentity(TEST_SUB_ID, TEST_SIM_ID)))
        transport.enqueueCodes(SmsResultCodes.RESULT_OK)
        engine.drain(TEST_SUB_ID)
        assertEquals(MessageState.OUTGOING_COMPLETE.code, row(id).status)
        assertEquals(1, transport.requests.size)
    }

    @Test
    fun send5_simChangedPausesAwaitingRetryUntilOriginalSimReturns() = runBlocking {
        val id = newOutgoing()
        val engine = engine()
        transport.enqueueCodes(SmsResultCodes.RESULT_ERROR_NO_SERVICE)
        engine.drain(TEST_SUB_ID)
        val waiting = row(id)
        assertEquals(MessageState.OUTGOING_AWAITING_RETRY.code, waiting.status)

        clock.now = waiting.nextAttemptAt
        snapshot = snapshot.copy(activeSims = listOf(SimIdentity(TEST_SUB_ID, "sim-other")))
        engine.drain(TEST_SUB_ID)
        assertEquals(1, transport.requests.size)
        assertEquals(MessageState.OUTGOING_AWAITING_RETRY.code, row(id).status)
        assertEquals(1, row(id).budgetUsed)

        snapshot = snapshot.copy(activeSims = listOf(SimIdentity(TEST_SUB_ID, TEST_SIM_ID)))
        transport.enqueueCodes(SmsResultCodes.RESULT_OK)
        engine.drain(TEST_SUB_ID)
        assertEquals(MessageState.OUTGOING_COMPLETE.code, row(id).status)
        assertEquals(2, transport.requests.size)
    }

    @Test
    fun send5_lateDeliveryReportAfterSimRemovalStillSettles() = runBlocking {
        val id = newOutgoing()
        val uri = uriOf(id)
        transport.enqueueCodes(SmsResultCodes.RESULT_OK)
        engine().drain(TEST_SUB_ID)
        assertEquals(MessageState.OUTGOING_COMPLETE.code, row(id).status)

        snapshot = snapshot.copy(activeSims = emptyList())
        val processor = DeliveryReportProcessor(db, clock, gateway)
        val outcome = processor.process(uri, DeliveryReportPolicy.STATUS_COMPLETE, null, clock.now)

        assertEquals(DeliveryReportOutcome.UPDATED, outcome)
        assertEquals(MessageState.OUTGOING_DELIVERED.code, row(id).status)
        assertEquals(MessageState.OUTGOING_DELIVERED, gateway.states[uri])
    }

    @Test
    fun send7_resendOnlyFromFailedAndResetsState() = runBlocking {
        val id = newOutgoing()
        val engine = engine()
        assertFalse(store.resend(id, clock.now + 99))
        assertEquals(MessageState.OUTGOING_YET_TO_SEND.code, row(id).status)
        assertEquals(0, row(id).epoch)

        transport.enqueueCodes(SmsResultCodes.RESULT_ERROR_NULL_PDU)
        engine.drain(TEST_SUB_ID)
        assertEquals(MessageState.OUTGOING_FAILED.code, row(id).status)

        val t1 = clock.now + 1_000
        assertTrue(store.resend(id, t1))
        val resent = row(id)
        assertEquals(MessageState.OUTGOING_YET_TO_SEND.code, resent.status)
        assertEquals(1, resent.epoch)
        assertEquals(0, resent.attemptId)
        assertEquals(0, resent.budgetUsed)
        assertEquals(t1, resent.retryStartTimestamp)
        assertEquals(t1, resent.nextAttemptAt)
        assertNull(resent.reason)
        assertNull(resent.inFlightOwner)
        assertNull(resent.inFlightBoot)

        assertFalse(store.resend(id, t1 + 500))
        assertEquals(1, row(id).epoch)
        assertEquals(MessageState.OUTGOING_YET_TO_SEND.code, row(id).status)
    }

    @Test
    fun send7_oldEpochReceiptIgnoredWhileNewEpochInFlight() = runBlocking {
        val id = newOutgoing()
        val uri = uriOf(id)
        transport.enqueueCodes(SmsResultCodes.RESULT_ERROR_NO_SERVICE)
        val engine = engine()
        engine.drain(TEST_SUB_ID)
        for (i in 0 until 3) {
            val r = row(id)
            clock.now = r.nextAttemptAt
            transport.enqueueCodes(SmsResultCodes.RESULT_ERROR_NO_SERVICE)
            engine.drain(TEST_SUB_ID)
        }
        val failed = row(id)
        assertEquals(MessageState.OUTGOING_FAILED.code, failed.status)
        assertEquals(0, failed.epoch)

        val resendAt = clock.now + 100_000
        assertTrue(store.resend(id, resendAt))
        clock.now = resendAt
        val processor = receiptProcessor()
        processor.arm(uri, epoch = 0, attemptId = failed.attemptId, partsTotal = 1, now = clock.now)
        assertFalse(
            processor.onSentReceipt(
                uri,
                0,
                failed.attemptId,
                1,
                SmsResultCodes.RESULT_OK,
                clock.now,
            ),
        )
        assertEquals(MessageState.OUTGOING_YET_TO_SEND.code, row(id).status)

        var oldEpochInFlightResult = true
        transport.enqueueHandler { request ->
            oldEpochInFlightResult =
                processor.onSentReceipt(uri, 0, 1, 1, SmsResultCodes.RESULT_OK, clock.now)
            TransportResult(listOf(SmsResultCodes.RESULT_OK))
        }
        engine.drain(TEST_SUB_ID)

        assertFalse(oldEpochInFlightResult)
        val sent = row(id)
        assertEquals(MessageState.OUTGOING_COMPLETE.code, sent.status)
        assertEquals(1, sent.epoch)
        assertEquals(1, transport.requests.last().epoch)
        assertEquals(1, transport.requests.last().attemptId)
        assertEquals(uri, transport.requests.last().messageUri)
    }

    @Test
    fun send7_resendFailsThroughFullNewBudget() = runBlocking {
        val id = newOutgoing()
        val engine = engine()
        transport.enqueueCodes(SmsResultCodes.RESULT_ERROR_NO_SERVICE)
        engine.drain(TEST_SUB_ID)
        for (i in 0 until 3) {
            val r = row(id)
            clock.now = r.nextAttemptAt
            transport.enqueueCodes(SmsResultCodes.RESULT_ERROR_NO_SERVICE)
            engine.drain(TEST_SUB_ID)
        }
        assertEquals(MessageState.OUTGOING_FAILED.code, row(id).status)
        assertEquals(0, row(id).epoch)

        val resendAt = clock.now + 1_000
        assertTrue(store.resend(id, resendAt))
        clock.now = resendAt
        assertEquals(0, row(id).budgetUsed)

        for (i in 0 until 3) {
            transport.enqueueCodes(SmsResultCodes.RESULT_ERROR_NO_SERVICE)
            engine.drain(TEST_SUB_ID)
            val r = row(id)
            assertEquals(1, r.epoch)
            assertEquals(MessageState.OUTGOING_AWAITING_RETRY.code, r.status)
            assertEquals(i + 1, r.budgetUsed)
            clock.now = r.nextAttemptAt
        }
        transport.enqueueCodes(SmsResultCodes.RESULT_ERROR_NO_SERVICE)
        engine.drain(TEST_SUB_ID)
        val failedAgain = row(id)
        assertEquals(1, failedAgain.epoch)
        assertEquals(MessageState.OUTGOING_FAILED.code, failedAgain.status)
        assertEquals(FailureReason.NO_SERVICE.name, failedAgain.reason)
    }

    @Test
    fun send7_telephonyLostMarksTerminalFailed() = runBlocking {
        val id = newOutgoing()
        val uri = uriOf(id)
        gateway.fail = true
        engine().drain(TEST_SUB_ID)

        val r = row(id)
        assertEquals(MessageState.OUTGOING_FAILED.code, r.status)
        assertEquals(FailureReason.TELEPHONY_LOST.name, r.reason)
        assertEquals(1, r.failureEpoch)
        assertTrue(transport.requests.isEmpty())
        assertEquals(listOf(uri to MessageState.OUTGOING_SENDING), gateway.calls)
        assertFalse(gateway.states.containsKey(uri))
    }
}
