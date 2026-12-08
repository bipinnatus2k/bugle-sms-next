package dev.bipinnatus.messaging.core.data.rcs

import android.content.Context
import dev.bipinnatus.messaging.core.data.BugleDatabase
import dev.bipinnatus.messaging.core.data.di.ConversationUiReadAccess
import dev.bipinnatus.messaging.core.data.participant.ParticipantRefresher
import dev.bipinnatus.messaging.core.data.sync.SyncConversationOrchestrator
import dev.bipinnatus.messaging.core.data.sync.SyncPhoneCodec
import dev.bipinnatus.messaging.core.domain.MessageState
import dev.bipinnatus.messaging.core.domain.Protocol
import dev.bipinnatus.messaging.core.domain.RcsIncoming
import dev.bipinnatus.messaging.core.domain.TelephonySmsGateway
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
class RoomRcsEventProcessorTest {

    private lateinit var context: Context
    private lateinit var db: BugleDatabase
    private lateinit var processor: RoomRcsEventProcessor
    private val notificationTimestamps = mutableListOf<Long>()

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        db = BugleDatabase.create(context, "u12-inbound-${System.nanoTime()}")
        ConversationUiReadAccess.testOverride = UiReads(focused = false, observable = false)
        val codec = SyncPhoneCodec(simCountryForSub = { null }, defaultSmsSubscriptionId = { -1 })
        val refresher = ParticipantRefresher(
            context = context,
            codec = codec,
            subscriptionInfoForSub = { null },
        )
        val orchestrator = SyncConversationOrchestrator(
            database = db,
            gateway = FakeGateway(),
            simCountryForSub = { null },
            defaultSmsSubscriptionId = { -1 },
            participantInitializer = refresher::refreshParticipant,
        )
        processor = RoomRcsEventProcessor(
            context = context,
            database = db,
            orchestrator = orchestrator,
            gateway = FakeGateway(),
            onNewMessageInserted = { notificationTimestamps += it },
        )
    }

    @After
    fun tearDown() {
        ConversationUiReadAccess.testOverride = null
        db.close()
    }

    @Test
    fun process_writesMessagePartAndMapInOneTransaction() = runTest {
        val outcome = processor.process(incoming("rcs-1"))

        assertTrue(outcome.inserted)
        val row = messageRow()
        assertEquals(Protocol.RCS.legacyValue, row.protocol)
        assertEquals(MessageState.INCOMING_COMPLETE.toLegacyValue(), row.status)
        assertEquals(outcome.conversationId, row.conversationId)
        assertEquals("hello", partRowText())
        val map = db.rcsMessageMapDao().find("rcs-1")
        assertNotNull(map)
        assertEquals(row.id, map!!.messageId)
        assertEquals(0, map.direction)
        assertEquals(listOf(1234L), notificationTimestamps)
    }

    @Test
    fun process_duplicateRcsId_isIdempotentAndWritesNothing() = runTest {
        processor.process(incoming("rcs-1"))
        val messageCountAfterFirst = messageCount()

        val second = processor.process(incoming("rcs-1"))

        assertFalse(second.inserted)
        assertEquals(messageCountAfterFirst, messageCount())
        assertEquals(1, mapCount())
        // The duplicate was not treated as a new message (no second notification pass).
        assertEquals(1, notificationTimestamps.size)
    }

    @Test
    fun process_groupMessage_reusesConversationOfFirstGroupMessage() = runTest {
        val first = processor.process(incoming("rcs-g1", groupId = "group-7", from = "+1001"))
        val second = processor.process(incoming("rcs-g2", groupId = "group-7", from = "+1002"))

        assertEquals("both group messages share one conversation", first.conversationId, second.conversationId)
        assertEquals(2, messageCount())
    }

    @Test
    fun process_dmToSameSender_reusesSmsThreadConversation() = runTest {
        val first = processor.process(incoming("rcs-d1", from = "+10086"))
        val second = processor.process(incoming("rcs-d2", from = "+10086"))

        assertEquals(first.conversationId, second.conversationId)
    }

    @Test
    fun process_leavesTelephonyUriNull_andNoAnalysisRow() = runTest {
        processor.process(incoming("rcs-1"))

        val uri = db.openHelper.writableDatabase.query(
            "SELECT sms_message_uri FROM messages",
        ).use { cursor ->
            cursor.moveToFirst()
            cursor.getString(0)
        }
        assertNull("RCS rows have no telephony inbox row", uri)
    }

    private fun incoming(
        id: String,
        groupId: String? = null,
        from: String = "+10086",
    ) = RcsIncoming(
        messageId = id,
        subId = 0,
        from = from,
        contentType = "text/plain",
        body = "hello",
        timestampMillis = 1234L,
        groupId = groupId,
    )

    private fun messageRow(): MessageRow = db.openHelper.writableDatabase.query(
        "SELECT _id, conversation_id, message_protocol, message_status FROM messages",
    ).use { cursor ->
        cursor.moveToFirst()
        MessageRow(
            id = cursor.getLong(0),
            conversationId = cursor.getLong(1),
            protocol = cursor.getInt(2),
            status = cursor.getInt(3),
        )
    }

    private fun partRowText(): String = db.openHelper.writableDatabase.query(
        "SELECT text FROM parts",
    ).use { cursor ->
        cursor.moveToFirst()
        cursor.getString(0)
    }

    private fun messageCount(): Int = db.openHelper.writableDatabase.query(
        "SELECT COUNT(*) FROM messages",
    ).use { cursor ->
        cursor.moveToFirst()
        cursor.getInt(0)
    }

    private fun mapCount(): Int = db.openHelper.writableDatabase.query(
        "SELECT COUNT(*) FROM rcs_message_map",
    ).use { cursor ->
        cursor.moveToFirst()
        cursor.getInt(0)
    }

    private data class MessageRow(
        val id: Long,
        val conversationId: Long,
        val protocol: Int,
        val status: Int,
    )

    private class UiReads(private val focused: Boolean, private val observable: Boolean) :
        ConversationUiReadAccess.ConversationUiReads {
        override fun isFocusedConversation(conversationId: String): Boolean = focused

        override fun isNewMessageObservable(conversationId: String): Boolean = observable
    }

    private class FakeGateway : TelephonySmsGateway {
        override suspend fun insertInbox(message: TelephonySmsGateway.IncomingSms): String? = null

        override suspend fun insertSentMessage(message: TelephonySmsGateway.SentSmsInsert): String? =
            null

        override suspend fun updateSmsSendingStatus(
            smsMessageUri: String,
            state: MessageState,
            dateSentMillis: Long,
        ): Boolean = false

        override suspend fun updateSmsDeliveryStatus(
            smsMessageUri: String?,
            telephonyStatus: Int,
            dateSentMillis: Long,
        ) = Unit

        override suspend fun markThreadRead(threadId: Long, beforeTimestampMillis: Long): Int = 0

        override suspend fun deleteTelephonyThread(threadId: Long, cutoffTimestampMillis: Long): Int =
            0

        override suspend fun querySmsInWindow(
            fromMillis: Long,
            toMillis: Long,
        ): List<TelephonySmsGateway.TelephonySmsRecord> = emptyList()

        override suspend fun countSmsInWindow(fromMillis: Long, toMillis: Long): Int = 0

        override suspend fun queryMmsInWindow(
            fromMillis: Long,
            toMillis: Long,
        ): List<TelephonySmsGateway.MmsRecord> = emptyList()

        override suspend fun countMmsInWindow(fromMillis: Long, toMillis: Long): Int = 0

        override suspend fun queryMmsParts(
            messageIds: List<Long>,
        ): List<TelephonySmsGateway.MmsPartRecord> = emptyList()

        override suspend fun queryMmsSenderAddress(mmsId: Long): String? = null

        override suspend fun getRecipientsByThread(threadId: Long): List<String> = emptyList()

        // Distinct thread per recipient: the DM case then resolves a shared conversation only
        // through its first message, as SMS does today.
        override suspend fun getOrCreateThreadId(recipient: String): Long =
            recipient.hashCode().toLong() and 0xFFFF

        override suspend fun getOrCreateThreadId(recipients: List<String>): Long = -1L

        override suspend fun deleteTelephonyMessage(uri: String): Int = 0
    }
}
