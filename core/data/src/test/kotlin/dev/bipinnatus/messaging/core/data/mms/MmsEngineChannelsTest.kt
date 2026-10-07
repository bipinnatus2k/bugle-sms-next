package dev.bipinnatus.messaging.core.data.mms

import android.content.Context
import android.content.ContentValues
import android.net.Uri
import android.provider.Telephony.Mms
import android.support.v7.mms.pdu.PduHeaders
import android.support.v7.mms.pdu.SendReq
import dev.bipinnatus.messaging.core.data.BugleDatabase
import dev.bipinnatus.messaging.core.data.FakeTelephonyGateway
import dev.bipinnatus.messaging.core.data.di.SyncAccess
import dev.bipinnatus.messaging.core.data.sync.SyncConversationOrchestrator
import dev.bipinnatus.messaging.core.data.dao.QueueDownloadRow
import dev.bipinnatus.messaging.core.data.dao.QueueMessageRow
import dev.bipinnatus.messaging.core.domain.MmsErrorKind
import dev.bipinnatus.messaging.core.domain.MmsResult
import dev.bipinnatus.messaging.core.domain.MmsTransport
import dev.bipinnatus.messaging.core.domain.SyncService
import dev.bipinnatus.messaging.core.domain.SendOutcome
import dev.bipinnatus.messaging.core.mmsprotocol.config.MmsConfigStore
import dev.bipinnatus.messaging.core.mmsprotocol.pdu.PduFacade
import dev.bipinnatus.messaging.core.mmsprotocol.pdu.PduPersisterBridge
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
import java.util.Collections

/**
 * Z2:引擎 MMS 通道的协议段测试(发送:组装 → persist 镜像 → transport → SendConf → 结局;
 * 下载:transport → RetrieveConf → NotifyResp/Ack → persist → legacy finalize)。真实
 * PduFacade(含手编 SendConf/RetrieveConf 正路径字节,见 PduFacadePositivePathTest 的同款
 * 构造)+ 记录型 transport/telephony 网关/legacy 缝;Room 库做行回写观测。
 */

/** byteArrayOf 的 Int 字面量版(0x80+ 的字节免 toByte 噪声)。 */
private fun bytes(vararg ints: Int): ByteArray = ByteArray(ints.size) { ints[it].toByte() }

/** M-Send.conf(OK)手工字节(FakeTransport 的默认成功响应;与通道测试同构)。 */
private fun sendConfBytes(responseStatus: Int): ByteArray {
    val out = java.io.ByteArrayOutputStream()
    out.write(bytes(0x8C, 0x81))
    out.write(bytes(0x98, 'T'.code, '1'.code, 0x00))
    out.write(bytes(0x8D, 0x12))
    out.write(bytes(0x92, responseStatus))
    out.write(bytes(0x8B, 'M'.code, 'I'.code, 'D'.code, 0x00)) // Message-Id "MID"
    return out.toByteArray()
}

private fun sendConfOk(): ByteArray = sendConfBytes(PduHeaders.RESPONSE_STATUS_OK)

/** M-Retrieve.conf(OK)手工字节(见 PduFacadePositivePathTest 的字段注释)。 */
private fun retrieveConfOk(): ByteArray {
    val out = java.io.ByteArrayOutputStream()
    out.write(bytes(0x8C, 0x84))
    out.write(bytes(0x98, 'T'.code, '2'.code, 0x00))
    out.write(bytes(0x8D, 0x12))
    out.write(bytes(0x99, 0x80)) // Retrieve-Status OK
    out.write(bytes(0x85, 0x04, 0x65, 0x53, 0xF9, 0x00)) // Date
    out.write(bytes(0x84, 0xA3)) // Content-Type multipart.mixed
    out.write(0x00) // Parts: count = 0
    return out.toByteArray()
}

/** MMS 引擎通道的协议段测试 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MmsEngineChannelsTest {

    // ------------------------------------------------------------------
    // fakes
    // ------------------------------------------------------------------

    /** 记录型传输器:send 记录 (subId, pdu, location),download 记录 (subId, location);按序弹脚本结果。 */
    private class FakeTransport : MmsTransport {
        class SentCall(val subId: Int, val pdu: ByteArray, val locationUrl: String?)
        class DownloadCall(val subId: Int, val contentLocation: String)

        val sends = Collections.synchronizedList(mutableListOf<SentCall>())
        val downloads = Collections.synchronizedList(mutableListOf<DownloadCall>())
        private val scripted = ArrayDeque<MmsResult>()

        fun script(result: MmsResult) {
            scripted.addLast(result)
        }

        private fun next(default: MmsResult): MmsResult = synchronized(scripted) {
            if (scripted.isEmpty()) default else scripted.removeFirst()
        }

        override suspend fun send(subId: Int, pdu: ByteArray, locationUrl: String?): MmsResult {
            sends.add(SentCall(subId, pdu, locationUrl))
            return next(MmsResult(MmsErrorKind.NONE, pduBytes = sendConfOk()))
        }

        override suspend fun download(subId: Int, contentLocation: String): MmsResult {
            downloads.add(DownloadCall(subId, contentLocation))
            return next(MmsResult(MmsErrorKind.NONE, pduBytes = retrieveConfOk()))
        }
    }

    /** 记录型 telephony mms 网关(只记录,不触真 ContentResolver)。 */
    private class FakeMmsGateway : MmsTelephonyGateway {
        val clearStatusCalls = mutableListOf<String>()
        val sendingStatusCalls = mutableListOf<Triple<String, Int, Long>>()
        val sentStatusCalls = mutableListOf<Triple<String, Int, String?>>()
        val retrieveStatusCalls = mutableListOf<Pair<String, Int>>()
        val receivedMetaCalls = mutableListOf<Array<Any?>>()
        val readSeenCalls = mutableListOf<String>()
        val deletes = mutableListOf<String>()
        var dupCount: Int = 0

        override fun clearMmsStatus(uri: String?) {
            uri?.let { clearStatusCalls.add(it) }
        }

        override fun updateMmsSendingStatus(uri: String, box: Int, timestampMillis: Long) =
            sendingStatusCalls.add(Triple(uri, box, timestampMillis)).let { true }

        override fun updateSentMmsStatus(uri: String, responseStatus: Int, messageIdIso: String?) {
            sentStatusCalls.add(Triple(uri, responseStatus, messageIdIso))
        }

        override fun updateRetrieveStatus(notificationUri: String, retrieveStatus: Int) {
            retrieveStatusCalls.add(notificationUri to retrieveStatus)
        }

        override fun updateReceivedMmsMeta(
            uri: String,
            dateSeconds: Long,
            transactionId: String?,
            expirySeconds: Long,
        ) {
            receivedMetaCalls.add(arrayOf(uri, dateSeconds, transactionId, expirySeconds))
        }

        override fun markSentRowReadSeen(uri: String) {
            readSeenCalls.add(uri)
        }

        override fun delete(uri: String?) {
            uri?.let { deletes.add(it) }
        }

        override fun queryDupNotificationCount(transactionId: String?, nowSeconds: Long): Int =
            dupCount
    }

    /** 记录型 persist 桥:产出 content://mms/<递增 id>;记录 (pduType, uri, subId, phone)。 */
    private class FakeBridge : PduPersisterBridge {
        class PersistCall(val pduType: Int, val uri: Uri, val subId: Int, val subPhoneNumber: String?)

        val calls = mutableListOf<PersistCall>()
        var nextId: Int = 500

        override fun persist(pdu: android.support.v7.mms.pdu.GenericPdu, uri: Uri, subId: Int, subPhoneNumber: String?): Uri? {
            calls.add(PersistCall(pdu.messageType, uri, subId, subPhoneNumber))
            return Uri.withAppendedPath(Mms.CONTENT_URI, (nextId++).toString())
        }
    }

    /** 记录型 legacy 缝(发送侧图片直还字节;下载 finalize 记录 + 可脚本化结果)。 */
    private open class FakeLegacy : LegacyMmsOperations {
        val finalized = mutableListOf<MmsDownloadFinalizeParams>()
        val failures = mutableListOf<MmsDownloadFailureParams>()
        var finalizeResult: Boolean = true
        var preparedImage: PreparedImagePart? = null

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
        ): PreparedImagePart? = preparedImage

        override fun loadMmsRecord(notificationUri: String): FinalizedMmsRecord =
            throw UnsupportedOperationException()

        override fun allowMmsAutoRetrieve(subId: Int): Boolean = false

        override fun onPlaceholderManualSettled(outcome: MmsPlaceholderOutcome) = Unit

        override fun finalizeDownloadedMms(params: MmsDownloadFinalizeParams): Boolean {
            finalized.add(params)
            return finalizeResult
        }

        override fun onDownloadSettledFailureUi(params: MmsDownloadFailureParams, ui: MmsFailureUi) {
            failures.add(params)
        }
    }

    // ------------------------------------------------------------------
    // fixtures
    // ------------------------------------------------------------------

    private lateinit var context: Context
    private lateinit var db: BugleDatabase
    private lateinit var transport: FakeTransport
    private lateinit var gateway: FakeMmsGateway
    private lateinit var bridge: FakeBridge
    private lateinit var legacy: FakeLegacy
    private lateinit var channels: MmsEngineChannels
    private var destinations = 0
    private var selfId: Long = 0

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication() as Context
        db = BugleDatabase.create(context, "z2-channels-test-${System.nanoTime()}")
        transport = FakeTransport()
        gateway = FakeMmsGateway()
        bridge = FakeBridge()
        legacy = FakeLegacy()
        SyncAccess.testOverride = RecordingSyncService()
        val pduFacade = PduFacade(
            context = context,
            supportMmsContentDisposition = { true },
            persisterBridge = bridge,
        )
        channels = MmsEngineChannels(
            context = context,
            pduFacade = pduFacade,
            transport = transport,
            config = MmsConfigStore(context),
            mmsGateway = gateway,
            legacy = legacy,
            placeholderWriter = placeholderWriter(),
            dao = db.queueDao(),
        )
    }

    /** S12:失败收尾 DB 半边的真 writer(内存名真库 + 哑网关;本套只测通道编排面)。 */
    private fun placeholderWriter(): MmsPlaceholderWriter =
        MmsPlaceholderWriter(
            context = context,
            database = db,
            gateway = FakeTelephonyGateway(),
            orchestratorFactory = { gw ->
                SyncConversationOrchestrator(
                    database = db,
                    gateway = gw,
                    simCountryForSub = { null },
                )
            },
        )

    @After
    fun tearDown() {
        db.close()
        SyncAccess.testOverride = null
    }

    private var notifSeed = 0

    private fun messageIdSeed(): Int = ++notifSeed

    private fun insertMessageRow(
        status: Int,
        protocol: Int = 1,
        contentLocation: String = "http://mmsc.example/msg",
        transactionId: String = "T2",
        retryStart: Long = System.currentTimeMillis(),
    ): Pair<Long, Long> {
        val writable = db.openHelper.writableDatabase
        destinations++
        val conversationId = writable.insert(
            "conversations", 0, ContentValues().apply { put("sort_timestamp", 1_000L) },
        )
        if (selfId == 0L) {
            selfId = writable.insert(
                "participants", 0, ContentValues().apply {
                    put("sub_id", 2)
                    put("sim_slot_id", -1)
                    put("normalized_destination", "+15550001")
                    put("send_destination", "+15550001")
                },
            )
        }
        val targetId = writable.insert(
            "participants", 0, ContentValues().apply {
                put("sub_id", -100)
                put("sim_slot_id", -1)
                put("normalized_destination", "t$destinations-5550100")
                put("send_destination", "555-0100")
            },
        )
        writable.insert(
            "conversation_participants", 0, ContentValues().apply {
                put("conversation_id", conversationId)
                put("participant_id", targetId)
            },
        )
        val messageId = writable.insert(
            "messages", 0, ContentValues().apply {
                put("conversation_id", conversationId)
                put("sender_id", targetId)
                put("self_id", selfId)
                put("sent_timestamp", 1_000L)
                put("received_timestamp", 1_000L)
                put("message_protocol", protocol)
                put("message_status", status)
                put("seen", 1)
                put("read", 0)
                put("sms_message_uri", "content://mms/notif/" + messageIdSeed())
                put("mms_transaction_id", transactionId)
                put("mms_content_location", contentLocation)
                put("mms_expiry", 1_900_000_000_000L)
                put("retry_start_timestamp", retryStart)
            },
        )
        writable.insert(
            "parts", 0, ContentValues().apply {
                put("message_id", messageId)
                put("conversation_id", conversationId)
                put("text", "hello mms")
                put("content_type", "text/plain")
                put("width", -1)
                put("height", -1)
            },
        )
        return messageId to conversationId
    }

    private fun rowOf(messageId: Long): QueueMessageRow {
        val readable = db.openHelper.readableDatabase
        return readable.query(
            "SELECT conversation_id, sms_message_uri, received_timestamp, " +
                "retry_start_timestamp, message_status, message_protocol " +
                "FROM messages WHERE _id = ?",
            arrayOf(messageId.toString()),
        ).use { c ->
            c.moveToFirst()
            QueueMessageRow(
                id = messageId,
                conversationId = c.getLong(0),
                smsMessageUri = c.getString(1),
                receivedTimestamp = c.getLong(2),
                retryStartTimestamp = c.getLong(3),
                status = c.getInt(4),
                protocol = c.getInt(5),
            )
        }
    }

    // ------------------------------------------------------------------
    // 发送通道
    // ------------------------------------------------------------------

    @Test
    fun sendComposesPersistsMirrorWritesUriBackAndSends() = runTest {
        val (id, _) = insertMessageRow(status = 4)
        val row = rowOf(id)

        val result = channels.sendMms(row, subId = 2)

        assertEquals(SendOutcome.SENT, result.outcome)
        // transport 恰一次,locationUrl = null(旧 sendMms 同)
        assertEquals(1, transport.sends.size)
        assertNull(transport.sends[0].locationUrl)
        assertEquals(2, transport.sends[0].subId)
        // 组包回读:SendReq + 收件人清洗 + 文本 part
        val sent = transport.sends[0].pdu
        assertTrue(sent.isNotEmpty())
        val parsed = android.support.v7.mms.pdu.PduParser(sent, true).parse()
        assertTrue(parsed is SendReq)
        val req = parsed as SendReq
        assertEquals("5550100", req.to[0].string.replace("/TYPE=PLMN", "")) // 剥分隔符(:2026)
        // persist 镜像:SendReq → Mms.Sent box,subId/本机号随行(insertSendReq 锚)
        assertEquals(1, bridge.calls.size)
        assertEquals(PduHeaders.MESSAGE_TYPE_SEND_REQ, bridge.calls[0].pduType)
        assertEquals(Mms.Sent.CONTENT_URI, bridge.calls[0].uri)
        assertEquals(2, bridge.calls[0].subId)
        assertEquals("+15550001", bridge.calls[0].subPhoneNumber)
        // persist 后 READ/SEEN=1 打在镜像产物行上(insertSendReq :910-913 的 update 段)+
        // 行地址回写(updateMessageUri 锚);telephonyUri = 桥返回的镜像行地址。
        assertEquals(listOf(result.telephonyUri), gateway.readSeenCalls)
        assertEquals(result.telephonyUri, smsMessageUriOf(id))
    }

    @Test
    fun sendConfOkMapsToSentAndWritesResponseStatus() = runTest {
        val (id, _) = insertMessageRow(status = 4)
        val row = rowOf(id)

        val result = channels.sendMms(row, subId = 2)

        assertEquals(SendOutcome.SENT, result.outcome)
        assertEquals(0x80, result.rawStatus) // RESPONSE_STATUS_OK 随结局回传(raw_status)
        assertEquals(1, gateway.sentStatusCalls.size)
        val (uri, status, messageId) = gateway.sentStatusCalls[0]
        assertEquals(result.telephonyUri, uri)
        assertEquals(PduHeaders.RESPONSE_STATUS_OK.toLong(), status.toLong())
        assertEquals("MID", messageId)
    }

    @Test
    fun sendConfTransientMapsToAutoRetry() = runTest {
        val (id, _) = insertMessageRow(status = 4)
        val row = rowOf(id)
        transport.script(
            MmsResult(MmsErrorKind.NONE, pduBytes = sendConfBytes(PduHeaders.RESPONSE_STATUS_ERROR_TRANSIENT_FAILURE)),
        )

        val result = channels.sendMms(row, subId = 2)

        // respStatus ∈ [TRANSIENT, PERMANENT) → AUTO_RETRY → FAILED_RETRY(updateSentMmsMessageStatus :1819-1825)
        assertEquals(SendOutcome.FAILED_RETRY, result.outcome)
        assertEquals(PduHeaders.RESPONSE_STATUS_ERROR_TRANSIENT_FAILURE, result.rawStatus)
    }

    @Test
    fun transportFailuresMapByErrorKind() = runTest {
        val (id1, _) = insertMessageRow(status = 4)
        transport.script(MmsResult(MmsErrorKind.AUTO_RETRY, httpStatus = 503))
        val r1 = channels.sendMms(rowOf(id1), subId = 2)
        assertEquals(SendOutcome.FAILED_RETRY, r1.outcome) // AUTO_RETRY → FAILED_RETRY
        assertEquals(503, r1.rawStatus)

        val (id2, _) = insertMessageRow(status = 4)
        transport.script(MmsResult(MmsErrorKind.NO_RETRY)) // HTTP 404 档
        val r2 = channels.sendMms(rowOf(id2), subId = 2)
        assertEquals(SendOutcome.FAILED_PERMANENT, r2.outcome) // NO_RETRY → FAILED_PERMANENT
    }

    @Test
    fun sendWithoutRecipientsFailsPermanentlyWithoutTransportCall() = runTest {
        // 无收件人:conversation 无参与者 → prepareSendReq require 抛 → FAILED_PERMANENT
        val writable = db.openHelper.writableDatabase
        val conversationId = writable.insert(
            "conversations", 0, ContentValues().apply { put("sort_timestamp", 1_000L) },
        )
        if (selfId == 0L) {
            selfId = writable.insert(
                "participants", 0, ContentValues().apply {
                    put("sub_id", 2)
                    put("sim_slot_id", -1)
                    put("normalized_destination", "+15550001")
                    put("send_destination", "+15550001")
                },
            )
        }
        val messageId = writable.insert(
            "messages", 0, ContentValues().apply {
                put("conversation_id", conversationId)
                put("self_id", selfId)
                put("received_timestamp", 1_000L)
                put("message_protocol", 1)
                put("message_status", 4)
            },
        )
        val row = QueueMessageRow(
            id = messageId, conversationId = conversationId, smsMessageUri = null,
            receivedTimestamp = 1_000L, retryStartTimestamp = 1_000L, status = 4, protocol = 1,
        )

        val result = channels.sendMms(row, subId = 2)

        assertEquals(SendOutcome.FAILED_PERMANENT, result.outcome)
        assertTrue(transport.sends.isEmpty())
        assertTrue(bridge.calls.isEmpty())
        assertNull(result.telephonyUri)
    }

    // ------------------------------------------------------------------
    // 下载通道
    // ------------------------------------------------------------------

    private fun downloadRowOf(messageId: Long, conversationId: Long, status: Int): QueueDownloadRow {
        val writable = db.openHelper.writableDatabase
        writable.execSQL("UPDATE messages SET message_status = $status WHERE _id = $messageId")
        val readable = db.openHelper.readableDatabase
        return readable.query(
            "SELECT conversation_id, sms_message_uri, sender_id, mms_content_location, " +
                "mms_transaction_id, mms_expiry, retry_start_timestamp " +
                "FROM messages WHERE _id = ?",
            arrayOf(messageId.toString()),
        ).use { c ->
            c.moveToFirst()
            QueueDownloadRow(
                id = messageId,
                subId = 2,
                conversationId = c.getLong(0),
                notificationUri = c.getString(1),
                participantId = c.getString(2),
                subPhoneNumber = "+15550001",
                contentLocation = c.getString(3),
                transactionId = c.getString(4),
                expiry = c.getLong(5),
                retryStartTimestamp = c.getLong(6),
                status = status,
            )
        }
    }

    @Test
    fun downloadSuccessAutoSendsRetrievedNotifyRespPersistsAndFinalizes() = runTest {
        val (id, _) = insertMessageRow(status = 104) // RETRYING_AUTO_DOWNLOAD
        val row = downloadRowOf(id, 0, 104)

        val result = channels.downloadMms(row, subId = 2)

        assertEquals(MmsErrorKind.NONE, result.errorKind)
        assertEquals(0x80, result.rawStatus) // RETRIEVE_STATUS_OK
        // transport 恰一次,contentLocation 来自行
        assertEquals(1, transport.downloads.size)
        assertEquals("http://mmsc.example/msg", transport.downloads[0].contentLocation)
        // auto → NotifyResp(STATUS_RETRIEVED);locationUrl 按 notifyWapMMSC(默认 true → 带)
        assertEquals(1, transport.sends.size)
        val notifyResp = android.support.v7.mms.pdu.PduParser(transport.sends[0].pdu, true).parse()
        assertTrue(notifyResp is android.support.v7.mms.pdu.NotifyRespInd)
        assertEquals(PduHeaders.STATUS_RETRIEVED.toLong(),
            (notifyResp as android.support.v7.mms.pdu.NotifyRespInd).status.toLong())
        assertEquals("T2", String(notifyResp.transactionId!!))
        // 通知行 RETRIEVE_STATUS 回写(:1669-1672)+ persist 到 Inbox + DATE/TID/EXPIRY 回写
        assertEquals(1, gateway.retrieveStatusCalls.size)
        assertEquals(PduHeaders.RETRIEVE_STATUS_OK.toLong(), gateway.retrieveStatusCalls[0].second.toLong())
        assertEquals(1, bridge.calls.size)
        assertEquals(PduHeaders.MESSAGE_TYPE_RETRIEVE_CONF, bridge.calls[0].pduType)
        assertEquals(Mms.Inbox.CONTENT_URI, bridge.calls[0].uri)
        assertEquals(1, gateway.receivedMetaCalls.size)
        assertEquals("T2", gateway.receivedMetaCalls[0][2])
        // legacy finalize 恰一次(成功)
        assertEquals(1, legacy.finalized.size)
        assertTrue(legacy.finalized[0].autoDownload)
    }

    @Test
    fun downloadSuccessManualSendsAcknowledgeInsteadOfNotifyResp() = runTest {
        val (id, _) = insertMessageRow(status = 102) // RETRYING_MANUAL_DOWNLOAD
        val row = downloadRowOf(id, 0, 102)

        val result = channels.downloadMms(row, subId = 2)

        assertEquals(MmsErrorKind.NONE, result.errorKind)
        // manual → AckInd(旧 :1683-1686);AckInd 不带 locationUrl(notifyWapMMSC 默认决定,
        // HttpMms 轨同参)
        assertEquals(1, transport.sends.size)
        val ack = android.support.v7.mms.pdu.PduParser(transport.sends[0].pdu, true).parse()
        assertTrue(ack is android.support.v7.mms.pdu.AcknowledgeInd)
        assertFalse(legacy.finalized[0].autoDownload)
    }

    @Test
    fun downloadTransportFailureMapsByErrorKind() = runTest {
        val (id, _) = insertMessageRow(status = 104)
        val row = downloadRowOf(id, 0, 104)
        transport.script(MmsResult(MmsErrorKind.AUTO_RETRY, httpStatus = 502))

        val result = channels.downloadMms(row, subId = 2)

        assertEquals(MmsErrorKind.AUTO_RETRY, result.errorKind)
        assertEquals(502, result.rawStatus)
        assertTrue(legacy.finalized.isEmpty())
        assertTrue(transport.sends.isEmpty()) // 失败不发 NotifyResp/Ack

        // 空地址 → NO_RETRY 短路(旧 :1606-1610)
        val (id2, _) = insertMessageRow(status = 104, contentLocation = "")
        val r2 = channels.downloadMms(downloadRowOf(id2, 0, 104), subId = 2)
        assertEquals(MmsErrorKind.NO_RETRY, r2.errorKind)
        assertEquals(1, transport.downloads.size) // 空地址短路不经 transport(旧 :1606-1610)
    }

    @Test
    fun downloadInvalidRetrieveConfMapsToManualRetry() = runTest {
        val (id, _) = insertMessageRow(status = 104)
        val row = downloadRowOf(id, 0, 104)
        transport.script(MmsResult(MmsErrorKind.NONE, pduBytes = ByteArray(0)))

        val result = channels.downloadMms(row, subId = 2)

        // 无效 PDU → MANUAL_RETRY(旧 ProcessDownloadedMmsAction :296-299)
        assertEquals(MmsErrorKind.MANUAL_RETRY, result.errorKind)
        assertTrue(legacy.finalized.isEmpty())
    }

    private fun smsMessageUriOf(messageId: Long): String? {
        val readable = db.openHelper.readableDatabase
        return readable.query(
            "SELECT sms_message_uri FROM messages WHERE _id = ?", arrayOf(messageId.toString()),
        ).use { c -> if (c.moveToFirst()) c.getString(0) else null }
    }

    /** SyncAccess 打桩(S12 起下载成功段直连 SyncAccess;无 Hilt 图环境必须 override)。 */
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
}
