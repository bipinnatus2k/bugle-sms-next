package dev.bipinnatus.messaging.core.data.mms

import android.content.Context
import android.net.Uri
import android.provider.Telephony.Mms
import android.support.v7.mms.pdu.PduHeaders
import dev.bipinnatus.messaging.core.mmsprotocol.pdu.PduPersisterBridge
import dev.bipinnatus.messaging.core.data.BugleDatabase
import dev.bipinnatus.messaging.core.domain.EngineClock
import dev.bipinnatus.messaging.core.domain.MmsErrorKind
import dev.bipinnatus.messaging.core.domain.MmsResult
import dev.bipinnatus.messaging.core.domain.MmsTransport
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
 * Z2:接收编排用例测试(解析 → 去重 → persist → 占位行 → auto/manual 决策 → DEFERRED
 * NotifyResp)。真实 PduFacade(NotificationInd 经 mmslib PduComposer 组出,正路径字节)+
 * 记录型 transport/persist 桥/telephony 网关/legacy 缝。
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

    private class FakeLegacy : LegacyMmsOperations {
        val placeholderCalls = Collections.synchronizedList(mutableListOf<String>())
        var autoDownload = false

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
        override fun selfNormalizedDestination(subId: Int): String? = "+15550001"
        override fun onNewMessageInserted(timestampMillis: Long) = Unit
        override fun insertMmsPlaceholderInTransaction(
            notificationUri: String,
            subId: Int,
        ): MmsPlaceholderRow? {
            placeholderCalls.add(notificationUri)
            return MmsPlaceholderRow(
                messageId = "77", conversationId = "conv-1", autoDownload = autoDownload,
            )
        }
        override fun finalizeDownloadedMms(params: MmsDownloadFinalizeParams): Boolean = true
        override fun onDownloadSettledFailure(params: MmsDownloadFailureParams) = Unit
    }

    private lateinit var context: Context
    private lateinit var db: BugleDatabase
    private lateinit var transport: FakeTransport
    private lateinit var bridge: FakeBridge
    private lateinit var gateway: FakeGateway
    private lateinit var legacy: FakeLegacy
    private lateinit var useCase: ReceiveMmsUseCase

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication() as Context
        db = BugleDatabase.create(context, "z2-receive-test-${System.nanoTime()}")
        transport = FakeTransport()
        bridge = FakeBridge()
        gateway = FakeGateway()
        legacy = FakeLegacy()
        val pduFacade = PduFacade(context, supportMmsContentDisposition = { true }, persisterBridge = bridge)
        val channels = MmsEngineChannels(
            context = context,
            pduFacade = pduFacade,
            transport = transport,
            config = MmsConfigStore(context),
            mmsGateway = gateway,
            legacy = legacy,
            dao = db.queueDao(),
        )
        useCase = ReceiveMmsUseCase(
            pduFacade = pduFacade,
            channels = channels,
            config = MmsConfigStore(context),
            mmsGateway = gateway,
            legacy = legacy,
            clock = FakeClock(),
        )
    }

    @After
    fun tearDown() {
        db.close()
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
        legacy.autoDownload = false

        val outcome = useCase.receive(subId = 3, pushData = notificationIndBytes())

        assertTrue(outcome is ReceiveMmsOutcome.Received)
        assertEquals(false, (outcome as ReceiveMmsOutcome.Received).row.autoDownload)
        // 占位 persist:NotificationInd → Mms.Inbox,subId/本机号随行(旧 processReceivedPdu :1933)
        assertEquals(1, bridge.calls.size)
        assertEquals(PduHeaders.MESSAGE_TYPE_NOTIFICATION_IND, bridge.calls[0].first)
        assertEquals(Mms.Inbox.CONTENT_URI, bridge.calls[0].second)
        assertEquals(3, bridge.calls[0].third)
        // 占位行事务以 persist 产物为入参
        assertEquals(listOf("content://mms/900"), legacy.placeholderCalls.toList())
        // manual → DEFERRED NotifyResp(旧 doBackgroundWork :163-176)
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
        legacy.autoDownload = true

        val outcome = useCase.receive(subId = 3, pushData = notificationIndBytes())

        assertTrue(outcome is ReceiveMmsOutcome.Received)
        assertTrue((outcome as ReceiveMmsOutcome.Received).row.autoDownload)
        // auto 下载路径不立即回 NotifyResp(RETRIEVED 在下载成功段,旧 :1674-1682)
        assertTrue(transport.sends.isEmpty())
    }

    @Test
    fun duplicateNotificationSkipsPersistAndPlaceholder() = runTest {
        gateway.dupCount = 1

        val outcome = useCase.receive(subId = 3, pushData = notificationIndBytes())

        assertTrue(outcome is ReceiveMmsOutcome.Duplicate)
        assertTrue(bridge.calls.isEmpty())
        assertTrue(legacy.placeholderCalls.isEmpty())
        assertTrue(transport.sends.isEmpty())
    }

    @Test
    fun invalidPushDataReturnsInvalidPdu() = runTest {
        val outcome = useCase.receive(subId = 3, pushData = byteArrayOf(0x01, 0x02, 0x03))

        assertTrue(outcome is ReceiveMmsOutcome.InvalidPdu)
        assertTrue(bridge.calls.isEmpty())
        assertTrue(legacy.placeholderCalls.isEmpty())
    }
}
