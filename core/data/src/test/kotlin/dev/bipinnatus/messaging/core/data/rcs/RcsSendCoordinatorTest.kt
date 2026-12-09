package dev.bipinnatus.messaging.core.data.rcs

import dev.bipinnatus.messaging.core.data.sync.SyncParticipant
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
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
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

        val usedSubId = coordinator.tryEnqueueAsRcs(outgoing(conversationId))

        assertEquals(0, usedSubId)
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
    fun defaultSubIdMinusOne_resolvesConversationSelf() = runTest {
        val conversationId = env.createConversation()
        // New conversations carry the default self participant (-1) until the first send;
        // seed the real self so the default-subscription leg is exercised end to end.
        val selfId = env.orchestrator.getOrCreateParticipant(SyncParticipant.selfParticipant(0))
        env.db.openHelper.writableDatabase.execSQL(
            "UPDATE conversations SET current_self_id = '$selfId' WHERE _id = $conversationId",
        )
        val client = TestRcsClient()

        val usedSubId = coordinator(client).tryEnqueueAsRcs(
            outgoing(conversationId).copy(subId = -1),
        )

        assertEquals("default subscription must not be excluded", 0, usedSubId)
        assertEquals(1, env.messageCount())
    }

    @Test
    fun providerUnavailable_fallsThroughToSms() = runTest {
        val conversationId = env.createConversation()
        val client = TestRcsClient(state = RcsState(RcsAvailability.UNAVAILABLE))

        assertNull(coordinator(client).tryEnqueueAsRcs(outgoing(conversationId)))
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

        assertNull(coordinator(client).tryEnqueueAsRcs(outgoing(conversationId)))
        assertEquals(0, env.messageCount())
    }

    @Test
    fun knownUnsupportedDestination_fallsThroughToSms() = runTest {
        val conversationId = env.createConversation()
        val client = TestRcsClient(capability = RcsCapability(text = false))

        assertNull(coordinator(client).tryEnqueueAsRcs(outgoing(conversationId)))
        assertEquals(0, env.messageCount())
    }

    @Test
    fun attachmentOrSubject_staysOnMmsSmsPath() = runTest {
        val conversationId = env.createConversation()
        val client = TestRcsClient()
        val coordinator = coordinator(client)

        assertNull(coordinator.tryEnqueueAsRcs(outgoing(conversationId).copy(subject = "s")))
        assertNull(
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
