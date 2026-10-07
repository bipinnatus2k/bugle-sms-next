package dev.bipinnatus.messaging.core.data.mms

import android.content.Context
import dev.bipinnatus.messaging.core.data.BugleDatabase
import dev.bipinnatus.messaging.core.data.FakeTelephonyGateway
import dev.bipinnatus.messaging.core.data.di.ConversationUiAccess
import dev.bipinnatus.messaging.core.data.di.SyncAccess
import dev.bipinnatus.messaging.core.data.sync.SyncConversationOrchestrator
import dev.bipinnatus.messaging.core.domain.SyncService
import dev.bipinnatus.messaging.core.domain.TelephonySmsGateway
import kotlinx.coroutines.test.runTest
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

/**
 * S12:MMS 占位行/失败收尾落库半边的裁判(旧 ReceiveMmsMessageAction :82-148 +
 * ProcessDownloadedMmsAction 失败分支 DB 腿的 Room 直写锚)。内存名真库(生产构造)+
 * 记录型 telephony/UI 缝;行级断言 = 状态机初值(104/101)、可见性语义(mSeen 并
 * blocked,与 finalize 有意不同)、retry_start 仅 auto、manual 的元数据刷新 + 无条件
 * self id 广播 + toast 载荷、blocked 的会话归档。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MmsPlaceholderWriterTest {

    private class RecordingGateway : TelephonySmsGateway by FakeTelephonyGateway() {
        var recipients: List<String> = listOf("+15550007")
        var senderAddress: String? = null

        override suspend fun getRecipientsByThread(threadId: Long): List<String> = recipients

        override suspend fun queryMmsSenderAddress(mmsId: Long): String? = senderAddress
    }

    private class RecordingUiReads : ConversationUiAccess.UiReads {
        val broadcasts = mutableListOf<Pair<String, String?>>()
        override fun isFocusedConversation(conversationId: String): Boolean = false
        override fun isNewMessageObservable(conversationId: String): Boolean = false
        override fun broadcastConversationSelfIdChange(conversationId: String, selfId: String?) {
            broadcasts.add(conversationId to selfId)
        }
        override fun setFocusedConversation(conversationId: String?) = Unit
        override fun showDestinationBlockedToast(blocked: Boolean) = Unit
    }

    private class RecordingSyncService : SyncService {
        override fun startSyncBatch(upperBoundTimestamp: Long) = Unit
        override fun onNewMessageInserted(timestamp: Long) = Unit
        override fun isBatchDirty(lowerBoundTimestamp: Long): Boolean = false
        override suspend fun shouldSync(full: Boolean, startTimestamp: Long): Boolean = false
        override fun complete() = Unit
        override fun isSyncing(): Boolean = false
        override fun isSyncing(upperBoundTimestamp: Long): Boolean = false
        override suspend fun delayUntilFullSync(startTimestamp: Long): Long = 0L
        override suspend fun hasFirstSyncCompleted(): Boolean = true
        override suspend fun resetLastSyncTimestamps() = Unit
        override fun observeInitialSyncPending(): kotlinx.coroutines.flow.Flow<Boolean> =
            kotlinx.coroutines.flow.flowOf(false)
        override suspend fun sync(full: Boolean, startTimestamp: Long) =
            dev.bipinnatus.messaging.core.domain.SyncResult(started = false)
    }

    private lateinit var context: Context
    private lateinit var db: BugleDatabase
    private lateinit var gateway: RecordingGateway
    private lateinit var uiReads: RecordingUiReads
    private lateinit var writer: MmsPlaceholderWriter

    /** 通知行载荷(pduMessageType = 130 通知;部件空 → empty part 兜底)。 */
    private fun notificationRecord(threadId: Long = 42L): FinalizedMmsRecord =
        FinalizedMmsRecord(
            mmsId = 900L,
            uri = "content://mms/900",
            threadId = threadId,
            subId = 3,
            pduMessageType = TelephonySmsGateway.MMS_MESSAGE_TYPE_NOTIFICATION_IND,
            subject = null,
            size = 1234L,
            dateMillis = 1_700_000_000_000L,
            sentMillis = 0L,
            priority = 129,
            contentLocation = "http://mmsc.example/tid",
            transactionId = "T0",
            expiryMillis = 1_800_000_000_000L,
            responseStatus = 0,
            retrieveStatus = 128,
            parts = emptyList(),
        )

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication() as Context
        db = BugleDatabase.create(context, "s12-placeholder-test-${System.nanoTime()}")
        gateway = RecordingGateway()
        uiReads = RecordingUiReads()
        SyncAccess.testOverride = RecordingSyncService()
        ConversationUiAccess.testOverride = uiReads
        writer = MmsPlaceholderWriter(
            context = context,
            database = db,
            gateway = gateway,
            orchestratorFactory = { gw ->
                SyncConversationOrchestrator(
                    database = db,
                    gateway = gw,
                    simCountryForSub = { null },
                )
            },
        )
    }

    @After
    fun tearDown() {
        db.close()
        SyncAccess.testOverride = null
        ConversationUiAccess.testOverride = null
    }

    private fun messageRow(): dev.bipinnatus.messaging.core.data.entity.MessageEntity =
        db.openHelper.writableDatabase.query("SELECT * FROM messages").use { cursor ->
            assertTrue(cursor.moveToFirst())
            dev.bipinnatus.messaging.core.data.entity.MessageEntity(
                id = cursor.getLong(cursor.getColumnIndexOrThrow("_id")),
                conversationId = cursor.getLong(cursor.getColumnIndexOrThrow("conversation_id")),
                senderParticipantId = cursor.getLong(cursor.getColumnIndexOrThrow("sender_id")),
                selfParticipantId = cursor.getLong(cursor.getColumnIndexOrThrow("self_id")),
                sentTimestamp = cursor.getLong(cursor.getColumnIndexOrThrow("sent_timestamp")),
                receivedTimestamp = cursor.getLong(cursor.getColumnIndexOrThrow("received_timestamp")),
                protocol = cursor.getInt(cursor.getColumnIndexOrThrow("message_protocol")),
                status = cursor.getInt(cursor.getColumnIndexOrThrow("message_status")),
                seen = cursor.getInt(cursor.getColumnIndexOrThrow("seen")),
                read = cursor.getInt(cursor.getColumnIndexOrThrow("read")),
                smsMessageUri = cursor.getString(cursor.getColumnIndexOrThrow("sms_message_uri")),
                smsPriority = cursor.getInt(cursor.getColumnIndexOrThrow("sms_priority")),
                smsMessageSize = cursor.getLong(cursor.getColumnIndexOrThrow("sms_message_size")),
                mmsSubject = cursor.getString(cursor.getColumnIndexOrThrow("mms_subject")),
                mmsTransactionId = cursor.getString(cursor.getColumnIndexOrThrow("mms_transaction_id")),
                mmsContentLocation = cursor.getString(cursor.getColumnIndexOrThrow("mms_content_location")),
                mmsExpiry = cursor.getLong(cursor.getColumnIndexOrThrow("mms_expiry")),
                rawTelephonyStatus = cursor.getInt(cursor.getColumnIndexOrThrow("raw_status")),
                retryStartTimestamp = cursor.getLong(cursor.getColumnIndexOrThrow("retry_start_timestamp")),
            )
        }

    @Test
    fun manualWrites101WithUiLegs() = runTest {
        val outcome = writer.insertPlaceholder(
            notificationRecord(),
            subId = 3,
            allowAutoRetrieve = false,
        )

        assertNotNull(outcome)
        val row = outcome!!.row
        assertEquals(false, row.autoDownload)
        val message = messageRow()
        assertEquals(101, message.status) // YET_TO_MANUAL_DOWNLOAD
        assertEquals(0L, message.retryStartTimestamp) // 仅 auto 分支写 retry_start
        assertEquals(0, message.read)
        assertEquals(0, message.seen) // observable=false 且未拉黑
        assertEquals(2, message.protocol) // 通知行 → MMS_PUSH_NOTIFICATION
        assertEquals(row.messageId.toLong(), message.id)
        assertEquals(row.conversationId.toLong(), message.conversationId)
        // manual 分支:无条件 self id 广播 quirk(编排器版本不广播,接收链显式补;
        // 值 = 会话当前 self id——新库默认 self 行 id 为 1)。
        assertEquals(1, uiReads.broadcasts.size)
        assertEquals(row.conversationId, uiReads.broadcasts[0].first)
        // toast 载荷(部件空 → empty part → 文本空串)
        assertNotNull(outcome.manualToast)
        assertEquals(row.conversationId, outcome.manualToast!!.conversationId)
        assertEquals("", outcome.manualToast!!.messageText)
        // 会话行已建(archived = blocked = false)
        db.openHelper.writableDatabase.query("SELECT archive_status FROM conversations").use {
            assertTrue(it.moveToFirst())
            assertEquals(0, it.getInt(0))
        }
    }

    @Test
    fun autoWrites104WithRetryStart() = runTest {
        val outcome = writer.insertPlaceholder(
            notificationRecord(),
            subId = 3,
            allowAutoRetrieve = true,
        )

        assertNotNull(outcome)
        assertTrue(outcome!!.row.autoDownload)
        val message = messageRow()
        assertEquals(104, message.status) // RETRYING_AUTO_DOWNLOAD
        assertEquals(1_700_000_000_000L, message.retryStartTimestamp) // = received
        assertNull(outcome.manualToast)
        assertTrue(uiReads.broadcasts.isEmpty())
    }

    @Test
    fun blockedArchivesAndMarksSeen() = runTest {
        // 拉黑判定输入 = participants 表的 blocked 行(真实链同源)。
        db.openHelper.writableDatabase.execSQL(
            "INSERT INTO participants (normalized_destination, sub_id, blocked) " +
                "VALUES ('+15550007', -2, 1)",
        )

        val outcome = writer.insertPlaceholder(
            notificationRecord(),
            subId = 3,
            allowAutoRetrieve = true, // 拉黑压过偏好:autoDownload = !blocked && allow
        )

        assertNotNull(outcome)
        assertEquals(false, outcome!!.row.autoDownload)
        val message = messageRow()
        // **占位的可见性语义与 finalize 有意不同**:mSeen = observable 并 blocked(:105)。
        assertEquals(1, message.seen)
        assertEquals(0, message.read)
        // 会话按 blocked 归档(旧 :94-96 的 archived = blocked)。
        db.openHelper.writableDatabase.query("SELECT archive_status FROM conversations").use {
            assertTrue(it.moveToFirst())
            assertEquals(1, it.getInt(0))
        }
        // manual 分支腿齐备(元数据刷新的广播 + toast 载荷)。
        assertEquals(1, uiReads.broadcasts.size)
        assertNotNull(outcome.manualToast)
    }

    @Test
    fun settleReadsToastPayload() = runTest {
        val outcome = writer.insertPlaceholder(
            notificationRecord(),
            subId = 3,
            allowAutoRetrieve = false,
        )!!
        val messageId = outcome.row.messageId.toLong()

        val ui = writer.settleDownloadFailure(
            MmsDownloadFailureParams(
                messageId = messageId.toString(),
                conversationId = outcome.row.conversationId,
                bugleStatus = 106,
                rawStatus = 0,
                autoDownload = true,
                subId = 3,
            ),
        )

        // auto 分支 toast 载荷(行存在 → 非空;部件空 → 文本空串)。
        assertNotNull(ui.autoToast)
        assertEquals(outcome.row.conversationId, ui.autoToast!!.conversationId)
        assertEquals("", ui.autoToast!!.messageText)
    }

    @Test
    fun settleMissingRowYieldsNullToast() = runTest {
        val ui = writer.settleDownloadFailure(
            MmsDownloadFailureParams(
                messageId = "404",
                conversationId = null,
                bugleStatus = 106,
                rawStatus = 0,
                autoDownload = true,
                subId = 3,
            ),
        )

        // 旧行缺失 → 同旧码跳过 toast(:357-360 readMessageData null 分支)。
        assertNull(ui.autoToast)
    }
}
