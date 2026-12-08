package dev.bipinnatus.messaging.core.data.rcs

import android.content.Context
import dev.bipinnatus.messaging.core.data.BugleDatabase
import dev.bipinnatus.messaging.core.data.participant.ParticipantRefresher
import dev.bipinnatus.messaging.core.data.sync.SyncConversationOrchestrator
import dev.bipinnatus.messaging.core.data.sync.SyncPhoneCodec
import dev.bipinnatus.messaging.core.domain.MessageState
import dev.bipinnatus.messaging.core.domain.RcsAvailability
import dev.bipinnatus.messaging.core.domain.RcsCapability
import dev.bipinnatus.messaging.core.domain.RcsClient
import dev.bipinnatus.messaging.core.domain.RcsControl
import dev.bipinnatus.messaging.core.domain.RcsControlResult
import dev.bipinnatus.messaging.core.domain.RcsEvent
import dev.bipinnatus.messaging.core.domain.RcsGroupOperation
import dev.bipinnatus.messaging.core.domain.RcsGroupOutcome
import dev.bipinnatus.messaging.core.domain.RcsRegistrationState
import dev.bipinnatus.messaging.core.domain.RcsSendOutcome
import dev.bipinnatus.messaging.core.domain.RcsSendRequest
import dev.bipinnatus.messaging.core.domain.RcsState
import dev.bipinnatus.messaging.core.domain.TelephonySmsGateway
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import org.robolectric.RuntimeEnvironment

/**
 * Shared u12/04 fixture: a real Room database + orchestrator + recording telephony gateway,
 * plus a [TestRcsClient] whose availability/registration/capability/send outcome are
 * scriptable per test.
 */
class RcsDataTestEnvironment {

    val context: Context = RuntimeEnvironment.getApplication()
    val db: BugleDatabase = BugleDatabase.create(context, "u12-outbound-${System.nanoTime()}")
    val gateway = RecordingGateway()
    val orchestrator: SyncConversationOrchestrator = buildOrchestrator()

    private fun buildOrchestrator(): SyncConversationOrchestrator {
        val codec = SyncPhoneCodec(simCountryForSub = { null }, defaultSmsSubscriptionId = { -1 })
        val refresher = ParticipantRefresher(
            context = context,
            codec = codec,
            subscriptionInfoForSub = { null },
        )
        return SyncConversationOrchestrator(
            database = db,
            gateway = gateway,
            simCountryForSub = { null },
            defaultSmsSubscriptionId = { -1 },
            participantInitializer = refresher::refreshParticipant,
        )
    }

    suspend fun createConversation(recipient: String = "+10086", subId: Int = 0): Long =
        orchestrator.getOrCreateConversationFromRecipient(
            threadId = gateway.getOrCreateThreadId(recipient),
            refSubId = subId,
            archived = false,
            recipient = recipient,
        )

    fun firstMessageId(): Long = db.openHelper.writableDatabase.query(
        "SELECT _id FROM messages ORDER BY _id LIMIT 1",
    ).use { cursor ->
        cursor.moveToFirst()
        cursor.getLong(0)
    }

    fun messageStatus(messageId: Long): Int = db.openHelper.writableDatabase.query(
        "SELECT message_status FROM messages WHERE _id = $messageId",
    ).use { cursor ->
        cursor.moveToFirst()
        cursor.getInt(0)
    }

    fun messageProtocol(messageId: Long): Int = db.openHelper.writableDatabase.query(
        "SELECT message_protocol FROM messages WHERE _id = $messageId",
    ).use { cursor ->
        cursor.moveToFirst()
        cursor.getInt(0)
    }

    fun messageUri(messageId: Long): String? = db.openHelper.writableDatabase.query(
        "SELECT sms_message_uri FROM messages WHERE _id = $messageId",
    ).use { cursor ->
        cursor.moveToFirst()
        cursor.getString(0)
    }

    fun messageCount(): Int = db.openHelper.writableDatabase.query(
        "SELECT COUNT(*) FROM messages",
    ).use { cursor ->
        cursor.moveToFirst()
        cursor.getInt(0)
    }

    fun close() {
        db.close()
    }

    /** Every telephony write is recorded; the sent-row insert yields a stable uri. */
    class RecordingGateway : TelephonySmsGateway {
        val sentInserts = mutableListOf<TelephonySmsGateway.SentSmsInsert>()

        override suspend fun insertInbox(message: TelephonySmsGateway.IncomingSms): String? = null

        override suspend fun insertSentMessage(message: TelephonySmsGateway.SentSmsInsert): String? {
            sentInserts += message
            return "content://sms/sent/${sentInserts.size}"
        }

        override suspend fun updateSmsSendingStatus(
            smsMessageUri: String,
            state: MessageState,
            dateSentMillis: Long,
        ): Boolean = true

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

        override suspend fun getOrCreateThreadId(recipient: String): Long = 7L

        override suspend fun getOrCreateThreadId(recipients: List<String>): Long = -1L

        override suspend fun deleteTelephonyMessage(uri: String): Int = 0
    }
}

/** Scriptable RCS client for the outbound coordinator/delivery tests. */
class TestRcsClient(
    var state: RcsState = RcsState(
        availability = RcsAvailability.AVAILABLE,
        registration = RcsRegistrationState.REGISTERED,
    ),
    var capability: RcsCapability = RcsCapability(text = true),
    var sendOutcome: RcsSendOutcome = RcsSendOutcome.Accepted,
) : RcsClient {

    val sent = mutableListOf<RcsSendRequest>()
    val acked = mutableListOf<List<String>>()

    override val events: Flow<RcsEvent> = flowOf()

    override fun observeState(subId: Int): Flow<RcsState> = flowOf(state)

    override suspend fun send(request: RcsSendRequest): RcsSendOutcome {
        sent += request
        return sendOutcome
    }

    override suspend fun queryCapability(destination: String): RcsCapability = capability

    override suspend fun manageGroup(operation: RcsGroupOperation): RcsGroupOutcome =
        RcsGroupOutcome.Unsupported

    override suspend fun control(command: RcsControl): RcsControlResult = RcsControlResult.Success

    override suspend fun ackInbound(messageIds: List<String>) {
        acked += messageIds
    }
}
