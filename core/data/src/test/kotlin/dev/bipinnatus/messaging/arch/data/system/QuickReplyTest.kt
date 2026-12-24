package dev.bipinnatus.messaging.arch.data.system

import dev.bipinnatus.messaging.arch.data.db.ConversationEntity
import dev.bipinnatus.messaging.arch.data.db.ValidationDatabase
import dev.bipinnatus.messaging.arch.data.store.MessageStore
import dev.bipinnatus.messaging.arch.model.EngineClock
import dev.bipinnatus.messaging.arch.model.LockState
import dev.bipinnatus.messaging.arch.model.MessageState
import dev.bipinnatus.messaging.arch.model.PlatformSnapshot
import dev.bipinnatus.messaging.arch.model.SmsRole
import dev.bipinnatus.messaging.arch.model.UserRole
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class QuickReplyTest {

    private lateinit var db: ValidationDatabase
    private lateinit var store: MessageStore
    private lateinit var useCase: QuickReplyUseCase

    @Before
    fun setUp() {
        db = ValidationDatabase.inMemory(RuntimeEnvironment.getApplication())
        store = MessageStore(db)
        useCase = QuickReplyUseCase(db, store, QuickReplyTestClock(5_000L))
    }

    @After
    fun tearDown() {
        db.close()
    }

    private suspend fun seedConversation(
        threadId: Long = 1L,
        title: String = "Alice",
    ): Long = db.conversationDao().insert(
        ConversationEntity(
            threadId = threadId,
            title = title,
            sortTimestamp = 100L,
        ),
    )

    private fun messageCount(): Int =
        db.openHelper.readableDatabase.query("SELECT COUNT(*) FROM messages").use { cursor ->
            cursor.moveToFirst()
            cursor.getInt(0)
        }

    private fun bigramCount(messageId: Long): Int =
        db.openHelper.readableDatabase
            .query("SELECT COUNT(*) FROM message_bigrams WHERE message_id = ?", arrayOf(messageId))
            .use { cursor ->
                cursor.moveToFirst()
                cursor.getInt(0)
            }

    @Test
    fun sys3_primaryQuickReplyQueuesOutgoingThroughMessageStore() = runBlocking {
        val conversationId = seedConversation()

        val result = useCase.reply(
            conversationId = conversationId,
            body = "quick reply body",
            subId = 1,
            simId = "sim-1",
            snapshot = PlatformSnapshot(),
        )

        assertTrue(result is QuickReplyUseCase.ReplyResult.Queued)
        val queued = result as QuickReplyUseCase.ReplyResult.Queued
        assertEquals(conversationId, queued.conversationId)
        assertEquals(0, queued.epoch)

        val entity = db.messageDao().findById(queued.messageId)
        assertNotNull(entity)
        val message = entity!!
        assertEquals(4, message.status)
        assertEquals(MessageState.OUTGOING_YET_TO_SEND.code, message.status)
        assertEquals(0, message.epoch)
        assertEquals(conversationId, message.conversationId)
        assertEquals(1, message.routeSubId)
        assertEquals("sim-1", message.routeSimId)
        assertEquals(5_000L, message.receivedTimestamp)
        assertEquals(5_000L, message.nextAttemptAt)
        assertEquals(1, message.read)
        assertEquals(1, message.seen)

        val parts = db.messageDao().partsForMessage(message.id)
        assertEquals(1, parts.size)
        assertEquals("quick reply body", parts.single().text)
        assertTrue(bigramCount(message.id) > 0)

        val conversation = db.conversationDao().findById(conversationId)!!
        assertEquals("quick reply body", conversation.snippet)
        assertEquals(5_000L, conversation.sortTimestamp)
    }

    @Test
    fun sys3_secondaryUserIsRejected() = runBlocking {
        val conversationId = seedConversation()

        val result = useCase.reply(
            conversationId = conversationId,
            body = "not allowed",
            subId = 1,
            simId = "sim-1",
            snapshot = PlatformSnapshot(userRole = UserRole.SECONDARY),
        )

        assertEquals(QuickReplyUseCase.ReplyResult.Rejected, result)
        assertTrue(db.messageDao().allForConversation(conversationId).isEmpty())
        assertEquals(0, messageCount())
        assertNull(db.conversationDao().findById(conversationId)!!.snippet)
    }

    @Test
    fun sys3_nonDefaultSmsAppIsRejected() = runBlocking {
        val conversationId = seedConversation()

        val result = useCase.reply(
            conversationId = conversationId,
            body = "not default",
            subId = 1,
            simId = "sim-1",
            snapshot = PlatformSnapshot(smsRole = SmsRole.NOT_DEFAULT),
        )

        assertEquals(QuickReplyUseCase.ReplyResult.Rejected, result)
        assertTrue(db.messageDao().allForConversation(conversationId).isEmpty())
        assertEquals(0, messageCount())
        assertNull(db.conversationDao().findById(conversationId)!!.snippet)
    }

    @Test
    fun sys3_unknownConversationIsRejected() = runBlocking {
        seedConversation()

        val result = useCase.reply(
            conversationId = 999_999L,
            body = "who?",
            subId = 1,
            simId = "sim-1",
            snapshot = PlatformSnapshot(),
        )

        assertEquals(QuickReplyUseCase.ReplyResult.Rejected, result)
        assertEquals(0, messageCount())
    }

    @Test
    fun sys3_lockedDeviceIsRejected() = runBlocking {
        val conversationId = seedConversation()

        val result = useCase.reply(
            conversationId = conversationId,
            body = "locked reply",
            subId = 1,
            simId = "sim-1",
            snapshot = PlatformSnapshot(lockState = LockState.LOCKED),
        )

        assertEquals(QuickReplyUseCase.ReplyResult.Rejected, result)
        assertEquals(0, messageCount())
    }
}

private class QuickReplyTestClock(var now: Long) : EngineClock {
    override fun nowMillis(): Long = now
}
