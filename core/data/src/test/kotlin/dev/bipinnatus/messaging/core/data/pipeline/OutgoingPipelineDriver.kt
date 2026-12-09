package dev.bipinnatus.messaging.core.data.pipeline

import android.content.Context
import dev.bipinnatus.messaging.core.data.FakeTelephonyGateway
import dev.bipinnatus.messaging.core.data.RoomMessageRepository
import dev.bipinnatus.messaging.core.data.mms.MmsEngineChannels
import dev.bipinnatus.messaging.core.data.queue.QueueEngineFixture
import dev.bipinnatus.messaging.core.data.queue.SendFailureNotifier
import dev.bipinnatus.messaging.core.data.queue.SendQueueEngine
import dev.bipinnatus.messaging.core.data.queue.SendReceiptProcessor
import dev.bipinnatus.messaging.core.data.queue.SendSettler
import dev.bipinnatus.messaging.core.data.sync.SyncConversationOrchestrator
import dev.bipinnatus.messaging.core.domain.MessageState
import dev.bipinnatus.messaging.core.domain.MessagingNotifier
import dev.bipinnatus.messaging.core.domain.OutgoingMessage
import dev.bipinnatus.messaging.core.domain.QueueEngineConfig
import dev.bipinnatus.messaging.core.domain.TelephonySmsGateway
import kotlinx.coroutines.test.TestScope
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

/**
 * Phase 4 端到端测试驱动缝(只装配真组件,仅 fake 系统边界)。
 *
 * [RoomMessageRepository] 的 [queuePoke] 只把 subId 记录进 [pokedSubIds]——这是测试观测面:
 * 先让测试断言行仍为 YET_TO_SEND(4) 且仓库回调真的发生,再由 [processPoke] 调
 * `engine.poke(subId)`。`engine.poke` 才是生产 queuePoke
 * (QueueEngineAccess.pokeSendAndDownload 的发送车道)的真实驱动点;直接接引擎会让
 * Unconfined 消费协程在 `sendMessage` 返回前开始排水,行 4 断言变成竞态。
 */
internal class OutgoingPipelineDriver(context: Context) {

    val fixture = QueueEngineFixture(context)

    /** 仓库回调记录的 subId(只记录,不直接 poke;见类 KDoc)。 */
    val pokedSubIds = CopyOnWriteArrayList<Int>()

    val notifier = RecordingMessagingNotifier()

    private val failureNotifier = RecordingSendFailureNotifier()

    private val smsGateway = DriverSmsGateway(fixture)

    /** E2E-06:sync 读面的收件人脚本位(与发链共用同一网关,会话得以在 threadId 上会合)。 */
    val smsGatewayScript: DriverSmsGateway get() = smsGateway

    /** 真编排器:会话创建/发送链与生产同源(只 fake 系统边界的 gateway)。 */
    val ops = SyncConversationOrchestrator(
        database = fixture.db,
        gateway = smsGateway,
        simCountryForSub = { null },
        defaultSmsSubscriptionId = { QueueEngineFixture.SUB_ID },
    )

    val repository = RoomMessageRepository(
        ops = ops,
        dao = fixture.db.conversationDao(),
        notifier = notifier,
        queuePoke = { subId -> pokedSubIds.add(subId) },
    )

    /** 本测试发送链产生的 telephony 插入记录(insertSentMessage 的观测面)。 */
    val sentMessages: CopyOnWriteArrayList<TelephonySmsGateway.SentSmsInsert>
        get() = smsGateway.sentMessages

    private var engine: SendQueueEngine? = null

    /** 必须在 runTest 内调用(引擎 scope 取 TestScope.backgroundScope)。 */
    fun startEngine(
        testScope: TestScope,
        subscriptions: Set<Int> = setOf(QueueEngineFixture.SUB_ID),
        config: QueueEngineConfig = QueueEngineConfig(),
        mms: MmsEngineChannels? = fixture.mms,
    ) {
        engine = fixture.newEngine(
            testScope = testScope,
            gateway = smsGateway,
            subscriptions = subscriptions,
            config = config,
            mms = mms,
            sendFailureNotifier = failureNotifier,
        )
    }

    /**
     * 生产 queuePoke 的发送车道驱动点(测试显式调用,保证行 4 可先断言)。
     * 默认参数取最近一次仓库回调记录的 subId。
     */
    fun processPoke(subId: Int = pokedSubIds.last()) {
        requireEngine().poke(subId)
    }

    /**
     * 生产 queuePoke 的下载车道驱动点(QueueEngineAccess.pokeSendAndDownload 的
     * pokeDownload 半边;E2E-04 手动重下载用)。默认参数取最近一次仓库回调记录的 subId。
     */
    fun processPokeDownload(subId: Int = pokedSubIds.last()) {
        requireEngine().pokeDownload(subId)
    }

    /** 启动统一 drain(pokePending 的观测面;后续 E2E-05 使用)。 */
    fun processPendingMessages() {
        requireEngine().pokePending()
    }

    /** 启动自愈(healOnStartup 的观测面;后续 E2E-05 使用)。 */
    fun restartProcess() {
        requireEngine().healOnStartup()
    }

    /** 走真仓库发送草稿/短信;E2E-01 用 SMS 分支。 */
    suspend fun sendSmsDraft(
        conversationId: Long,
        body: String,
        subject: String? = null,
        subId: Int = -1,
        forceMms: Boolean = false,
    ) {
        repository.sendMessage(
            OutgoingMessage(
                conversationId = conversationId.toString(),
                body = body,
                subject = subject,
                subId = subId,
                forceMms = forceMms,
            ),
        )
    }

    suspend fun resend(messageId: Long) {
        repository.resendMessage(messageId.toString())
    }

    suspend fun redownload(messageId: Long) {
        repository.redownloadMms(messageId.toString())
    }

    /** 会话建立走真编排器(而非 raw seed),返回会话 id。 */
    suspend fun createConversation(recipients: List<String>): Long =
        ops.getOrCreateConversationFromRecipients(recipients)
            ?: error("Failed to create conversation for $recipients")

    /** E2E-03 的回执结算器;与引擎共享同一 gateway/账本/扳机。 */
    fun newReceiptProcessor(): SendReceiptProcessor = SendReceiptProcessor(
        database = fixture.db,
        settler = SendSettler(
            database = fixture.db,
            gateway = fixture.gateway,
            retryCounter = fixture.smsLedger,
            trigger = fixture.trigger,
            sendFailureNotifier = failureNotifier,
            resendWindowMs = QueueEngineConfig().resendWindowMs,
            maxSendRetries = QueueEngineConfig().maxSendRetries,
        ),
    )

    fun close() {
        fixture.close()
    }

    private fun requireEngine(): SendQueueEngine =
        engine ?: error("startEngine(testScope) must be called before driving the engine")
}

/**
 * 发送链的系统边界替身:
 *  - `updateSmsSendingStatus` 委托 [QueueEngineFixture.gateway],保留 updateCalls 断言面;
 *  - `insertSentMessage` 记录并返回稳定的 `content://sms/e2e-<seq>`(真编排器需要非空 uri);
 *  - `getOrCreateThreadId` 用确定性 map(真会话创建需要 threadId);
 *  - 其余读面委托 [FakeTelephonyGateway](E2E-06 的 sync 读面后续可脚本化)。
 */
internal class DriverSmsGateway(
    private val fixture: QueueEngineFixture,
    private val telephony: FakeTelephonyGateway = FakeTelephonyGateway(),
) : TelephonySmsGateway by telephony {

    val sentMessages = CopyOnWriteArrayList<TelephonySmsGateway.SentSmsInsert>()

    val deletedUris = CopyOnWriteArrayList<String>()

    /** E2E-06 用:按线程返回脚本化收件人;默认空(E2E-01 不触达)。 */
    var recipientsByThread: (Long) -> List<String> = { emptyList() }

    private val threadIds = ConcurrentHashMap<String, Long>()
    private val seq = AtomicInteger()

    override suspend fun updateSmsSendingStatus(
        smsMessageUri: String,
        state: MessageState,
        dateSentMillis: Long,
    ): Boolean = fixture.gateway.updateSmsSendingStatus(smsMessageUri, state, dateSentMillis)

    override suspend fun insertSentMessage(
        message: TelephonySmsGateway.SentSmsInsert,
    ): String? {
        sentMessages.add(message)
        return "content://sms/e2e-${seq.incrementAndGet()}"
    }

    override suspend fun getOrCreateThreadId(recipient: String): Long =
        getOrCreateThreadId(listOf(recipient))

    override suspend fun getOrCreateThreadId(recipients: List<String>): Long {
        val key = recipients.sorted().joinToString("|")
        return threadIds.getOrPut(key) { 700L + threadIds.size }
    }

    override suspend fun getRecipientsByThread(threadId: Long): List<String> =
        recipientsByThread(threadId)

    override suspend fun deleteTelephonyMessage(uri: String): Int {
        deletedUris.add(uri)
        return 1
    }
}

/** MessagingNotifier 记录替身:updateMessages/updateErrors 计数,其余调用直接暴露。 */
internal class RecordingMessagingNotifier : MessagingNotifier {

    val messageRebuilds = CopyOnWriteArrayList<Pair<Boolean, String?>>()

    val errorRebuilds = CopyOnWriteArrayList<Boolean>()

    override suspend fun updateMessages(silent: Boolean, conversationId: String?) {
        messageRebuilds.add(silent to conversationId)
    }

    override suspend fun updateErrors(silent: Boolean) {
        errorRebuilds.add(silent)
    }

    override suspend fun refreshAfterMarkRead(conversationId: String) =
        error("unexpected refreshAfterMarkRead")

    override suspend fun refreshAfterMarkAllSeen() =
        error("unexpected refreshAfterMarkAllSeen")

    override suspend fun deleteConversationChannel(conversationId: String) =
        error("unexpected deleteConversationChannel")
}

/** 终态失败通知记录替身(E2E-01 不触达;E2E-03 的 8 分支使用)。 */
internal class RecordingSendFailureNotifier : SendFailureNotifier {

    val failures = CopyOnWriteArrayList<Triple<Long, String?, Int>>()

    override fun onSendFailed(messageId: Long, conversationId: String?, subId: Int) {
        failures.add(Triple(messageId, conversationId, subId))
    }
}
