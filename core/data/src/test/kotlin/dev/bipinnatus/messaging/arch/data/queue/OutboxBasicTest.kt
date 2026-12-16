package dev.bipinnatus.messaging.arch.data.queue

import dev.bipinnatus.messaging.arch.model.FailureReason
import dev.bipinnatus.messaging.arch.model.MessageState
import dev.bipinnatus.messaging.arch.model.RadioState
import dev.bipinnatus.messaging.arch.model.RetryLimits
import dev.bipinnatus.messaging.arch.model.SmsResultCodes
import dev.bipinnatus.messaging.arch.model.SmsRole
import dev.bipinnatus.messaging.arch.model.UserRole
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
class OutboxBasicTest : OutboxTestBase() {

    @Test
    fun send1_successSettlesCompleteAndGateway() = runBlocking {
        val id = newOutgoing()
        val uri = uriOf(id)
        transport.enqueueCodes(SmsResultCodes.RESULT_OK)
        engine().drain(TEST_SUB_ID)

        val settled = row(id)
        assertEquals(MessageState.OUTGOING_COMPLETE.code, settled.status)
        assertNull(settled.reason)
        assertEquals(1, settled.attemptId)
        assertEquals(MessageState.OUTGOING_COMPLETE, gateway.states[uri])
        assertEquals(MessageState.OUTGOING_SENDING, gateway.calls.first().second)
        assertEquals(MessageState.OUTGOING_COMPLETE, gateway.calls.last().second)

        val request = transport.requests.single()
        assertEquals(id, request.messageId)
        assertEquals(uri, request.messageUri)
        assertEquals("+15550002222", request.recipient)
        assertEquals("hello", request.text)
        assertEquals(TEST_SUB_ID, request.subId)
        assertEquals(0, request.epoch)
        assertEquals(1, request.attemptId)
        assertEquals(1, request.partsTotal)
    }

    @Test
    fun send1_duplicateSentReceiptIsIdempotent() = runBlocking {
        val id = newOutgoing()
        val uri = uriOf(id)
        transport.enqueueCodes(SmsResultCodes.RESULT_OK)
        engine().drain(TEST_SUB_ID)

        val processor = receiptProcessor()
        assertFalse(processor.onSentReceipt(uri, 0, 1, 1, SmsResultCodes.RESULT_OK, clock.now))
        assertEquals(MessageState.OUTGOING_COMPLETE.code, row(id).status)
        assertEquals(1, transport.requests.size)
        assertEquals(1, gateway.calls.count { it.second == MessageState.OUTGOING_COMPLETE })
    }

    @Test
    fun send1_multipartMixedCodesTakesWorst() = runBlocking {
        val id = newOutgoing()
        val uri = uriOf(id)
        val now = clock.now
        outbox.markSending(id, now, "test", 1)
        val processor = receiptProcessor()
        processor.arm(uri, 0, 1, partsTotal = 2, now = now)

        assertFalse(processor.onSentReceipt(uri, 0, 1, 1, SmsResultCodes.RESULT_OK, now))
        assertTrue(
            processor.onSentReceipt(
                uri,
                0,
                1,
                2,
                SmsResultCodes.RESULT_ERROR_GENERIC_FAILURE,
                now,
            ),
        )

        val retry = row(id)
        assertEquals(MessageState.OUTGOING_AWAITING_RETRY.code, retry.status)
        assertEquals(FailureReason.GENERIC_FAILURE.name, retry.reason)
        assertEquals(1, retry.budgetUsed)
        assertEquals(now + RetryLimits.backoffDelayMs(1), retry.nextAttemptAt)
        assertEquals(MessageState.OUTGOING_AWAITING_RETRY, gateway.states[uri])
        assertNull(outbox.partsTotal(uri, 0, 1))
        assertEquals(0, outbox.receiptCount(uri, 0, 1))
    }

    @Test
    fun send1_multipartNullPduIsTerminal() = runBlocking {
        val id = newOutgoing()
        val uri = uriOf(id)
        val now = clock.now
        outbox.markSending(id, now, "test", 1)
        val processor = receiptProcessor()
        processor.arm(uri, 0, 1, partsTotal = 2, now = now)

        assertFalse(processor.onSentReceipt(uri, 0, 1, 1, SmsResultCodes.RESULT_OK, now))
        assertTrue(
            processor.onSentReceipt(uri, 0, 1, 2, SmsResultCodes.RESULT_ERROR_NULL_PDU, now),
        )

        val failed = row(id)
        assertEquals(MessageState.OUTGOING_FAILED.code, failed.status)
        assertEquals(FailureReason.NULL_PDU.name, failed.reason)
        assertEquals(MessageState.OUTGOING_FAILED, gateway.states[uri])
    }

    @Test
    fun send1_duplicatePartReceiptDoesNotSettleEarly() = runBlocking {
        val id = newOutgoing()
        val uri = uriOf(id)
        val now = clock.now
        outbox.markSending(id, now, "test", 1)
        val processor = receiptProcessor()
        processor.arm(uri, 0, 1, partsTotal = 2, now = now)

        assertFalse(processor.onSentReceipt(uri, 0, 1, 1, SmsResultCodes.RESULT_OK, now))
        assertFalse(processor.onSentReceipt(uri, 0, 1, 1, SmsResultCodes.RESULT_OK, now))
        assertEquals(1, outbox.receiptCount(uri, 0, 1))
        assertEquals(MessageState.OUTGOING_SENDING.code, row(id).status)

        assertTrue(processor.onSentReceipt(uri, 0, 1, 2, SmsResultCodes.RESULT_OK, now))
        assertEquals(MessageState.OUTGOING_COMPLETE.code, row(id).status)
    }

    @Test
    fun send1_transportMultiCodeResultTakesWorst() = runBlocking {
        val id = newOutgoing()
        transport.enqueueCodes(
            SmsResultCodes.RESULT_OK,
            SmsResultCodes.RESULT_ERROR_GENERIC_FAILURE,
        )
        engine().drain(TEST_SUB_ID)

        val failed = row(id)
        assertEquals(MessageState.OUTGOING_AWAITING_RETRY.code, failed.status)
        assertEquals(FailureReason.GENERIC_FAILURE.name, failed.reason)
        assertEquals(1, failed.budgetUsed)
    }

    @Test
    fun send2_retryableFailureSchedulesBackoffAndRetriesAfterDue() = runBlocking {
        val id = newOutgoing()
        val uri = uriOf(id)
        val t0 = clock.now
        transport.enqueueCodes(SmsResultCodes.RESULT_ERROR_NO_SERVICE)
        val engine = engine()
        engine.drain(TEST_SUB_ID)

        val waiting = row(id)
        assertEquals(MessageState.OUTGOING_AWAITING_RETRY.code, waiting.status)
        assertEquals(FailureReason.NO_SERVICE.name, waiting.reason)
        assertEquals(1, waiting.budgetUsed)
        assertEquals(t0 + RetryLimits.backoffDelayMs(1), waiting.nextAttemptAt)
        assertEquals(MessageState.OUTGOING_AWAITING_RETRY, gateway.states[uri])
        assertEquals(listOf(RetryLimits.backoffDelayMs(1) to TEST_SUB_ID), trigger.pokesAfter)
        assertEquals(1, transport.requests.size)

        engine.drain(TEST_SUB_ID)
        clock.now = waiting.nextAttemptAt - 1
        engine.drain(TEST_SUB_ID)
        assertEquals(1, transport.requests.size)
        assertEquals(MessageState.OUTGOING_AWAITING_RETRY.code, row(id).status)

        clock.now = waiting.nextAttemptAt
        transport.enqueueCodes(SmsResultCodes.RESULT_OK)
        engine.drain(TEST_SUB_ID)
        assertEquals(MessageState.OUTGOING_COMPLETE.code, row(id).status)
        assertEquals(2, transport.requests.size)
        assertEquals(2, transport.requests.last().attemptId)
    }

    @Test
    fun send2_threeRetriesExhaustBudgetThenFail() = runBlocking {
        val id = newOutgoing()
        val uri = uriOf(id)
        val engine = engine()
        for (i in 0 until 3) {
            transport.enqueueCodes(SmsResultCodes.RESULT_ERROR_NO_SERVICE)
            engine.drain(TEST_SUB_ID)
            val r = row(id)
            assertEquals(MessageState.OUTGOING_AWAITING_RETRY.code, r.status)
            assertEquals(i + 1, r.budgetUsed)
            assertEquals(RetryLimits.backoffDelayMs(i + 1), r.nextAttemptAt - clock.now)
            clock.now = r.nextAttemptAt
        }
        transport.enqueueCodes(SmsResultCodes.RESULT_ERROR_NO_SERVICE)
        engine.drain(TEST_SUB_ID)

        val failed = row(id)
        assertEquals(MessageState.OUTGOING_FAILED.code, failed.status)
        assertEquals(FailureReason.NO_SERVICE.name, failed.reason)
        assertEquals(MessageState.OUTGOING_FAILED, gateway.states[uri])
        assertEquals(4, transport.requests.size)
        assertEquals(
            listOf(
                RetryLimits.backoffDelayMs(1) to TEST_SUB_ID,
                RetryLimits.backoffDelayMs(2) to TEST_SUB_ID,
                RetryLimits.backoffDelayMs(3) to TEST_SUB_ID,
            ),
            trigger.pokesAfter,
        )
    }

    @Test
    fun send2_genericFailureRetriesUnderNewPolicy() = runBlocking {
        val id = newOutgoing()
        transport.enqueueCodes(SmsResultCodes.RESULT_ERROR_GENERIC_FAILURE)
        engine().drain(TEST_SUB_ID)

        val r = row(id)
        assertEquals(MessageState.OUTGOING_AWAITING_RETRY.code, r.status)
        assertEquals(FailureReason.GENERIC_FAILURE.name, r.reason)
        assertEquals(1, r.budgetUsed)
        assertEquals(1, transport.requests.size)
    }

    @Test
    fun send2_emergencyNumberIsTerminalState9() = runBlocking {
        val id = newOutgoing(recipient = "911")
        val config = QueueConfig(isEmergencyNumber = { it == "911" })
        transport.enqueueCodes(SmsResultCodes.RESULT_ERROR_GENERIC_FAILURE)
        engine(config).drain(TEST_SUB_ID)

        val r = row(id)
        assertEquals(MessageState.OUTGOING_FAILED_EMERGENCY_NUMBER.code, r.status)
        assertEquals(FailureReason.EMERGENCY_NUMBER.name, r.reason)
        assertEquals(
            MessageState.OUTGOING_FAILED_EMERGENCY_NUMBER,
            gateway.states[uriOf(id)],
        )
        assertTrue(trigger.pokesAfter.isEmpty())
        assertEquals(1, transport.requests.size)
    }

    @Test
    fun send2_radioOffWaitsWithoutBudgetAndResumesWhenRadioOn() = runBlocking {
        val id = newOutgoing()
        val uri = uriOf(id)
        transport.enqueueCodes(SmsResultCodes.RESULT_ERROR_RADIO_OFF)
        val engine = engine()
        engine.drain(TEST_SUB_ID)

        val wait = row(id)
        assertEquals(MessageState.OUTGOING_AWAITING_RETRY.code, wait.status)
        assertEquals(FailureReason.RADIO_OFF.name, wait.reason)
        assertEquals(0, wait.budgetUsed)
        assertEquals(clock.now, wait.nextAttemptAt)
        assertTrue(trigger.pokesAfter.isEmpty())
        assertEquals(MessageState.OUTGOING_AWAITING_RETRY, gateway.states[uri])

        snapshot = snapshot.copy(radioState = RadioState.OFF)
        engine.drain(TEST_SUB_ID)
        assertEquals(1, transport.requests.size)

        snapshot = snapshot.copy(radioState = RadioState.ON)
        transport.enqueueCodes(SmsResultCodes.RESULT_OK)
        engine.drain(TEST_SUB_ID)
        assertEquals(MessageState.OUTGOING_COMPLETE.code, row(id).status)
        assertEquals(2, transport.requests.size)
        assertEquals(2, transport.requests.last().attemptId)
    }

    @Test
    fun timeout_transportDelayBecomesRetryableTimeout() = runBlocking {
        val id = newOutgoing()
        transport.enqueueDelay(500, TransportResult(listOf(SmsResultCodes.RESULT_OK)))
        engine(QueueConfig(sendTimeoutMs = 30)).drain(TEST_SUB_ID)

        val r = row(id)
        assertEquals(MessageState.OUTGOING_AWAITING_RETRY.code, r.status)
        assertEquals(FailureReason.TIMEOUT.name, r.reason)
        assertEquals(1, r.budgetUsed)
        assertEquals(clock.now + RetryLimits.backoffDelayMs(1), r.nextAttemptAt)
    }

    @Test
    fun timeout_transportExceptionBecomesRetryableTimeout() = runBlocking {
        val id = newOutgoing()
        transport.enqueueThrow(IllegalStateException("boom"))
        engine().drain(TEST_SUB_ID)

        val r = row(id)
        assertEquals(MessageState.OUTGOING_AWAITING_RETRY.code, r.status)
        assertEquals(FailureReason.TIMEOUT.name, r.reason)
        assertEquals(1, r.budgetUsed)
    }

    @Test
    fun timeout_transportFlagBecomesRetryableTimeout() = runBlocking {
        val id = newOutgoing()
        transport.enqueue(TransportResult(timedOut = true))
        engine().drain(TEST_SUB_ID)

        val r = row(id)
        assertEquals(MessageState.OUTGOING_AWAITING_RETRY.code, r.status)
        assertEquals(FailureReason.TIMEOUT.name, r.reason)
        assertEquals(1, r.budgetUsed)
    }

    @Test
    fun trigger_pokeAfterMatchesBackoffBudget() = runBlocking {
        val id = newOutgoing()
        val engine = engine()
        for (budget in 1..3) {
            transport.enqueueCodes(SmsResultCodes.RESULT_ERROR_NO_SERVICE)
            engine.drain(TEST_SUB_ID)
            val r = row(id)
            assertEquals(budget, r.budgetUsed)
            clock.now = r.nextAttemptAt
        }
        assertEquals(
            listOf(
                RetryLimits.backoffDelayMs(1) to TEST_SUB_ID,
                RetryLimits.backoffDelayMs(2) to TEST_SUB_ID,
                RetryLimits.backoffDelayMs(3) to TEST_SUB_ID,
            ),
            trigger.pokesAfter,
        )
        assertTrue(trigger.pokesNow.isEmpty())
    }

    @Test
    fun send6_notDefaultSmsAppPausesWithoutConsumingBudget() = runBlocking {
        val id = newOutgoing()
        snapshot = snapshot.copy(smsRole = SmsRole.NOT_DEFAULT)
        val engine = engine()
        engine.drain(TEST_SUB_ID)

        val paused = row(id)
        assertEquals(MessageState.OUTGOING_YET_TO_SEND.code, paused.status)
        assertNull(paused.reason)
        assertEquals(0, paused.budgetUsed)
        assertEquals(0, paused.attemptId)
        assertTrue(transport.requests.isEmpty())
        assertTrue(gateway.calls.isEmpty())
        assertTrue(trigger.pokesAfter.isEmpty())

        snapshot = snapshot.copy(smsRole = SmsRole.DEFAULT_APP)
        transport.enqueueCodes(SmsResultCodes.RESULT_OK)
        engine.drain(TEST_SUB_ID)
        assertEquals(MessageState.OUTGOING_COMPLETE.code, row(id).status)
        assertEquals(1, transport.requests.size)
    }

    @Test
    fun send6_secondaryUserPausesWithoutMutation() = runBlocking {
        val id = newOutgoing()
        snapshot = snapshot.copy(userRole = UserRole.SECONDARY)
        val before = row(id)

        engine().drain(TEST_SUB_ID)

        assertEquals(before, row(id))
        assertTrue(transport.requests.isEmpty())
        assertTrue(gateway.calls.isEmpty())
        assertTrue(trigger.pokesAfter.isEmpty())
    }
}
