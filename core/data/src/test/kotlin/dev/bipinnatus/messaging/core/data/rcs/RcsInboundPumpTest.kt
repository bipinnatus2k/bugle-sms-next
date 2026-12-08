package dev.bipinnatus.messaging.core.data.rcs

import dev.bipinnatus.messaging.core.domain.RcsCapability
import dev.bipinnatus.messaging.core.domain.RcsClient
import dev.bipinnatus.messaging.core.domain.RcsControl
import dev.bipinnatus.messaging.core.domain.RcsControlResult
import dev.bipinnatus.messaging.core.domain.RcsEvent
import dev.bipinnatus.messaging.core.domain.RcsGroupOperation
import dev.bipinnatus.messaging.core.domain.RcsGroupOutcome
import dev.bipinnatus.messaging.core.domain.RcsIncoming
import dev.bipinnatus.messaging.core.domain.RcsSendFailure
import dev.bipinnatus.messaging.core.domain.RcsSendOutcome
import dev.bipinnatus.messaging.core.domain.RcsSendRequest
import dev.bipinnatus.messaging.core.domain.RcsState
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RcsInboundPumpTest {

    @Test
    fun deliver_acksOnlyAfterProcessorReturns() = runTest {
        val client = FakeClient()
        val processor = FakeProcessor { outcome(it.messageId, inserted = true) }
        val pump = RcsInboundPump(client, processor, backgroundScope)

        val outcome = pump.deliver(incoming("rcs-1"))

        assertEquals("rcs-1", outcome?.rcsMessageId)
        assertEquals(listOf(listOf("rcs-1")), client.acked)
    }

    @Test
    fun deliver_duplicateDelivery_stillAcks() = runTest {
        val client = FakeClient()
        val processor = FakeProcessor { outcome(it.messageId, inserted = false) }

        RcsInboundPump(client, processor, backgroundScope).deliver(incoming("rcs-1"))

        assertEquals(listOf(listOf("rcs-1")), client.acked)
    }

    @Test
    fun deliver_whenPersistThrows_doesNotAck() = runTest {
        val client = FakeClient()
        val processor = FakeProcessor { error("db crashed before commit") }

        val outcome = RcsInboundPump(client, processor, backgroundScope)
            .deliver(incoming("rcs-1"))

        assertNull("a failed persist leaves the message unacked for Provider redelivery", outcome)
        assertEquals(emptyList<List<String>>(), client.acked)
    }

    @Test
    fun start_drainsOnlyIncomingEvents() = runTest {
        val client = FakeClient()
        val processor = FakeProcessor { outcome(it.messageId, inserted = true) }
        val pump = RcsInboundPump(client, processor, backgroundScope)
        pump.start()
        runCurrent()

        client.eventsFlow.emit(
            RcsEvent.Status(
                "rcs-status",
                dev.bipinnatus.messaging.core.domain.RcsMessageStatus.SENT,
                null,
            ),
        )
        client.eventsFlow.emit(RcsEvent.Incoming(incoming("rcs-1")))
        runCurrent()

        assertEquals(listOf("rcs-1"), processor.processed)
        assertEquals(listOf(listOf("rcs-1")), client.acked)
    }

    private fun incoming(id: String) = RcsIncoming(
        messageId = id,
        subId = 0,
        from = "+10086",
        contentType = "text/plain",
        body = "hello",
        timestampMillis = 1L,
        groupId = null,
    )

    private fun outcome(id: String, inserted: Boolean) =
        RcsInboundOutcome(rcsMessageId = id, inserted = inserted, conversationId = 1L)

    private class FakeProcessor(
        private val result: (RcsIncoming) -> RcsInboundOutcome,
    ) : RcsEventProcessor {
        val processed = mutableListOf<String>()

        override suspend fun process(message: RcsIncoming): RcsInboundOutcome {
            processed += message.messageId
            return result(message)
        }
    }

    private class FakeClient : RcsClient {
        val acked = mutableListOf<List<String>>()
        val eventsFlow = MutableSharedFlow<RcsEvent>()

        override val events: Flow<RcsEvent> = eventsFlow

        override fun observeState(subId: Int): Flow<RcsState> = emptyFlow()

        override suspend fun send(request: RcsSendRequest): RcsSendOutcome =
            RcsSendOutcome.Rejected(RcsSendFailure.PROVIDER_UNAVAILABLE)

        override suspend fun queryCapability(destination: String): RcsCapability = RcsCapability()

        override suspend fun manageGroup(operation: RcsGroupOperation): RcsGroupOutcome =
            RcsGroupOutcome.Unsupported

        override suspend fun control(command: RcsControl): RcsControlResult =
            RcsControlResult.Success

        override suspend fun ackInbound(messageIds: List<String>) {
            acked += messageIds
        }
    }
}
