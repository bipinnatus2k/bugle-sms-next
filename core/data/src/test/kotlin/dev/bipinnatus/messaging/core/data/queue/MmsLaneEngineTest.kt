package dev.bipinnatus.messaging.core.data.queue

import android.content.ContentValues
import android.content.Context
import dev.bipinnatus.messaging.core.data.BugleDatabase
import dev.bipinnatus.messaging.core.data.FakeTelephonyGateway
import dev.bipinnatus.messaging.core.data.dao.QueueDao
import dev.bipinnatus.messaging.core.data.dao.QueueDownloadRow
import dev.bipinnatus.messaging.core.data.dao.QueueMessageRow
import dev.bipinnatus.messaging.core.data.mms.FinalizedMmsRecord
import dev.bipinnatus.messaging.core.data.mms.LegacyMmsOperations
import dev.bipinnatus.messaging.core.data.mms.MmsDownloadFailureParams
import dev.bipinnatus.messaging.core.data.mms.MmsDownloadFinalizeParams
import dev.bipinnatus.messaging.core.data.mms.MmsDownloadResult
import dev.bipinnatus.messaging.core.data.mms.MmsEngineChannels
import dev.bipinnatus.messaging.core.data.mms.MmsFailureUi
import dev.bipinnatus.messaging.core.data.mms.MmsPlaceholderOutcome
import dev.bipinnatus.messaging.core.data.mms.MmsPlaceholderRow
import dev.bipinnatus.messaging.core.data.mms.MmsPlaceholderWriter
import dev.bipinnatus.messaging.core.data.mms.MmsSendResult
import dev.bipinnatus.messaging.core.data.mms.MmsTelephonyGateway
import dev.bipinnatus.messaging.core.data.mms.PreparedImagePart
import dev.bipinnatus.messaging.core.data.sync.SyncConversationOrchestrator
import dev.bipinnatus.messaging.core.domain.EngineClock
import dev.bipinnatus.messaging.core.domain.FgsWindow
import dev.bipinnatus.messaging.core.domain.MmsErrorKind
import dev.bipinnatus.messaging.core.domain.MmsTransport
import dev.bipinnatus.messaging.core.domain.QueueEngineConfig
import dev.bipinnatus.messaging.core.domain.QueueEngineLimits
import dev.bipinnatus.messaging.core.domain.QueueNotifier
import dev.bipinnatus.messaging.core.domain.QueueRetryCounter
import dev.bipinnatus.messaging.core.domain.QueueTrigger
import dev.bipinnatus.messaging.core.domain.SendOutcome
import dev.bipinnatus.messaging.core.domain.SmsSendRequest
import dev.bipinnatus.messaging.core.domain.SmsTransport
import dev.bipinnatus.messaging.core.domain.SubscriptionCatalog
import dev.bipinnatus.messaging.core.domain.TelephonySmsGateway
import dev.bipinnatus.messaging.core.mmsprotocol.config.MmsConfigStore
import dev.bipinnatus.messaging.core.mmsprotocol.pdu.PduFacade
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.plus
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Z2:引擎 MMS 双车道的引擎级测试(协议守卫解封后的发送派发 + 独立下载车道 + heal 解冻)。
 * 真实 Room(逐测试独立文件);[MmsEngineChannels] 以记录型子类替换协议段(fake 协议、
 * 真状态机),裁决面(窗口/重试/退避/终态/自愈)锚定旧 DownloadMmsAction /
 * ProcessDownloadedMmsAction / ProcessSentMessageAction 的语义。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MmsLaneEngineTest {

    private class FakeClock(var now: Long = 100_000L) : EngineClock {
        override fun nowMillis(): Long = now
    }

    private class FakeTrigger : QueueTrigger {
        val nowPokes = CopyOnWriteArrayList<Int>()
        val delayedPokes = CopyOnWriteArrayList<Pair<Long, Int>>()
        val mmsNowPokes = CopyOnWriteArrayList<Int>()
        val mmsDelayedPokes = CopyOnWriteArrayList<Pair<Long, Int>>()
        override fun pokeNow(subId: Int) {
            nowPokes.add(subId)
        }

        override fun pokeAfter(delayMillis: Long, subId: Int) {
            delayedPokes.add(delayMillis to subId)
        }

        override fun pokeMmsNow(subId: Int) {
            mmsNowPokes.add(subId)
        }

        override fun pokeMmsAfter(delayMillis: Long, subId: Int) {
            mmsDelayedPokes.add(delayMillis to subId)
        }
    }

    private class FakeRetryCounter : QueueRetryCounter {
        val counts = ConcurrentHashMap<Int, Int>()
        override suspend fun get(subId: Int): Int = counts[subId] ?: 0
        override suspend fun increment(subId: Int): Int = counts.merge(subId, 1, Int::plus) ?: 1
        override suspend fun reset(subId: Int) {
            counts[subId] = 0
        }
    }

    private class FakeSmsGateway : TelephonySmsGateway {
        override suspend fun updateSmsSendingStatus(
            smsMessageUri: String,
            state: dev.bipinnatus.messaging.core.domain.MessageState,
            dateSentMillis: Long,
        ): Boolean = true // 记录面不承担断言(SMS 车道仅作账本交互的驱动),成功回写
        override suspend fun insertInbox(message: TelephonySmsGateway.IncomingSms): String? =
            throw UnsupportedOperationException()
        override suspend fun insertSentMessage(message: TelephonySmsGateway.SentSmsInsert): String? =
            throw UnsupportedOperationException()
        override suspend fun updateSmsDeliveryStatus(
            smsMessageUri: String?,
            telephonyStatus: Int,
            dateSentMillis: Long,
        ) = throw UnsupportedOperationException()
        override suspend fun markThreadRead(threadId: Long, beforeTimestampMillis: Long): Int =
            throw UnsupportedOperationException()

        override suspend fun deleteTelephonyThread(threadId: Long, cutoffTimestampMillis: Long): Int =
            throw UnsupportedOperationException()
        override suspend fun querySmsInWindow(
            fromMillis: Long,
            toMillis: Long,
        ): List<TelephonySmsGateway.TelephonySmsRecord> = throw UnsupportedOperationException()
        override suspend fun countSmsInWindow(fromMillis: Long, toMillis: Long): Int =
            throw UnsupportedOperationException()

        // ---- C2 MMS 读面(车道测试不触达)----
        override suspend fun queryMmsInWindow(
            fromMillis: Long,
            toMillis: Long,
        ): List<TelephonySmsGateway.MmsRecord> = throw UnsupportedOperationException()
        override suspend fun countMmsInWindow(fromMillis: Long, toMillis: Long): Int =
            throw UnsupportedOperationException()
        override suspend fun queryMmsParts(
            messageIds: List<Long>,
        ): List<TelephonySmsGateway.MmsPartRecord> = throw UnsupportedOperationException()
        override suspend fun queryMmsSenderAddress(mmsId: Long): String? =
            throw UnsupportedOperationException()
        override suspend fun getRecipientsByThread(threadId: Long): List<String> =
            throw UnsupportedOperationException()

        override suspend fun getOrCreateThreadId(recipient: String): Long =
            throw UnsupportedOperationException()

        // S9/T3.1 多收件人形态(fake 面不产群发线程语义)。
        override suspend fun getOrCreateThreadId(recipients: List<String>): Long = -1L

        // S9/T3.2 telephony 删行(fake 面无行可删)。
        override suspend fun deleteTelephonyMessage(uri: String): Int = 0
    }

    private object NoopSmsTransport : SmsTransport {
        override suspend fun send(request: SmsSendRequest): SendOutcome =
            throw UnsupportedOperationException("SMS path not under test")
    }

    /** 记录型 SMS 传输器(车道账本分账测试用:SMS 成功结局的驱动)。 */
    private class RecordingSmsTransport(
        var outcome: SendOutcome = SendOutcome.SENT,
    ) : SmsTransport {
        val requests = CopyOnWriteArrayList<SmsSendRequest>()
        override suspend fun send(request: SmsSendRequest): SendOutcome {
            requests.add(request)
            return outcome
        }
    }

    /** 记录型通知(事件流 "show:<depth>" / "clear";常驻通知与下载车道联动测试用)。 */
    private class RecordingNotifier : QueueNotifier {
        val events = CopyOnWriteArrayList<String>()
        override suspend fun showQueueActive(depth: Int) {
            events.add("show:$depth")
        }

        override suspend fun clear() {
            events.add("clear")
        }
    }

    private object PassthroughFgsWindow : FgsWindow {
        override suspend fun <T> inSendWindow(subId: Int, block: suspend () -> T): T = block()
    }

    private object NoopNotifier : QueueNotifier {
        override suspend fun showQueueActive(depth: Int) = Unit
        override suspend fun clear() = Unit
    }

    /** 记录型 telephony mms 网关。 */
    private class FakeMmsGateway : MmsTelephonyGateway {
        val clearStatus = CopyOnWriteArrayList<String?>()
        val sendingStatus = CopyOnWriteArrayList<Triple<String, Int, Long>>()
        val deletes = CopyOnWriteArrayList<String>()

        override fun clearMmsStatus(uri: String?) {
            clearStatus.add(uri)
        }

        override fun updateMmsSendingStatus(uri: String, box: Int, timestampMillis: Long): Boolean {
            sendingStatus.add(Triple(uri, box, timestampMillis))
            return true
        }

        override fun updateSentMmsStatus(uri: String, responseStatus: Int, messageIdIso: String?) = Unit
        override fun updateRetrieveStatus(notificationUri: String, retrieveStatus: Int) = Unit
        override fun updateReceivedMmsMeta(
            uri: String,
            dateSeconds: Long,
            transactionId: String?,
            expirySeconds: Long,
        ) = Unit
        override fun markSentRowReadSeen(uri: String) = Unit
        override fun delete(uri: String?) {
            uri?.let { deletes.add(it) }
        }

        override fun queryDupNotificationCount(transactionId: String?, nowSeconds: Long): Int = 0
    }

    /** 记录型 legacy 缝(finalize 可脚本化:真写 100 模拟 updateMessageInTransaction)。 */
    private open class FakeLegacy(val db: BugleDatabase?) : LegacyMmsOperations {
        val finalized = CopyOnWriteArrayList<MmsDownloadFinalizeParams>()
        val failures = CopyOnWriteArrayList<MmsDownloadFailureParams>()
        var finalizeWritesBugleStatus: Int? = 100

        override fun selfCanonicalNumber(subId: Int): String? = "+15550001"
        override fun prepareImagePart(
            subId: Int,
            uri: android.net.Uri,
            contentType: String,
            width: Int,
            height: Int,
            widthLimit: Int,
            heightLimit: Int,
            maxPartSize: Int,
        ): PreparedImagePart? = throw UnsupportedOperationException()
        override fun loadMmsRecord(notificationUri: String): FinalizedMmsRecord =
            throw UnsupportedOperationException()
        override fun allowMmsAutoRetrieve(subId: Int): Boolean = false
        override fun onPlaceholderManualSettled(outcome: MmsPlaceholderOutcome) = Unit

        override fun finalizeDownloadedMms(params: MmsDownloadFinalizeParams): Boolean {
            finalized.add(params)
            finalizeWritesBugleStatus?.let { status ->
                db?.openHelper?.writableDatabase?.execSQL(
                    "UPDATE messages SET message_status = $status WHERE _id = ${params.messageId}",
                )
            }
            return true
        }

        override fun onDownloadSettledFailureUi(params: MmsDownloadFailureParams, ui: MmsFailureUi) {
            failures.add(params)
        }
    }

    /** 协议段记录型通道(fake 协议、真状态机;裁决面是本测试的被测物)。 */
    private class FakeChannels(
        context: Context,
        dao: QueueDao,
        gateway: FakeMmsGateway,
        legacy: FakeLegacy,
        writer: MmsPlaceholderWriter,
    ) : MmsEngineChannels(
        context = context,
        pduFacade = PduFacade(context),
        transport = object : MmsTransport {
            override suspend fun send(subId: Int, pdu: ByteArray, locationUrl: String?) =
                throw UnsupportedOperationException()
            override suspend fun download(subId: Int, contentLocation: String) =
                throw UnsupportedOperationException()
        },
        config = MmsConfigStore(context),
        mmsGateway = gateway,
        legacy = legacy,
        placeholderWriter = writer,
        dao = dao,
    ) {
        val sentRows = CopyOnWriteArrayList<Long>()
        val downloadedRows = CopyOnWriteArrayList<Long>()
        val deferredCalls = CopyOnWriteArrayList<Pair<Int, String?>>()
        var nextSendOutcome: (QueueMessageRow) -> MmsSendResult = {
            MmsSendResult(SendOutcome.SENT, "content://mms/sent-fake", 0x80)
        }
        var nextDownloadOutcome: (QueueDownloadRow) -> MmsDownloadResult = {
            MmsDownloadResult(MmsErrorKind.NONE, 0x80)
        }

        // S12:结算面在 lane 测试中记录即止——引擎的 BackgroundWork 作用域异步跑真 DB 腿
        // 会与 tearDown 的 db.close() 竞态(真 writer 腿由 MmsPlaceholderWriterTest/
        // MmsEngineChannelsTest 在同步上下文裁判)。
        override suspend fun onDownloadSettledFailure(params: MmsDownloadFailureParams) {
            legacy.onDownloadSettledFailureUi(params, MmsFailureUi(null))
        }

        override suspend fun sendMms(row: QueueMessageRow, subId: Int): MmsSendResult {
            sentRows.add(row.id)
            return nextSendOutcome(row)
        }

        override suspend fun downloadMms(row: QueueDownloadRow, subId: Int): MmsDownloadResult {
            downloadedRows.add(row.id)
            val result = nextDownloadOutcome(row)
            if (result.errorKind == MmsErrorKind.NONE) {
                // 真通道的成功路径会经 legacy finalize 落 100(旧 processResult 的
                // updateMessageInTransaction);fake 模拟同一交接,供状态断言。
                legacy.finalizeDownloadedMms(
                    MmsDownloadFinalizeParams(
                        messageId = row.id.toString(),
                        finalMmsUri = "content://mms/final",
                        notificationUri = row.notificationUri ?: "",
                        notificationConversationId = row.conversationId?.toString(),
                        notificationParticipantId = row.participantId,
                        subId = subId,
                        autoDownload = row.autoDownload,
                        retrieveStatus = result.rawStatus,
                        requestStatus = 0,
                    ),
                )
            }
            return result
        }

        override suspend fun sendDeferredNotifyResp(
            subId: Int,
            transactionId: String?,
            contentLocation: String?,
        ) {
            deferredCalls.add(subId to transactionId)
        }
    }

    // ------------------------------------------------------------------
    // fixtures
    // ------------------------------------------------------------------

    private lateinit var context: Context
    private lateinit var db: BugleDatabase
    private lateinit var clock: FakeClock
    private lateinit var trigger: FakeTrigger
    private lateinit var mmsGateway: FakeMmsGateway
    private lateinit var legacy: FakeLegacy
    private lateinit var channels: FakeChannels
    private var selfId: Long = 0

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication() as Context
        db = BugleDatabase.create(context, "z2-lane-test-${System.nanoTime()}")
        clock = FakeClock()
        trigger = FakeTrigger()
        mmsGateway = FakeMmsGateway()
        legacy = FakeLegacy(db)
        channels = FakeChannels(
            context,
            db.queueDao(),
            mmsGateway,
            legacy,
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
            ),
        )
    }

    @After
    fun tearDown() {
        // 先等引擎后台协程退出再关库:否则在途 Room 事务会在库关闭后抛
        // "connection is closed",作为未捕获异常落到下一个 runTest(CI 实测)。
        runCatching {
            runBlocking { withTimeout(2_000L) { backgroundJob?.cancelAndJoin() } }
        }
        db.close()
    }

    private var backgroundJob: Job? = null

    private fun newEngine(
        testScope: TestScope,
        config: QueueEngineConfig = QueueEngineConfig(),
        retryCounter: QueueRetryCounter = FakeRetryCounter(),
        mmsRetryCounter: QueueRetryCounter? = null,
        transport: SmsTransport = NoopSmsTransport,
        notifier: QueueNotifier = NoopNotifier,
    ): SendQueueEngine {
        backgroundJob = testScope.backgroundScope.coroutineContext[Job]
        return SendQueueEngine(
            database = db,
            gateway = FakeSmsGateway(),
            transport = transport,
            fgsWindow = PassthroughFgsWindow,
            notifier = notifier,
            clock = clock,
            subscriptions = SubscriptionCatalog { setOf(SEED_SUB_ID) },
            retryCounter = retryCounter,
            mmsRetryCounter = mmsRetryCounter,
            trigger = trigger,
            config = config,
            mms = channels,
            scope = testScope.backgroundScope + UnconfinedTestDispatcher(testScope.testScheduler),
        )
    }

    private fun seed(
        status: Int,
        retryStart: Long = 90_000L,
        contentLocation: String = "http://mmsc.example/msg",
        protocol: Int = 1,
    ): Long {
        val writable = db.openHelper.writableDatabase
        if (selfId == 0L) {
            selfId = writable.insert(
                "participants", 0, ContentValues().apply {
                    put("sub_id", SEED_SUB_ID)
                    put("sim_slot_id", -1)
                    put("normalized_destination", "+15550001")
                    put("send_destination", "+15550001")
                },
            )
        }
        val conversationId = writable.insert(
            "conversations", 0, ContentValues().apply { put("sort_timestamp", 1_000L) },
        )
        return writable.insert(
            "messages", 0, ContentValues().apply {
                put("conversation_id", conversationId)
                put("self_id", selfId)
                put("sent_timestamp", 1_000L)
                put("received_timestamp", 1_000L)
                put("message_protocol", protocol)
                put("message_status", status)
                put("seen", 1)
                put("read", 0)
                put("sms_message_uri", "content://mms/notif/7")
                put("mms_transaction_id", "T2")
                put("mms_content_location", contentLocation)
                put("mms_expiry", 1_900_000_000_000L)
                put("retry_start_timestamp", retryStart)
            },
        )
    }

    private fun rowStatus(messageId: Long): Int = db.openHelper.readableDatabase.query(
        "SELECT message_status FROM messages WHERE _id = ?", arrayOf(messageId.toString()),
    ).use { c -> if (c.moveToFirst()) c.getInt(0) else -1 }

    private suspend fun awaitStatus(messageId: Long, expected: Int) {
        val deadline = System.currentTimeMillis() + 10_000
        while (rowStatus(messageId) != expected) {
            assertTrue("row $messageId never reached $expected", System.currentTimeMillis() < deadline)
            delay(1)
        }
    }

    /**
     * 条件等待(墙钟):行状态落库可见可以早于引擎协程从 Room 挂起恢复收尾(扳机记录
     * /legacy 交接在同协程的后继语句),断言前须等引擎协程走完该轮收尾。
     */
    private suspend fun awaitUntil(what: String, condition: suspend () -> Boolean) {
        val deadline = System.currentTimeMillis() + 10_000
        while (!condition()) {
            assertTrue("$what: condition not met in time", System.currentTimeMillis() < deadline)
            delay(1)
        }
    }

    // ------------------------------------------------------------------
    // 发送车道
    // ------------------------------------------------------------------

    @Test
    fun mmsRowDispatchedToMmsLaneAndCompletesWithTelephonyBoxWrites() = runTest {
        val id = seed(status = 4)
        val engine = newEngine(this)

        engine.enqueue(id)
        awaitStatus(id, 1) // OUTGOING_COMPLETE

        assertEquals(listOf(id), channels.sentRows)
        // telephony-first(MESSAGE_BOX_SENT)+ 成功终态(MESSAGE_BOX_SENT)两次回写
        awaitUntil("telephony box writes", { mmsGateway.sendingStatus.size == 2 })
        assertEquals(android.provider.Telephony.Mms.MESSAGE_BOX_SENT, mmsGateway.sendingStatus[0].second)
        assertEquals(android.provider.Telephony.Mms.MESSAGE_BOX_SENT, mmsGateway.sendingStatus[1].second)
    }

    @Test
    fun mmsTemporaryFailureWithinWindowAwaitsRetryWithBackoffPoke() = runTest {
        val id = seed(status = 4)
        channels.nextSendOutcome = {
            MmsSendResult(SendOutcome.FAILED_RETRY, "content://mms/sent-fake", 503)
        }
        val engine = newEngine(this)

        engine.enqueue(id)
        awaitStatus(id, 7) // OUTGOING_AWAITING_RETRY

        // 退避扳机走发送车道(非网络约束;下载车道才带 NETWORK_CONNECTED)
        awaitUntil("send backoff poke", { trigger.delayedPokes.size == 1 })
        assertTrue(trigger.mmsDelayedPokes.isEmpty())
        // raw_status 随 AWAITING_RETRY 落列(旧 setRawTelephonyStatus,ProcessSentMessageAction :245-246)
        assertEquals(
            503,
            db.openHelper.readableDatabase.query(
                "SELECT raw_status FROM messages WHERE _id = ?", arrayOf(id.toString()),
            ).use { c -> if (c.moveToFirst()) c.getInt(0) else -1 },
        )
    }

    // ------------------------------------------------------------------
    // 下载车道
    // ------------------------------------------------------------------

    @Test
    fun downloadLaneHappyPathCompletesViaLegacyFinalize() = runTest {
        val id = seed(status = 104) // RETRYING_AUTO_DOWNLOAD
        val engine = newEngine(this)

        engine.enqueueDownload(id)
        awaitStatus(id, 100) // INCOMING_COMPLETE(由 legacy finalize 写)

        awaitUntil("lane dispatch", { channels.downloadedRows.size == 1 })
        assertEquals(listOf(id), channels.downloadedRows)
        // 分派前 clearMmsStatus(旧 updateMessageStatus :312-315)
        awaitUntil("clearMmsStatus", { mmsGateway.clearStatus.isNotEmpty() })
        assertEquals(listOf("content://mms/notif/7"), mmsGateway.clearStatus)
        awaitUntil("legacy finalize", { legacy.finalized.size == 1 })
        assertTrue(legacy.finalized[0].autoDownload)
    }

    @Test
    fun downloadAutoRetriableFailureRestoresRowAndPokesNetworkConstrained() = runTest {
        val id = seed(status = 104)
        channels.nextDownloadOutcome = { MmsDownloadResult(MmsErrorKind.AUTO_RETRY, 502) }
        val engine = newEngine(this)

        engine.enqueueDownload(id)
        awaitUntil("lane dispatch", { channels.downloadedRows.size == 1 })
        awaitStatus(id, 104) // 回 statusIfFailed(getFailureStatus:105 → 104)

        // 下载重试的退避扳机带网络约束(pokeMmsAfter)
        awaitUntil("mms backoff poke", { trigger.mmsDelayedPokes.size == 1 })
        assertTrue(trigger.delayedPokes.isEmpty())
        // 每次失败结算的 toast/刷新交接(旧 processBackgroundResponse 逐次)
        awaitUntil("legacy failure record", { legacy.failures.size == 1 })
        assertTrue(legacy.failures[0].autoDownload)
        assertEquals(104, legacy.failures[0].bugleStatus)
    }

    @Test
    fun downloadManualRetryFailureTerminalsTo106AndSendsDeferredResp() = runTest {
        val id = seed(status = 104)
        channels.nextDownloadOutcome = { MmsDownloadResult(MmsErrorKind.MANUAL_RETRY) }
        val engine = newEngine(this)

        engine.enqueueDownload(id)
        awaitStatus(id, 106) // DOWNLOAD_FAILED

        // auto + 106 → DEFERRED NotifyResp(旧 processBackgroundResponse :344-352)
        awaitUntil("deferred resp", { channels.deferredCalls.size == 1 })
        assertEquals("T2", channels.deferredCalls[0].second)
        awaitUntil("legacy failure record", { legacy.failures.size == 1 })
        assertEquals(106, legacy.failures[0].bugleStatus)
    }

    @Test
    fun downloadNoRetryFailureTerminalsTo107WithoutDeferredResp() = runTest {
        val id = seed(status = 104)
        channels.nextDownloadOutcome = { MmsDownloadResult(MmsErrorKind.NO_RETRY) }
        val engine = newEngine(this)

        engine.enqueueDownload(id)
        awaitStatus(id, 107) // EXPIRED_OR_NOT_AVAILABLE

        assertTrue(channels.deferredCalls.isEmpty()) // 107 不发 DEFERRED(旧 :520-522 无响应分支)
    }

    @Test
    fun downloadOutOfWindowFailsImmediatelyWithoutTransportCall() = runTest {
        val id = seed(status = 104, retryStart = 90_000L)
        clock.now = 90_000L + QueueEngineLimits.DOWNLOAD_WINDOW_MS + 1 // 超下载窗
        val engine = newEngine(this)

        engine.enqueueDownload(id)
        awaitStatus(id, 106)

        // 超窗:不调协议段(旧 queueAction :160-176 的两段式第一段)
        assertTrue(channels.downloadedRows.isEmpty())
        awaitUntil("deferred resp", { channels.deferredCalls.size == 1 }) // auto → DEFERRED
    }

    @Test
    fun manualDownloadLaneUsesManualRetryingState() = runTest {
        val id = seed(status = 102) // RETRYING_MANUAL_DOWNLOAD
        channels.nextDownloadOutcome = { MmsDownloadResult(MmsErrorKind.AUTO_RETRY) }
        val engine = newEngine(this)

        engine.enqueueDownload(id)
        awaitUntil("lane dispatch", { channels.downloadedRows.size == 1 })
        awaitStatus(id, 102) // 回退到 102(manual 档)

        awaitUntil("mms backoff poke", { trigger.mmsDelayedPokes.size == 1 })
        awaitUntil("legacy failure record", { legacy.failures.isNotEmpty() })
        assertFalse(legacy.failures[0].autoDownload)
        assertEquals(102, legacy.failures[0].bugleStatus)
    }

    // ------------------------------------------------------------------
    // 队列活跃口径(V 评审修复:下载在途/待重试入集,终态不入)
    // ------------------------------------------------------------------

    @Test
    fun queueDepthAndActiveSubsCoverDownloadLanes_excludingTerminals() = runTest {
        seed(status = 102) // RETRYING_MANUAL_DOWNLOAD(待重试)
        seed(status = 103) // MANUAL_DOWNLOADING(在途)
        seed(status = 104) // RETRYING_AUTO_DOWNLOAD(待重试)
        seed(status = 105) // AUTO_DOWNLOADING(在途)
        seed(status = 106) // DOWNLOAD_FAILED(终态)
        seed(status = 107) // EXPIRED_OR_NOT_AVAILABLE(终态)
        val engine = newEngine(this)

        // 102-105 四行在队;终态 106/107 不计——常驻通知不得在下载退避/在途期撤空
        // (ADR-0002 决定 4 的"队列活跃"定义,V 评审修复:此前只计 4-7)。
        assertEquals(4, engine.observeQueueDepth().first())
        // pendingSubIds 与深度同一状态集(启动统一 drain 的扫描面口径一致)。
        assertEquals(listOf(SEED_SUB_ID), db.queueDao().pendingSubIds())
    }

    @Test
    fun downloadRetryBackoffKeepsQueueNotificationAlive() = runTest {
        val notifier = RecordingNotifier()
        val id = seed(status = 104)
        channels.nextDownloadOutcome = { MmsDownloadResult(MmsErrorKind.AUTO_RETRY, 502) }
        val engine = newEngine(this, notifier = notifier)

        engine.enqueueDownload(id)
        awaitStatus(id, 104) // 下载失败回退到待重试态(退避期)

        // 行回 104(仍属"队列活跃")→ 常驻通知保持显示、不被撤(ADR-0002 决定 4)。
        awaitUntil("notification stays through download backoff", {
            notifier.events.isNotEmpty() && notifier.events.last() == "show:1"
        })
        assertTrue(notifier.events.none { it == "clear" })
    }

    // ------------------------------------------------------------------
    // 车道账本分账(V 评审修复:SMS 成功不清 MMS 退避)
    // ------------------------------------------------------------------

    @Test
    fun mmsBackoffLedgerSurvivesSmsSuccess() = runTest {
        // MMS 行终态失败:账本自增至 1 且终态不清零(只有成功/队列排空才 reset)。
        val mmsId = seed(status = 4)
        channels.nextSendOutcome = {
            MmsSendResult(SendOutcome.FAILED_PERMANENT, "content://mms/sent-fake", 0)
        }
        val smsLedger = FakeRetryCounter()
        val mmsLedger = FakeRetryCounter()
        val smsTransport = RecordingSmsTransport()
        val engine = newEngine(
            this,
            retryCounter = smsLedger,
            mmsRetryCounter = mmsLedger,
            transport = smsTransport,
        )

        engine.enqueue(mmsId)
        awaitStatus(mmsId, 8) // OUTGOING_FAILED(终态,出队,账本保留)
        awaitUntil("mms ledger bumped", { mmsLedger.get(SEED_SUB_ID) == 1 })

        // 随后同订阅 SMS 行成功:SMS 账本自增又清零。共享账本形态(Z2 之前的缺陷)下,
        // 这两次 reset 会把 MMS 的退避档位一并清掉(跨车道互踩)。
        val smsId = seed(status = 4, protocol = 0)
        engine.enqueue(smsId)
        awaitStatus(smsId, 1) // OUTGOING_COMPLETE
        awaitUntil("sms sent with ledger reset", {
            smsTransport.requests.size == 1 && smsLedger.get(SEED_SUB_ID) == 0
        })

        // 分账后:MMS 账本原样保留(SMS 成功 settle 与 drain 收尾 reset 均不触及)。
        assertEquals(1, mmsLedger.get(SEED_SUB_ID))
    }

    @Test
    fun downloadBackoffLedgerSurvivesSmsSuccess() = runTest {
        // 下载失败回退:AUTO_RETRY → MMS 账本 1,退避扳机按 MMS 账本取档(backoff(1) = 5s)。
        val downloadId = seed(status = 104)
        channels.nextDownloadOutcome = { MmsDownloadResult(MmsErrorKind.AUTO_RETRY, 502) }
        val smsLedger = FakeRetryCounter()
        val mmsLedger = FakeRetryCounter()
        val smsTransport = RecordingSmsTransport()
        val engine = newEngine(
            this,
            retryCounter = smsLedger,
            mmsRetryCounter = mmsLedger,
            transport = smsTransport,
        )

        engine.enqueueDownload(downloadId)
        awaitStatus(downloadId, 104)
        awaitUntil("mms backoff poke", { trigger.mmsDelayedPokes.size == 1 })
        assertEquals(1, mmsLedger.get(SEED_SUB_ID))
        assertEquals(listOf(5_000L to SEED_SUB_ID), trigger.mmsDelayedPokes.toList())

        // 随后同订阅 SMS 行成功:SMS 账本清零,下载的退避档位(MMS 账本)不被清。
        val smsId = seed(status = 4, protocol = 0)
        engine.enqueue(smsId)
        awaitStatus(smsId, 1)
        awaitUntil("sms ledger reset", { smsLedger.get(SEED_SUB_ID) == 0 })

        assertEquals(1, mmsLedger.get(SEED_SUB_ID))
    }

    // ------------------------------------------------------------------
    // heal 解冻
    // ------------------------------------------------------------------

    @Test
    fun healUnfreezesStaleDownloadingRowsToDownloadFailed() = runTest {
        val downloading = seed(status = 105) // AUTO_DOWNLOADING 残骸
        val engine = newEngine(this)

        engine.healOnStartup() // QueueEngineConfig 默认(Z2 解冻 healDownloading = true)

        assertEquals(106, rowStatus(downloading))
    }

    private fun assertFalse(value: Boolean) = org.junit.Assert.assertFalse(value)

    private companion object {
        const val SEED_SUB_ID = 2
    }
}
