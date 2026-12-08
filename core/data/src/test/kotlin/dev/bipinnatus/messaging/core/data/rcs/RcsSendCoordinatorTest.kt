package dev.bipinnatus.messaging.core.data.rcs

import dev.bipinnatus.messaging.core.domain.MessageState
import dev.bipinnatus.messaging.core.domain.OutgoingMessage
import dev.bipinnatus.messaging.core.domain.Protocol
import dev.bipinnatus.messaging.core.domain.RcsAvailability
import dev.bipinnatus.messaging.core.domain.RcsCapability
import dev.bipinnatus.messaging.core.domain.RcsRegistrationState
import dev.bipinnatus.messaging.core.domain.RcsState
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RcsSendCoordinatorTest {

    private val env = RcsDataTestEnvironment()

    @After
    fun tearDown() {
        env.close()
    }

    @Test
    fun eligiblePlainText_enqueuesRcsRow() = runTest {
        val conversationId = env.createConversation()
        val client = TestRcsClient()
        val coordinator = coordinator(client)

        val usedRcs = coordinator.tryEnqueueAsRcs(outgoing(conversationId))

        assertTrue(usedRcs)
        val messageId = env.firstMessageId()
        assertEquals(Protocol.RCS.legacyValue, env.messageProtocol(messageId))
        assertEquals(
            MessageState.OUTGOING_YET_TO_SEND.toLegacyValue(),
            env.messageStatus(messageId),
        )
        assertNotNull(env.db.rcsMessageMapDao().findByMessageId(messageId))
        assertEquals(1, env.messageCount())
    }

    @Test
    fun providerUnavailable_fallsThroughToSms() = runTest {
        val conversationId = env.createConversation()
        val client = TestRcsClient(state = RcsState(RcsAvailability.UNAVAILABLE))

        assertFalse(coordinator(client).tryEnqueueAsRcs(outgoing(conversationId)))
        assertEquals("no row may be written on the RCS path", 0, env.messageCount())
    }

    @Test
    fun notRegistered_fallsThroughToSms() = runTest {
        val conversationId = env.createConversation()
        val client = TestRcsClient(
            state = RcsState(
                availability = RcsAvailability.AVAILABLE,
                registration = RcsRegistrationState.REGISTERING,
            ),
        )

        assertFalse(coordinator(client).tryEnqueueAsRcs(outgoing(conversationId)))
        assertEquals(0, env.messageCount())
    }

    @Test
    fun knownUnsupportedDestination_fallsThroughToSms() = runTest {
        val conversationId = env.createConversation()
        val client = TestRcsClient(capability = RcsCapability(text = false))

        assertFalse(coordinator(client).tryEnqueueAsRcs(outgoing(conversationId)))
        assertEquals(0, env.messageCount())
    }

    @Test
    fun attachmentOrSubjectOrNoSubId_staysOnMmsSmsPath() = runTest {
        val conversationId = env.createConversation()
        val client = TestRcsClient()
        val coordinator = coordinator(client)

        assertFalse(coordinator.tryEnqueueAsRcs(outgoing(conversationId).copy(subject = "s")))
        assertFalse(
            coordinator.tryEnqueueAsRcs(
                outgoing(conversationId).copy(
                    attachments = listOf(
                        dev.bipinnatus.messaging.core.domain.OutgoingAttachment(
                            uri = "content://x",
                            contentType = "image/png",
                        ),
                    ),
                ),
            ),
        )
        assertFalse(coordinator.tryEnqueueAsRcs(outgoing(conversationId).copy(subId = -1)))
        assertEquals(0, env.messageCount())
    }

    private fun coordinator(client: TestRcsClient) = RcsSendCoordinator(
        store = RcsOutboundStore(env.db, env.orchestrator),
        rcsClient = client,
        newRcsMessageId = { "rcs-msg-1" },
        clock = { 1_000L },
    )

    private fun outgoing(conversationId: Long) = OutgoingMessage(
        conversationId = conversationId.toString(),
        body = "hello",
        subId = 0,
    )
}
