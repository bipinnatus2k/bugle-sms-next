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
import dev.bipinnatus.messaging.core.data.mms.MmsPlaceholderWriter
import dev.bipinnatus.messaging.core.data.mms.MmsSendResult
import dev.bipinnatus.messaging.core.data.mms.MmsTelephonyGateway
import dev.bipinnatus.messaging.core.data.mms.PreparedImagePart
import dev.bipinnatus.messaging.core.data.sync.SyncConversationOrchestrator
import dev.bipinnatus.messaging.core.domain.DefaultSmsAppGate
import dev.bipinnatus.messaging.core.domain.EngineClock
import dev.bipinnatus.messaging.core.domain.FgsWindow
import dev.bipinnatus.messaging.core.domain.MessageState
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.plus
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

/**
 * S16 Phase 0:共享 QueueEngine 测试夹具(真实 Room;只 fake 系统边界)。
 *
 * 现有 [SendQueueEngineTest] / [MmsLaneEngineTest] 保持不动(Q7-A:新夹具只服务新测试)。
 * 使用方:
 * - `fixture = QueueEngineFixture(context)` in `@Before`; `fixture.close()` in `@After`;
 * - `val engine = fixture.newEngine(this)` inside `runTest`;
 * - seed helpers + `awaitStatus` / `awaitUntil`。
 */
internal class QueueEngineFixture(context: Context) {

    val context: Context = context.applicationContext
    val db: BugleDatabase = BugleDatabase.create(context, "s16-q-${System.nanoTime()}-${SEQ.incrementAndGet()}")
    val clock = FakeQueueClock()
    val gateway = RecordingSmsGateway()
    val smsTransport = RecordingSmsTransport()
    val trigger = RecordingQueueTrigger()
    val notifier = RecordingQueueNotifier()
    val window = RecordingWindowSession()
    val smsLedger = MemoryRetryCounter()
    val mmsLedger = MemoryRetryCounter()

    var subscriptions: Set<Int> = setOf(SUB_ID)
    var mms: FixtureMmsChannels? = null

    private val selfIds = ConcurrentHashMap<Int, Long>()
    private var destinations = 0

    internal val mmsGateway = FixtureMmsGateway()
    internal val legacy = FixtureLegacyMms(db)
    internal val writer = MmsPlaceholderWriter(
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

    init {
        mms = FixtureMmsChannels(
            context = context,
            dao = db.queueDao(),
            gateway = mmsGateway,
            legacy = legacy,
            writer = writer,
        )
    }

    fun newEngine(
        testScope: TestScope,
        transport: SmsTransport = smsTransport,
        gateway: TelephonySmsGateway = this.gateway,
        subscriptions: Set<Int> = this.subscriptions,
        config: QueueEngineConfig = QueueEngineConfig(),
        mms: MmsEngineChannels? = this.mms,
        // MMS 车道账本。默认注入夹具的独立账本；显式传 null = 走生产兼容缺省
        // （SendQueueEngine.mmsLedger 回退共享的 smsLedger，QM-13 的观测面）。
        mmsLedger: QueueRetryCounter? = this.mmsLedger,
        notifier: QueueNotifier = this.notifier,
        emergency: (String) -> Boolean = { false },
        deliveryReports: (Int) -> Boolean = { false },
        defaultSmsAppGate: DefaultSmsAppGate = DefaultSmsAppGate { true },
        sweepDeadReceipts: suspend () -> Unit = {},
        sendFailureNotifier: SendFailureNotifier = SendFailureNotifier { _, _, _ -> },
    ): SendQueueEngine {
        backgroundJob = testScope.backgroundScope.coroutineContext[Job]
        return SendQueueEngine(
            database = db,
            gateway = gateway,
            transport = transport,
            fgsWindow = FgsWindowImpl(window),
            notifier = notifier,
            sendFailureNotifier = sendFailureNotifier,
            clock = clock,
            subscriptions = SubscriptionCatalog { subscriptions },
            retryCounter = smsLedger,
            mmsRetryCounter = mmsLedger,
            // 上行显式传参：null 时 SendQueueEngine 回退共享账本（见构造参数 KDoc）。
            trigger = trigger,
            config = config,
            isEmergencyNumber = emergency,
            sweepDeadReceipts = sweepDeadReceipts,
            defaultSmsAppGate = defaultSmsAppGate,
            deliveryReportsSource = deliveryReports,
            mms = mms,
            scope = testScope.backgroundScope + UnconfinedTestDispatcher(testScope.testScheduler),
        )
    }

    /**
     * 生产判定语义的 MMS 通道:只 fake 协议段(sendMms),updateSendingStatus 记录后
     * 委托 super(与生产 MmsEngineChannels 同一 null-uri 判定),供 E2E-02 区分
     * 「通道被调用」与「telephony 真实回写」。
     */
    fun newPipelineMmsChannels(): PipelineMmsChannels =
        PipelineMmsChannels(context, db.queueDao(), mmsGateway, legacy, writer)

    private var backgroundJob: Job? = null

    /**
     * 先等引擎后台协程退出再关库:否则在途 Room 事务会在库关闭后抛
     * "connection is closed",作为未捕获异常落到下一个 runTest(CI 实测)。
     */
    fun close() {
        runCatching {
            runBlocking { withTimeout(2_000L) { backgroundJob?.cancelAndJoin() } }
        }
        db.close()
    }

    fun selfIdFor(subId: Int = SUB_ID): Long {
        selfIds[subId]?.let { return it }
        val id = db.openHelper.writableDatabase.insert(
            "participants", 0,
            ContentValues().apply {
                put("sub_id", subId)
                put("sim_slot_id", -1)
                put("normalized_destination", "self-$subId")
                put("send_destination", "self-$subId")
            },
        )
        selfIds[subId] = id
        return id
    }

    private fun newConversation(sortTimestamp: Long, serviceCenter: String? = null): Long =
        db.openHelper.writableDatabase.insert(
            "conversations", 0,
            ContentValues().apply {
                put("sort_timestamp", sortTimestamp)
                if (serviceCenter != null) put("sms_service_center", serviceCenter)
            },
        )

    private fun newTarget(recipient: String, subId: Int): Long {
        destinations++
        return db.openHelper.writableDatabase.insert(
            "participants", 0,
            ContentValues().apply {
                put("sub_id", OTHER_SUB_ID)
                put("sim_slot_id", -1)
                put("normalized_destination", "t-$destinations-$recipient")
                put("send_destination", recipient)
            },
        )
    }

    private fun link(conversationId: Long, participantId: Long) {
        db.openHelper.writableDatabase.insert(
            "conversation_participants", 0,
            ContentValues().apply {
                put("conversation_id", conversationId)
                put("participant_id", participantId)
            },
        )
    }

    data class Seeded(
        val conversationId: Long,
        val messageId: Long,
        val smsMessageUri: String?,
    )

    fun seedSms(
        subId: Int = SUB_ID,
        received: Long = 1_000L,
        retryStart: Long? = null,
        status: Int = 4,
        recipient: String = "555-0100",
        text: String = "hello",
        protocol: Int = 0,
        serviceCenter: String? = null,
        uri: String? = "content://sms/${destinations + 1}",
    ): Seeded {
        val conversationId = newConversation(received, serviceCenter)
        val selfId = selfIdFor(subId)
        val targetId = newTarget(recipient, subId)
        link(conversationId, targetId)
        val writable = db.openHelper.writableDatabase
        val messageId = writable.insert(
            "messages", 0,
            ContentValues().apply {
                put("conversation_id", conversationId)
                put("sender_id", targetId)
                put("self_id", selfId)
                put("sent_timestamp", received)
                put("received_timestamp", received)
                put("message_protocol", protocol)
                put("message_status", status)
                put("seen", 1)
                put("read", 1)
                put("sms_message_uri", uri)
                put("retry_start_timestamp", retryStart ?: received)
            },
        )
        if (protocol == 0) {
            writable.insert(
                "parts", 0,
                ContentValues().apply {
                    put("message_id", messageId)
                    put("text", text)
                    put("content_type", "text/plain")
                    put("conversation_id", conversationId)
                },
            )
        }
        return Seeded(conversationId, messageId, uri)
    }

    /**
     * QS-15:同一会话挂多个发送目标的待发 SMS(seedSms 只链一个 target)。首目标沿用
     * [seedSms] 的 sender 语义,其余目标只进 conversation_participants 供紧急号判定。
     */
    fun seedSmsWithRecipients(
        recipients: List<String>,
        subId: Int = SUB_ID,
        received: Long = 1_000L,
        retryStart: Long? = null,
        status: Int = 4,
        text: String = "hello",
    ): Seeded {
        require(recipients.isNotEmpty()) { "recipients must not be empty" }
        val seeded = seedSms(
            subId = subId,
            received = received,
            retryStart = retryStart,
            status = status,
            recipient = recipients.first(),
            text = text,
        )
        recipients.drop(1).forEach { link(seeded.conversationId, newTarget(it, subId)) }
        return seeded
    }

    fun seedMmsSend(
        subId: Int = SUB_ID,
        received: Long = 1_000L,
        retryStart: Long? = null,
        status: Int = 4,
        protocol: Int = 1,
        recipient: String = "555-0100",
        subject: String? = null,
        uri: String? = "content://mms/notif/7",
    ): Seeded {
        val conversationId = newConversation(received)
        val selfId = selfIdFor(subId)
        val targetId = newTarget(recipient, subId)
        link(conversationId, targetId)
        val messageId = db.openHelper.writableDatabase.insert(
            "messages", 0,
            ContentValues().apply {
                put("conversation_id", conversationId)
                put("sender_id", targetId)
                put("self_id", selfId)
                put("sent_timestamp", received)
                put("received_timestamp", received)
                put("message_protocol", protocol)
                put("message_status", status)
                put("seen", 1)
                put("read", 1)
                put("sms_message_uri", uri)
                put("mms_subject", subject)
                put("retry_start_timestamp", retryStart ?: received)
            },
        )
        return Seeded(conversationId, messageId, uri)
    }

    fun seedDownload(
        subId: Int = SUB_ID,
        received: Long = 1_000L,
        retryStart: Long? = null,
        status: Int = 104, // auto pending
        contentLocation: String = "http://mmsc.example/msg",
        notificationUri: String = "content://mms/notif/7",
        transactionId: String = "T2",
        expiry: Long = 1_900_000_000_000L,
    ): Seeded {        val conversationId = newConversation(received)
        val selfId = selfIdFor(subId)
        val senderId = newTarget("555-0199", subId)
        link(conversationId, senderId)
        val messageId = db.openHelper.writableDatabase.insert(
            "messages", 0,
            ContentValues().apply {
                put("conversation_id", conversationId)
                put("sender_id", senderId)
                put("self_id", selfId)
                put("sent_timestamp", received)
                put("received_timestamp", received)
                put("message_protocol", 1)
                put("message_status", status)
                put("seen", 1)
                put("read", 0)
                put("sms_message_uri", notificationUri)
                put("mms_transaction_id", transactionId)
                put("mms_content_location", contentLocation)
                put("mms_expiry", expiry)
                put("retry_start_timestamp", retryStart ?: received)
            },
        )
        return Seeded(conversationId, messageId, notificationUri)
    }

    /**
     * QD-09:无 self 行的下载残骸——行自身 `self_id = NULL`（`peekOldestPendingDownload`
     * 的 `m.self_id = :selfId` 过滤会跳过它）。复用 [seedDownload] 建行并保留 SUB_ID 的
     * self 参与者：否则 `drainDownloads` 在 `findSelfParticipantIdBySubId` 为空时直接
     * return（连 refreshNotification 都不跑），测试没有可等待信号。
     */
    fun seedDownloadWithoutSelf(
        subId: Int = SUB_ID,
        received: Long = 1_000L,
        status: Int = 104,
        notificationUri: String = "content://mms/notif/7",
        transactionId: String = "T2",
    ): Seeded {
        val seeded = seedDownload(
            subId = subId,
            received = received,
            status = status,
            notificationUri = notificationUri,
            transactionId = transactionId,
        )
        db.openHelper.writableDatabase.execSQL(
            "UPDATE messages SET self_id = NULL WHERE _id = ${seeded.messageId}",
        )
        return seeded
    }

    /**
     * 无 self 行的在途残骸（self_id NULL）：`staleSendingRows` 的 LEFT JOIN 给出 subId=null，
     * heal 必须保守转 FAILED。
     */
    fun seedOrphanSending(
        status: Int = 5,
        received: Long = 1_000L,
    ): Long {
        val conversationId = newConversation(received)
        return db.openHelper.writableDatabase.insert(
            "messages", 0,
            ContentValues().apply {
                put("conversation_id", conversationId)
                put("sender_id", null as Long?)
                put("self_id", null as Long?)
                put("sent_timestamp", received)
                put("received_timestamp", received)
                put("message_protocol", 0)
                put("message_status", status)
                put("seen", 1)
                put("read", 1)
                put("sms_message_uri", "content://sms/orphan-$received")
                put("retry_start_timestamp", received)
            },
        )
    }

    fun statusOf(messageId: Long): Int? =
        statusAndSeen(messageId)?.first

    fun retryStartOf(messageId: Long): Long? =
        db.openHelper.writableDatabase
            .query("SELECT retry_start_timestamp FROM messages WHERE _id = $messageId")
            .use { cursor ->
                if (!cursor.moveToFirst()) return null
                cursor.getLong(0)
            }

    fun statusAndSeen(messageId: Long): Pair<Int, Int>? =
        db.openHelper.writableDatabase
            .query("SELECT message_status, seen FROM messages WHERE _id = $messageId")
            .use { cursor ->
                if (!cursor.moveToFirst()) return null
                cursor.getInt(0) to cursor.getInt(1)
            }

    fun rowCount(): Int =
        db.openHelper.writableDatabase.query("SELECT COUNT(*) FROM messages").use { c ->
            c.moveToFirst()
            c.getInt(0)
        }

    fun rawStatusOf(messageId: Long): Int? =
        db.openHelper.writableDatabase
            .query("SELECT raw_status FROM messages WHERE _id = $messageId")
            .use { cursor ->
                if (!cursor.moveToFirst()) null else cursor.getInt(0)
            }

    suspend fun awaitStatus(messageId: Long, expected: Int, timeoutMillis: Long = 10_000L) {
        val deadline = System.currentTimeMillis() + timeoutMillis
        while (true) {
            val current = statusOf(messageId)
            if (current == expected) return
            if (System.currentTimeMillis() > deadline) {
                throw AssertionError(
                    "message $messageId expected $expected but was $current " +
                        "within ${timeoutMillis}ms; rows=${rowCount()} " +
                        "gateway=${gateway.updateCalls} transport=${smsTransport.requests}",
                )
            }
            withContext(Dispatchers.Default) { delay(5) }
        }
    }

    suspend fun awaitUntil(
        what: String,
        timeoutMillis: Long = 10_000L,
        condition: suspend () -> Boolean,
    ) {
        val deadline = System.currentTimeMillis() + timeoutMillis
        while (!condition()) {
            if (System.currentTimeMillis() > deadline) {
                throw AssertionError(
                    "$what not met within ${timeoutMillis}ms; " +
                        "rows=${rowCount()} transport=${smsTransport.requests}",
                )
            }
            // runTest 的 delay 是虚拟时间；Room 查询在真实执行器上，用 Default 的真实
            // 时间片让步，避免虚拟时钟空转。
            withContext(Dispatchers.Default) { delay(5) }
        }
    }

    companion object {
        private val SEQ = java.util.concurrent.atomic.AtomicInteger()
        const val SUB_ID: Int = 1
        const val OTHER_SUB_ID: Int = -2
    }
}

/** 可拨动时钟。 */
internal class FakeQueueClock(var now: Long = 10_000L) : EngineClock {
    override fun nowMillis(): Long = now
}

/** 记录型扳机(发送/下载两车道)。 */
internal class RecordingQueueTrigger : QueueTrigger {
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

/** 内存重试账本。 */
internal class MemoryRetryCounter : QueueRetryCounter {
    private val counts = ConcurrentHashMap<Int, Int>()

    override suspend fun get(subId: Int): Int = counts[subId] ?: 0

    override suspend fun increment(subId: Int): Int = counts.merge(subId, 1, Int::plus) ?: 1

    override suspend fun reset(subId: Int) {
        counts[subId] = 0
    }

    fun preload(subId: Int, value: Int) {
        counts[subId] = value
    }
}

/** 记录型通知。 */
internal class RecordingQueueNotifier : QueueNotifier {
    val events = CopyOnWriteArrayList<String>()

    override suspend fun showQueueActive(depth: Int) {
        events.add("show:$depth")
    }

    override suspend fun clear() {
        events.add("clear")
    }
}

/** 记录型 FGS 窗口会话。 */
internal class RecordingWindowSession : WindowSession {
    val entered = AtomicInteger()
    val exited = AtomicInteger()

    override suspend fun <T> withWindow(subId: Int, block: suspend () -> T): T {
        entered.incrementAndGet()
        try {
            return block()
        } finally {
            exited.incrementAndGet()
        }
    }
}

/** 记录型 SMS 网关(引擎只走 updateSmsSendingStatus;其余面不可达)。 */
internal class RecordingSmsGateway : TelephonySmsGateway {
    val updateCalls = CopyOnWriteArrayList<Pair<String, MessageState>>()
    val statusSnapshotsAtUpdate = CopyOnWriteArrayList<Int?>()
    var failUpdates: Boolean = false
    var probe: (suspend (String) -> Int?)? = null

    override suspend fun updateSmsSendingStatus(
        smsMessageUri: String,
        state: MessageState,
        dateSentMillis: Long,
    ): Boolean {
        statusSnapshotsAtUpdate.add(probe?.invoke(smsMessageUri))
        updateCalls.add(smsMessageUri to state)
        return !failUpdates
    }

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

    override suspend fun getOrCreateThreadId(recipients: List<String>): Long = -1L

    override suspend fun deleteTelephonyMessage(uri: String): Int = 0
}

/** 记录型 SMS 传输器(可脚本化结局、闸门、延迟与并发计数)。 */
internal class RecordingSmsTransport(
    var outcomeFor: (SmsSendRequest) -> SendOutcome = { SendOutcome.SENT },
    var beforeSend: (suspend (SmsSendRequest) -> Unit)? = null,
    var sendDelayMillis: Long = 0L,
) : SmsTransport {
    val requests = CopyOnWriteArrayList<SmsSendRequest>()
    val sendOrder = CopyOnWriteArrayList<Long>()
    private val active = AtomicInteger()
    val maxConcurrent = AtomicInteger()

    override suspend fun send(request: SmsSendRequest): SendOutcome {
        val nowActive = active.incrementAndGet()
        maxConcurrent.updateAndGet { prev -> maxOf(prev, nowActive) }
        try {
            requests.add(request)
            sendOrder.add(request.messageId)
            beforeSend?.invoke(request)
            if (sendDelayMillis > 0) delay(sendDelayMillis)
            return outcomeFor(request)
        } finally {
            active.decrementAndGet()
        }
    }
}

/** 记录型 telephony mms 网关。 */
internal class FixtureMmsGateway : MmsTelephonyGateway {
    val clearStatus = CopyOnWriteArrayList<String?>()
    val sendingStatus = CopyOnWriteArrayList<Triple<String, Int, Long>>()
    val deletes = CopyOnWriteArrayList<String>()
    var updateSendingStatusResult: Boolean = true

    override fun clearMmsStatus(uri: String?) {
        clearStatus.add(uri)
    }

    override fun updateMmsSendingStatus(uri: String, box: Int, timestampMillis: Long): Boolean {
        sendingStatus.add(Triple(uri, box, timestampMillis))
        return updateSendingStatusResult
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

/** 脚本化 legacy 缝(成功下载时把 bugle 行写到 100,模拟 updateMessageInTransaction)。 */
internal class FixtureLegacyMms(private val db: BugleDatabase?) : LegacyMmsOperations {
    val finalized = CopyOnWriteArrayList<MmsDownloadFinalizeParams>()
    val failures = CopyOnWriteArrayList<MmsDownloadFailureParams>()
    var finalizeWritesBugleStatus: Int? = 100

    /** E2E-04:loadMmsRecord 的脚本化返回(null = 行读取失败语义);null 恒默认抛。 */
    var nextMmsRecord: FinalizedMmsRecord? = null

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
        nextMmsRecord ?: throw UnsupportedOperationException(
            "FixtureLegacyMms.loadMmsRecord: script nextMmsRecord first",
        )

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

/** 协议段记录型通道(fake 协议、真状态机)。 */
internal class FixtureMmsChannels(
    context: Context,
    dao: QueueDao,
    gateway: FixtureMmsGateway,
    legacy: FixtureLegacyMms,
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
    val sendingStatusWrites = CopyOnWriteArrayList<Triple<String?, Int?, Long>>()
    var updateSendingStatusResult: Boolean = true
    var beforeSend: (suspend (QueueMessageRow) -> Unit)? = null
    var nextSendOutcome: (QueueMessageRow) -> MmsSendResult = {
        MmsSendResult(SendOutcome.SENT, "content://mms/sent-fake", 0x80)
    }
    var nextDownloadOutcome: (QueueDownloadRow) -> MmsDownloadResult = {
        MmsDownloadResult(MmsErrorKind.NONE, 0x80)
    }

    override fun updateSendingStatus(uri: String?, box: Int?, timestampMillis: Long): Boolean {
        sendingStatusWrites.add(Triple(uri, box, timestampMillis))
        return updateSendingStatusResult
    }

    override suspend fun onDownloadSettledFailure(params: MmsDownloadFailureParams) {
        legacy.onDownloadSettledFailureUi(params, MmsFailureUi(null))
    }

    override suspend fun sendMms(row: QueueMessageRow, subId: Int): MmsSendResult {
        beforeSend?.invoke(row)
        sentRows.add(row.id)
        return nextSendOutcome(row)
    }

    override suspend fun downloadMms(row: QueueDownloadRow, subId: Int): MmsDownloadResult {
        downloadedRows.add(row.id)
        val result = nextDownloadOutcome(row)
        if (result.errorKind == MmsErrorKind.NONE) {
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

/**
 * 生产判定语义的 MMS 通道(只 fake sendMms 协议段):updateSendingStatus 记录后委托
 * super,因此 null-uri 首发与生产 [MmsEngineChannels] 一样返回 false(这条就是 E2E-02
 * 的缺陷门);telephony 真实回写经 [FixtureMmsGateway.sendingStatus] 观测。
 */
internal class PipelineMmsChannels(
    context: Context,
    dao: QueueDao,
    gateway: FixtureMmsGateway,
    legacy: FixtureLegacyMms,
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
    val sendingStatusCalls = CopyOnWriteArrayList<Triple<String?, Int?, Long>>()
    var nextSendOutcome: (QueueMessageRow) -> MmsSendResult = {
        MmsSendResult(SendOutcome.SENT, "content://mms/sent-fake", 0x80)
    }

    override fun updateSendingStatus(uri: String?, box: Int?, timestampMillis: Long): Boolean {
        sendingStatusCalls.add(Triple(uri, box, timestampMillis))
        return super.updateSendingStatus(uri, box, timestampMillis)
    }

    override suspend fun sendMms(row: QueueMessageRow, subId: Int): MmsSendResult {
        sentRows.add(row.id)
        return nextSendOutcome(row)
    }

    override suspend fun downloadMms(row: QueueDownloadRow, subId: Int): MmsDownloadResult =
        throw UnsupportedOperationException("PipelineMmsChannels is send-lane only")

    override suspend fun onDownloadSettledFailure(params: MmsDownloadFailureParams) = Unit

    override suspend fun sendDeferredNotifyResp(
        subId: Int,
        transactionId: String?,
        contentLocation: String?,
    ) = Unit
}
