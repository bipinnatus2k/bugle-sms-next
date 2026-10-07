package dev.bipinnatus.messaging.core.data.mms

import android.content.Context
import android.net.Uri
import android.provider.Telephony.Mms
import android.support.v7.mms.pdu.PduHeaders
import dev.bipinnatus.messaging.core.mmsprotocol.pdu.PduPersisterBridge
import dev.bipinnatus.messaging.core.data.BugleDatabase
import dev.bipinnatus.messaging.core.data.FakeTelephonyGateway
import dev.bipinnatus.messaging.core.data.di.ConversationUiAccess
import dev.bipinnatus.messaging.core.data.di.SyncAccess
import dev.bipinnatus.messaging.core.data.sync.SyncConversationOrchestrator
import dev.bipinnatus.messaging.core.domain.EngineClock
import dev.bipinnatus.messaging.core.domain.MmsErrorKind
import dev.bipinnatus.messaging.core.domain.MmsResult
import dev.bipinnatus.messaging.core.domain.MmsTransport
import dev.bipinnatus.messaging.core.domain.SyncService
import dev.bipinnatus.messaging.core.domain.TelephonySmsGateway
import dev.bipinnatus.messaging.core.mmsprotocol.config.MmsConfigStore
import dev.bipinnatus.messaging.core.mmsprotocol.pdu.PduFacade
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.Collections

/**
 * Z2:接收编排用例测试(解析 → 去重 → persist → loadMms 投影 → 占位行 → auto/manual
 * 决策 → DEFERRED NotifyResp)。真实 PduFacade(NotificationInd 经 mmslib PduComposer 组出,
 * 正路径字节)+ 记录型 transport/persist 桥/telephony 网关/legacy 缝。S12 起 bugle_db 半边
 * 为真 [MmsPlaceholderWriter](内存名真库),占位行/会话行真实落库。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ReceiveMmsUseCaseTest {

    private class FakeClock : EngineClock {
        override fun nowMillis(): Long = 1_700_000_000_000L
    }

    private class FakeTransport : MmsTransport {
        val sends = Collections.synchronizedList(mutableListOf<Pair<ByteArray, String?>>())

        override suspend fun send(subId: Int, pdu: ByteArray, locationUrl: String?): MmsResult {
            sends.add(pdu to locationUrl)
            return MmsResult(MmsErrorKind.NONE)
        }

        override suspend fun download(subId: Int, contentLocation: String): MmsResult =
            throw UnsupportedOperationException()
    }

    private class FakeBridge : PduPersisterBridge {
        val calls = Collections.synchronizedList(mutableListOf<Triple<Int, Uri, Int>>())
        override fun persist(
            pdu: android.support.v7.mms.pdu.GenericPdu,
            uri: Uri,
            subId: Int,
            subPhoneNumber: String?,
        ): Uri? {
            calls.add(Triple(pdu.messageType, uri, subId))
            return Uri.withAppendedPath(Mms.CONTENT_URI, "900")
        }
    }

    private class FakeGateway : MmsTelephonyGateway {
        var dupCount = 0
        override fun clearMmsStatus(uri: String?) = Unit
        override fun updateMmsSendingStatus(uri: String, box: Int, timestampMillis: Long): Boolean = true
        override fun updateSentMmsStatus(uri: String, responseStatus: Int, messageIdIso: String?) = Unit
        override fun updateRetrieveStatus(notificationUri: String, retrieveStatus: Int) = Unit
        override fun updateReceivedMmsMeta(
            uri: String,
            dateSeconds: Long,
            transactionId: String?,
            expirySeconds: Long,
        ) = Unit
        override fun markSentRowReadSeen(uri: String) = Unit
        override fun delete(uri: String?) = Unit
        override fun queryDupNotificationCount(transactionId: String?, nowSeconds: Long): Int = dupCount
    }

    /** 落库半边的 telephony 读面(收件人原始查询;1:1 → 发件人短路)。 */
    private class WriterGateway : TelephonySmsGateway by FakeTelephonyGateway() {
        override suspend fun getRecipientsByThread(threadId: Long): List<String> = listOf("+15550007")

        override suspend fun queryMmsSenderAddress(mmsId: Long): String? = null
    }

    /** S12 收窄后的 :app 缝 fake(telephony 投影 + 偏好读 + UI 收尾记录)。 */
    private class FakeLegacy : LegacyMmsOperations {
        val loadCalls = Collections.synchronizedList(mutableListOf<String>())
        val manualSettles = Collections.synchronizedList(mutableListOf<MmsPlaceholderOutcome>())
        var autoRetrieve = false

        override fun selfCanonicalNumber(subId: Int): String? = "+15550001"
        override fun prepareImagePart(
            subId: Int,
            uri: Uri,
            contentType: String,
            width: Int,
            height: Int,
            widthLimit: Int,
            heightLimit: Int,
            maxPartSize: Int,
        ): PreparedImagePart? = throw UnsupportedOperationException()
        override fun loadMmsRecord(notificationUri: String): FinalizedMmsRecord {
            loadCalls.add(notificationUri)
            return FinalizedMmsRecord(
                mmsId = 900L,
                uri = notificationUri,
                threadId = 42L,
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
        }
        override fun allowMmsAutoRetrieve(subId: Int): Boolean = autoRetrieve
        override fun onPlaceholderManualSettled(outcome: MmsPlaceholderOutcome) {
            manualSettles.add(outcome)
        }
        override fun onDownloadSettledFailureUi(params: MmsDownloadFailureParams, ui: MmsFailureUi) =
            Unit
        override fun finalizeDownloadedMms(params: MmsDownloadFinalizeParams): Boolean = true
    }

    /** 记录型 SyncService 替身(只暴露用例触达的 onNewMessageInserted)。 */
    private class RecordingSyncService : SyncService {
        val insertedTimestamps = mutableListOf<Long>()
        override fun startSyncBatch(upperBoundTimestamp: Long) = Unit
        override fun onNewMessageInserted(timestamp: Long) {
            insertedTimestamps.add(timestamp)
        }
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

    private lateinit var context: Context
    private lateinit var db: BugleDatabase
    private lateinit var transport: FakeTransport
    private lateinit var bridge: FakeBridge
    private lateinit var gateway: FakeGateway
    private lateinit var legacy: FakeLegacy
    private lateinit var uiReads: RecordingUiReads
    private lateinit var useCase: ReceiveMmsUseCase

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication() as Context
        db = BugleDatabase.create(context, "z2-receive-test-${System.nanoTime()}")
        transport = FakeTransport()
        bridge = FakeBridge()
        gateway = FakeGateway()
        legacy = FakeLegacy()
        uiReads = RecordingUiReads()
        SyncAccess.testOverride = RecordingSyncService()
        ConversationUiAccess.testOverride = uiReads
        val pduFacade = PduFacade(context, supportMmsContentDisposition = { true }, persisterBridge = bridge)
        val writerGateway = WriterGateway()
        val placeholderWriter = MmsPlaceholderWriter(
            context = context,
            database = db,
            gateway = writerGateway,
            orchestratorFactory = { gw ->
                SyncConversationOrchestrator(
                    database = db,
                    gateway = gw,
                    simCountryForSub = { null },
                )
            },
        )
        val channels = MmsEngineChannels(
            context = context,
            pduFacade = pduFacade,
            transport = transport,
            config = MmsConfigStore(context),
            mmsGateway = gateway,
            legacy = legacy,
            placeholderWriter = placeholderWriter,
            dao = db.queueDao(),
        )
        useCase = ReceiveMmsUseCase(
            context = context,
            pduFacade = pduFacade,
            channels = channels,
            config = MmsConfigStore(context),
            mmsGateway = gateway,
            legacy = legacy,
            placeholderWriter = placeholderWriter,
            clock = FakeClock(),
        )
    }

    @After
    fun tearDown() {
        db.close()
        SyncAccess.testOverride = null
        ConversationUiAccess.testOverride = null
    }

    /**
     * M-Notification.ind 手工字节(mandatory = content-location/expiry/message-class/
     * message-size/transaction-id,PduParser.checkMandatoryHeader;字段编码同
     * PduFacadePositivePathTest:Expiry = Value-length + Absolute-token + Long-integer)。
     */
    private fun notificationIndBytes(): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        out.write(bytes(0x8C, 0x82))                       // Message-Type = m-notification-ind
        out.write(bytes(0x98, 'T'.code, '0'.code, 0x00))   // Transaction-Id "T0"
        out.write(bytes(0x8D, 0x12))                       // MMS-Version 1.2
        out.write(bytes(0x83))                             // Content-Location 头
        out.write("http://mmsc.example/tid".toByteArray()) //   Text-string(url 不含 '=' 结尾)
        out.write(0x00)
        out.write(bytes(0x88, 0x06, 0x80))                 // Expiry = Value-length(6)+ Absolute + Long-int(4)
        out.write(bytes(0x00, 0x0B, 0x3A, 0x00))           //   1_800_000_000 = 0x6B49D200
        out.write(bytes(0x8A))                             // Message-Class
        out.write("personal".toByteArray())                //   Text-string
        out.write(0x00)
        out.write(bytes(0x8E, 0x04, 0x00, 0x00, 0x04, 0xD2)) // Message-Size = 1234(Long-integer)
        return out.toByteArray()
    }

    private fun bytes(vararg ints: Int): ByteArray = ByteArray(ints.size) { ints[it].toByte() }

    @Test
    fun manualReceivePersistsPlaceholderAndSendsDeferredNotifyResp() = runTest {
        legacy.autoRetrieve = false

        val outcome = useCase.receive(subId = 3, pushData = notificationIndBytes())

        assertTrue(outcome is ReceiveMmsOutcome.Received)
        assertEquals(false, (outcome as ReceiveMmsOutcome.Received).row.autoDownload)
        // 占位 persist:NotificationInd → Mms.Inbox,subId/本机号随行(旧 processReceivedPdu :1933)
        assertEquals(1, bridge.calls.size)
        assertEquals(PduHeaders.MESSAGE_TYPE_NOTIFICATION_IND, bridge.calls[0].first)
        assertEquals(Mms.Inbox.CONTENT_URI, bridge.calls[0].second)
        assertEquals(3, bridge.calls[0].third)
        // telephony 行读取以 persist 产物为入参(S12 接缝新形状)
        assertEquals(listOf("content://mms/900"), legacy.loadCalls.toList())
        // 占位行真实落库:YET_TO_MANUAL_DOWNLOAD(101)、未读未见、通知协议、无 retry_start
        db.openHelper.writableDatabase.query(
            "SELECT message_status, seen, read, message_protocol, retry_start_timestamp FROM messages",
        ).use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals(101, cursor.getInt(0))
            assertEquals(0, cursor.getInt(1))
            assertEquals(0, cursor.getInt(2))
            assertEquals(2, cursor.getInt(3))
            assertEquals(0L, cursor.getLong(4))
        }
        // manual → UI 收尾(旧 :141-147 的 toast+通知面过桥)+ DEFERRED NotifyResp(:163-176)
        assertEquals(1, legacy.manualSettles.size)
        assertEquals(
            legacy.manualSettles[0].row.conversationId,
            (outcome as ReceiveMmsOutcome.Received).row.conversationId,
        )
        assertEquals(1, transport.sends.size)
        val (pdu, location) = transport.sends[0]
        val resp = android.support.v7.mms.pdu.PduParser(pdu, true).parse()
        assertTrue(resp is android.support.v7.mms.pdu.NotifyRespInd)
        assertEquals(
            PduHeaders.STATUS_DEFERRED.toLong(),
            (resp as android.support.v7.mms.pdu.NotifyRespInd).status.toLong(),
        )
        assertEquals("T0", String(resp.transactionId!!))
    }

    @Test
    fun autoReceiveSendsNoResponseAtReceiveTime() = runTest {
        legacy.autoRetrieve = true

        val outcome = useCase.receive(subId = 3, pushData = notificationIndBytes())

        assertTrue(outcome is ReceiveMmsOutcome.Received)
        assertTrue((outcome as ReceiveMmsOutcome.Received).row.autoDownload)
        // 占位行真实落库:RETRYING_AUTO_DOWNLOAD(104)+ retry_start = received(旧 :361-366)
        db.openHelper.writableDatabase.query(
            "SELECT message_status, retry_start_timestamp FROM messages",
        ).use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals(104, cursor.getInt(0))
            assertEquals(1_700_000_000_000L, cursor.getLong(1))
        }
        assertTrue(legacy.manualSettles.isEmpty())
        // auto 下载路径不立即回 NotifyResp(RETRIEVED 在下载成功段,旧 :1674-1682)
        assertTrue(transport.sends.isEmpty())
    }

    @Test
    fun duplicateNotificationSkipsPersistAndPlaceholder() = runTest {
        gateway.dupCount = 1

        val outcome = useCase.receive(subId = 3, pushData = notificationIndBytes())

        assertTrue(outcome is ReceiveMmsOutcome.Duplicate)
        assertTrue(bridge.calls.isEmpty())
        assertTrue(legacy.loadCalls.isEmpty())
        assertTrue(transport.sends.isEmpty())
    }

    @Test
    fun invalidPushDataReturnsInvalidPdu() = runTest {
        val outcome = useCase.receive(subId = 3, pushData = byteArrayOf(0x01, 0x02, 0x03))

        assertTrue(outcome is ReceiveMmsOutcome.InvalidPdu)
        assertTrue(bridge.calls.isEmpty())
        assertTrue(legacy.loadCalls.isEmpty())
    }
}
