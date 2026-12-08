package dev.bipinnatus.messaging.core.data.rcs

import dev.bipinnatus.messaging.core.domain.MessageState
import dev.bipinnatus.messaging.core.domain.OutgoingMessage
import dev.bipinnatus.messaging.core.domain.RcsEvent
import dev.bipinnatus.messaging.core.domain.RcsMessageStatus
import dev.bipinnatus.messaging.core.domain.RcsSendFailure
import dev.bipinnatus.messaging.core.domain.RcsSendOutcome
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RcsOutboundDeliveryTest {

    private val env = RcsDataTestEnvironment()

    @After
    fun tearDown() {
        env.close()
    }

    @Test
    fun deliver_accepted_sendsWithAppGeneratedId() = runTest {
        val messageId = enqueueRcsRow()
        val client = TestRcsClient()

        val outcome = delivery(client).deliver(messageId)

        assertEquals(RcsDeliveryOutcome.SENT, outcome)
        assertEquals(listOf("rcs-msg-1"), client.sent.map { it.messageId })
        assertEquals("+10086", client.sent.single().to)
        assertEquals("hello", client.sent.single().body)
    }

    @Test
    fun deliver_rejected_fallsBackOnceAndSecondCallIsNoOp() = runTest {
        val messageId = enqueueRcsRow()
        val client = TestRcsClient(
            sendOutcome = RcsSendOutcome.Rejected(RcsSendFailure.NOT_REGISTERED, "no reg"),
        )
        val delivery = delivery(client)

        assertEquals(RcsDeliveryOutcome.FALLBACK, delivery.deliver(messageId))
        assertTrue(delivery.fallbackToSms(messageId))

        // Converted: protocol back to SMS, telephony row attached, status re-queued.
        assertEquals(0, env.messageProtocol(messageId))
        assertEquals(
            MessageState.OUTGOING_YET_TO_SEND.toLegacyValue(),
            env.messageStatus(messageId),
        )
        assertNotNull(env.messageUri(messageId))
        assertEquals(1, env.gateway.sentInserts.size)
        assertEquals("+10086", env.gateway.sentInserts.single().destination)

        // Second fallback must not insert a second telephony row (exactly once).
        assertFalse(delivery.fallbackToSms(messageId))
        assertEquals(1, env.gateway.sentInserts.size)
    }

    @Test
    fun deliver_withoutMapEntry_isFallbackNotCrash() = runTest {
        val client = TestRcsClient()

        assertEquals(RcsDeliveryOutcome.FALLBACK, delivery(client).deliver(messageId = 999))
        assertEquals(emptyList<Any>(), client.sent)
    }

    private suspend fun enqueueRcsRow(): Long {
        val conversationId = env.createConversation()
        RcsSendCoordinator(
            store = RcsOutboundStore(env.db, env.orchestrator),
            rcsClient = TestRcsClient(),
            newRcsMessageId = { "rcs-msg-1" },
            clock = { 1_000L },
        ).tryEnqueueAsRcs(
            OutgoingMessage(
                conversationId = conversationId.toString(),
                body = "hello",
                subId = 0,
            ),
        )
        return env.firstMessageId()
    }

    private fun delivery(client: TestRcsClient) = RoomRcsOutboundDelivery(
        database = env.db,
        rcsClient = client,
        gateway = env.gateway,
        clock = { 2_000L },
    )

    private fun assertNotNull(value: String?) = org.junit.Assert.assertNotNull(value)
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RcsStatusProcessorTest {

    private val env = RcsDataTestEnvironment()

    @After
    fun tearDown() {
        env.close()
    }

    @Test
    fun sentDeliveredDisplayedFailed_mapOntoExistingStates() = runTest {
        val processor = RoomRcsStatusProcessor(env.db)
        val messageId = enqueueRcsRow()

        assertTrue(processor.onStatus(event(messageId, RcsMessageStatus.SENT)))
        assertEquals(MessageState.OUTGOING_COMPLETE.toLegacyValue(), env.messageStatus(messageId))

        assertTrue(processor.onStatus(event(messageId, RcsMessageStatus.DELIVERED)))
        assertEquals(MessageState.OUTGOING_DELIVERED.toLegacyValue(), env.messageStatus(messageId))

        assertTrue(processor.onStatus(event(messageId, RcsMessageStatus.FAILED)))
        assertEquals(MessageState.OUTGOING_FAILED.toLegacyValue(), env.messageStatus(messageId))
    }

    @Test
    fun unknownProviderId_isIgnored() = runTest {
        val processor = RoomRcsStatusProcessor(env.db)

        assertFalse(processor.onStatus(RcsEvent.Status("unknown", RcsMessageStatus.SENT, null)))
    }

    @Test
    fun lateRcsReceipt_doesNotOverwriteFallenBackSmsRow() = runTest {
        val messageId = enqueueRcsRow()
        RoomRcsOutboundDelivery(
            database = env.db,
            rcsClient = TestRcsClient(),
            gateway = env.gateway,
            clock = { 2_000L },
        ).fallbackToSms(messageId)
        val statusBefore = env.messageStatus(messageId)

        val updated = RoomRcsStatusProcessor(env.db)
            .onStatus(event(messageId, RcsMessageStatus.FAILED))

        assertFalse("the row now belongs to the SMS lane", updated)
        assertEquals(statusBefore, env.messageStatus(messageId))
    }

    private suspend fun event(messageId: Long, status: RcsMessageStatus) = RcsEvent.Status(
        messageId = env.db.rcsMessageMapDao().findByMessageId(messageId)?.rcsMessageId ?: "",
        status = status,
        reason = null,
    )

    private suspend fun enqueueRcsRow(): Long {
        val conversationId = env.createConversation()
        RcsSendCoordinator(
            store = RcsOutboundStore(env.db, env.orchestrator),
            rcsClient = TestRcsClient(),
            newRcsMessageId = { "rcs-msg-1" },
            clock = { 1_000L },
        ).tryEnqueueAsRcs(
            OutgoingMessage(conversationId = conversationId.toString(), body = "hello", subId = 0),
        )
        return env.firstMessageId()
    }
}
