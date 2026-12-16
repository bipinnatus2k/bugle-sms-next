package dev.bipinnatus.messaging.arch.data.queue

import dev.bipinnatus.messaging.arch.model.DeliveryReportPolicy
import dev.bipinnatus.messaging.arch.model.MessageState
import dev.bipinnatus.messaging.arch.model.RadioState
import dev.bipinnatus.messaging.arch.model.SmsResultCodes
import dev.bipinnatus.messaging.arch.model.SmsRole
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DeliveryReportTest : OutboxTestBase() {

    private fun gpp2Complete(): Int = 0x00020000
    private fun gpp2Failed(): Int = 0x03000000
    private fun gpp2Pending(): Int = 0x02000000

    @Test
    fun send8_gpp2CompleteNormalizesToDelivered() = runBlocking {
        val id = newOutgoing()
        val uri = uriOf(id)
        transport.enqueueCodes(SmsResultCodes.RESULT_OK)
        engine().drain(TEST_SUB_ID)
        assertEquals(MessageState.OUTGOING_COMPLETE.code, row(id).status)

        val processor = DeliveryReportProcessor(db, clock, gateway)
        val outcome = processor.process(uri, gpp2Complete(), "3gpp2", clock.now)

        assertEquals(DeliveryReportOutcome.UPDATED, outcome)
        assertEquals(MessageState.OUTGOING_DELIVERED.code, row(id).status)
        assertEquals(MessageState.OUTGOING_DELIVERED, gateway.states[uri])
    }

    @Test
    fun send8_gpp2FailedNormalizesToFailedWithFailureEpoch() = runBlocking {
        val id = newOutgoing()
        val uri = uriOf(id)
        transport.enqueueCodes(SmsResultCodes.RESULT_OK)
        engine().drain(TEST_SUB_ID)

        val processor = DeliveryReportProcessor(db, clock, gateway)
        val outcome = processor.process(uri, gpp2Failed(), "3gpp2", clock.now)

        assertEquals(DeliveryReportOutcome.UPDATED, outcome)
        val failed = row(id)
        assertEquals(MessageState.OUTGOING_FAILED.code, failed.status)
        assertEquals("DELIVERY_FAILED", failed.reason)
        assertEquals(1, failed.failureEpoch)
        assertEquals(MessageState.OUTGOING_FAILED, gateway.states[uri])
    }

    @Test
    fun send8_gpp2PendingIsNoChange() = runBlocking {
        val id = newOutgoing()
        val uri = uriOf(id)
        transport.enqueueCodes(SmsResultCodes.RESULT_OK)
        engine().drain(TEST_SUB_ID)
        val before = row(id)

        val processor = DeliveryReportProcessor(db, clock, gateway)
        val outcome = processor.process(uri, gpp2Pending(), "3gpp2", clock.now)

        assertEquals(DeliveryReportOutcome.NO_CHANGE, outcome)
        assertEquals(before, row(id))
        assertEquals(MessageState.OUTGOING_COMPLETE, gateway.states[uri])
    }

    @Test
    fun send8_gppNormalizationPassesThrough() = runBlocking {
        val deliveredId = newOutgoing()
        val deliveredUri = uriOf(deliveredId)
        transport.enqueueCodes(SmsResultCodes.RESULT_OK)
        engine().drain(TEST_SUB_ID)
        val processor = DeliveryReportProcessor(db, clock, gateway)
        assertEquals(
            DeliveryReportOutcome.UPDATED,
            processor.process(
                deliveredUri,
                DeliveryReportPolicy.STATUS_COMPLETE,
                "3gpp",
                clock.now,
            ),
        )
        assertEquals(MessageState.OUTGOING_DELIVERED.code, row(deliveredId).status)

        val failedId = newOutgoing()
        val failedUri = uriOf(failedId)
        transport.enqueueCodes(SmsResultCodes.RESULT_OK)
        engine().drain(TEST_SUB_ID)
        assertEquals(
            DeliveryReportOutcome.UPDATED,
            processor.process(
                failedUri,
                DeliveryReportPolicy.STATUS_FAILED,
                "3gpp",
                clock.now,
            ),
        )
        val failedRow = row(failedId)
        assertEquals(MessageState.OUTGOING_FAILED.code, failedRow.status)
        assertEquals(1, failedRow.failureEpoch)
    }

    @Test
    fun send8_failureReportDoesNotDowngradeDelivered() = runBlocking {
        val id = newOutgoing()
        val uri = uriOf(id)
        transport.enqueueCodes(SmsResultCodes.RESULT_OK)
        engine().drain(TEST_SUB_ID)
        val processor = DeliveryReportProcessor(db, clock, gateway)
        assertEquals(
            DeliveryReportOutcome.UPDATED,
            processor.process(uri, DeliveryReportPolicy.STATUS_COMPLETE, null, clock.now),
        )
        assertEquals(MessageState.OUTGOING_DELIVERED.code, row(id).status)

        val outcome = processor.process(
            uri,
            DeliveryReportPolicy.STATUS_FAILED,
            null,
            clock.now,
        )

        assertEquals(DeliveryReportOutcome.NO_CHANGE, outcome)
        val after = row(id)
        assertEquals(MessageState.OUTGOING_DELIVERED.code, after.status)
        assertEquals(0, after.failureEpoch)
        assertEquals(MessageState.OUTGOING_DELIVERED, gateway.states[uri])
    }

    @Test
    fun send8_deliveryReportWorksWithoutSentGateOrInFlight() = runBlocking {
        val id = newOutgoing()
        val uri = uriOf(id)
        transport.enqueueCodes(SmsResultCodes.RESULT_OK)
        engine().drain(TEST_SUB_ID)
        snapshot = snapshot.copy(
            activeSims = emptyList(),
            smsRole = SmsRole.NOT_DEFAULT,
            radioState = RadioState.OFF,
        )
        val settled = row(id)
        assertEquals(MessageState.OUTGOING_COMPLETE.code, settled.status)
        assertNull(settled.inFlightOwner)

        val processor = DeliveryReportProcessor(db, clock, gateway)
        val outcome = processor.process(
            uri,
            DeliveryReportPolicy.STATUS_COMPLETE,
            null,
            clock.now,
        )

        assertEquals(DeliveryReportOutcome.UPDATED, outcome)
        assertEquals(MessageState.OUTGOING_DELIVERED.code, row(id).status)
    }

    @Test
    fun send8_unknownUriIsIgnored() = runBlocking {
        val processor = DeliveryReportProcessor(db, clock, gateway)
        val outcome = processor.process(
            "content://sms/unknown",
            DeliveryReportPolicy.STATUS_COMPLETE,
            "3gpp",
            clock.now,
        )

        assertEquals(DeliveryReportOutcome.IGNORED, outcome)
        assertTrue(gateway.calls.isEmpty())
    }
}
