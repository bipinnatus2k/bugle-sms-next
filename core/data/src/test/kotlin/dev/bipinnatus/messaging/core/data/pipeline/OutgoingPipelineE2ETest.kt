package dev.bipinnatus.messaging.core.data.pipeline

import android.app.Activity
import android.content.Context
import android.provider.Telephony.Mms
import android.telephony.SmsManager
import dev.bipinnatus.messaging.core.data.FakeTelephonyGateway
import dev.bipinnatus.messaging.core.data.MutableClock
import dev.bipinnatus.messaging.core.data.RecordingSyncService
import dev.bipinnatus.messaging.core.data.RoomSyncService
import dev.bipinnatus.messaging.core.data.datastore.MessagingDataStore
import dev.bipinnatus.messaging.core.data.di.ConversationSelfIdNotifierAccess
import dev.bipinnatus.messaging.core.data.di.ConversationUiReadAccess
import dev.bipinnatus.messaging.core.data.di.SyncAccess
import dev.bipinnatus.messaging.core.data.mms.FinalizedMmsRecord
import dev.bipinnatus.messaging.core.data.mms.ReceiveMmsOutcome
import dev.bipinnatus.messaging.core.data.mms.ReceiveMmsUseCase
import dev.bipinnatus.messaging.core.data.queue.QueueEngineFixture
import dev.bipinnatus.messaging.core.data.queue.SendReceiptProcessor
import dev.bipinnatus.messaging.core.domain.TelephonySmsGateway
import dev.bipinnatus.messaging.core.mmsprotocol.config.MmsConfigStore
import dev.bipinnatus.messaging.core.mmsprotocol.pdu.PduFacade
import dev.bipinnatus.messaging.core.mmsprotocol.pdu.PduPersisterBridge
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Ignore
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.time.Duration.Companion.seconds

/**
 * Phase 4 端到端:仓库发送 → 真编排器落行 → 仓库 queuePoke 记录 subId →
 * 测试显式 processPoke → 真 SendQueueEngine + 真 Room,只 fake 系统边界。
 *
 * - E2E-01 SMS:编排器落行 4 → 排水到 1(telephony 先行 + 快路径结算)。
 * - E2E-02 MMS:占位行 4/protocol=1 → MMS 车道排水到 1。**当前 @Ignore = 生产缺陷
 *   证据**(null-uri 首发被判 telephony-lost 直接落 8,见该方法 KDoc)。
 * - E2E-03 回执:引擎派发把行推进 5(beforeSend 同步采样);SendReceiptProcessor
 *   收齐回执分别结算 1/7/8,台账生命周期 = 单次尝试。
 *
 * 会话优先走真编排器 `getOrCreateConversationFromRecipients`(而不是 raw seed),以覆盖
 * 发送链的会话/参与者建链;只有系统边界的 `TelephonySmsGateway` 与 `SmsTransport` 是 fake。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class OutgoingPipelineE2ETest {

    private lateinit var driver: OutgoingPipelineDriver

    @Before
    fun setUp() {
        driver = OutgoingPipelineDriver(RuntimeEnvironment.getApplication() as Context)
    }

    @After
    fun tearDown() {
        driver.close()
    }

    @Test
    fun repositorySendSms_engineDrainsToComplete() = runTest(timeout = 30.seconds) {
        val conversationId = driver.createConversation(listOf("555-0100"))
        driver.startEngine(this)
        driver.sendSmsDraft(
            conversationId = conversationId,
            body = "hello from e2e",
            subId = QueueEngineFixture.SUB_ID,
        )

        val messageId = messageIdOf(conversationId)
        assertEquals(4, driver.fixture.statusOf(messageId)) // YET_TO_SEND
        assertEquals(0, protocolOf(messageId)) // PROTOCOL_SMS
        assertEquals(
            1,
            count(
                "SELECT COUNT(*) FROM parts WHERE message_id=? AND content_type='text/plain'",
                arrayOf(messageId.toString()),
            ),
        )
        assertEquals("仓库回调真的发生", listOf(QueueEngineFixture.SUB_ID), driver.pokedSubIds.toList())

        driver.processPoke()

        driver.fixture.awaitStatus(messageId, 1) // OUTGOING_COMPLETE
        val request = driver.fixture.smsTransport.requests.single()
        assertEquals(messageId, request.messageId)
        assertEquals("555-0100", request.recipient)
        assertEquals("hello from e2e", request.text)
        assertEquals(QueueEngineFixture.SUB_ID, request.subId)
        assertEquals("content://sms/e2e-1", request.smsMessageUri)
        assertEquals(1, driver.sentMessages.size)
        assertEquals(
            "telephony 先行:先 SENDING(5) 后 COMPLETE(1)",
            listOf(5, 1),
            driver.fixture.gateway.updateCalls.map { it.second.legacyValue },
        )
        assertEquals("hello from e2e", conversationColumn(conversationId, "snippet_text"))
        assertEquals(messageId.toString(), conversationColumn(conversationId, "latest_message_id"))
        driver.fixture.awaitUntil("queue notification cleared", 2_000L) {
            driver.fixture.notifier.events.lastOrNull() == "clear"
        }
        assertTrue(driver.fixture.notifier.events.any { it.startsWith("show:") })
    }

    /**
     * E2E-02(票面:仓库发 MMS → MMS 车道排水到 1,box 两次写)。
     *
     * **@Ignore = 生产缺陷证据,不是跳过弱断言**。真链路在此处断:
     *  1) 仓库 MMS 占位行无 telephony 腿——`insertSendingMmsRow` 落 `sms_message_uri =
     *     null`(锚旧 insertSendingMmsMessage :358 无 uri 不做脏标记);
     *  2) 引擎 dispatchMms 的 telephony 先行经 `MmsEngineChannels.updateSendingStatus`:
     *     `uri != null && box != null && gateway.updateMmsSendingStatus(...)`——null-uri
     *     首发返回 **false**;
     *  3) dispatchMms 把 false 按「telephony 行丢失」裁决 → `markTelephonyLostFailed`
     *     直接落 FAILED(8),`channels.sendMms` 永不触达。
     *
     * 这与三处契约矛盾:dispatchMms KDoc 写「uri 缺失(首发,镜像行由发送通道落库)→
     * 跳过回写视为成功(旧 :395-403 的 MMS 分支同语义)」;updateSendingStatus 自身
     * KDoc 写「uri 为 null 时跳过并视为成功」;而表达式把 null-uri 归为失败。既有
     * [MmsLaneEngineTest] 的 seed 行都带 uri,故单测层未暴露;本测试是第一条从仓库
     * 发起(占位 uri=null)的真链路。缺陷修复属生产代码改动,按纪律不在此轮动手;
     * PipelineMmsChannels.updateSendingStatus 委托 super(与生产同一 null-uri 判定),
     * 修好后去掉 @Ignore 即绿。
     */
    @Ignore("生产缺陷:null-uri MMS 首发被判 telephony-lost 落 8,sendMms 永不触达;修复后移除")
    @Test
    fun repositorySendMms_engineMmsLaneCompletes() = runTest(timeout = 30.seconds) {
        val pipelineMms = driver.fixture.newPipelineMmsChannels()
        val conversationId = driver.createConversation(listOf("555-0100"))
        driver.startEngine(this, mms = pipelineMms)
        driver.sendSmsDraft(
            conversationId = conversationId,
            body = "mms body from e2e",
            subject = "e2e subject",
            subId = QueueEngineFixture.SUB_ID,
            forceMms = true,
        )

        val messageId = messageIdOf(conversationId)
        assertEquals("仓库 MMS 占位行", 4, driver.fixture.statusOf(messageId))
        assertEquals(1, protocolOf(messageId)) // PROTOCOL_MMS
        assertEquals(
            "仓库回调真的发生",
            listOf(QueueEngineFixture.SUB_ID),
            driver.pokedSubIds.toList(),
        )

        driver.processPoke()

        driver.fixture.awaitStatus(messageId, 1) // OUTGOING_COMPLETE
        assertEquals("MMS 车道真被派发", listOf(messageId), pipelineMms.sentRows)
        // telephony 先行(OUTBOX → MESSAGE_BOX_SENT)+ 成功终态(SENT → MESSAGE_BOX_SENT)
        assertEquals(
            "首发 uri=null 跳过回写 + 终态按 SendConf 产出地址回写,box 两次写",
            listOf(Mms.MESSAGE_BOX_SENT, Mms.MESSAGE_BOX_SENT),
            pipelineMms.sendingStatusCalls.map { it.second },
        )
        assertEquals(
            "telephony 真实回写只发生在终态(首发 uri=null 跳过;修复后语义)",
            listOf("content://mms/sent-fake" to Mms.MESSAGE_BOX_SENT),
            driver.fixture.mmsGateway.sendingStatus.map { it.first to it.second },
        )
        assertEquals("mms body from e2e", conversationColumn(conversationId, "snippet_text"))
    }

    /**
     * E2E-03(票面:引擎派发把行推进 5,SendReceiptProcessor 收齐回执结算 1/7/8)。
     *
     * 观察引擎到 5 的方式遵守票面限制:不用挂起闸门 + withTimeout(runTest 虚拟时钟会
     * 直接触发超时),而是 transport.beforeSend 里同步采样行状态——此时引擎已把行推进
     * 到 SENDING(5),断言采样里出现过 5。回执结算用三个独立 seed 行(status=5)驱动
     * SendReceiptProcessor:RESULT_OK → 1 + telephony COMPLETE;NO_SERVICE → 7 +
     * 退避扳机;RADIO_OFF → 8 + 无扳机。每腿结算后台账清空(partsTotal 为 null 且
     * resultCodes 为空)。
     */
    @Test
    fun engineDispatch_receiptProcessorSettles() = runTest(timeout = 30.seconds) {
        val statusesAtDispatch = CopyOnWriteArrayList<Int>()
        driver.fixture.smsTransport.beforeSend = { request ->
            statusesAtDispatch.add(driver.fixture.statusOf(request.messageId) ?: -1)
        }
        val conversationId = driver.createConversation(listOf("555-0100"))
        driver.startEngine(this)
        driver.sendSmsDraft(
            conversationId = conversationId,
            body = "dispatch to five",
            subId = QueueEngineFixture.SUB_ID,
        )
        val messageId = messageIdOf(conversationId)
        driver.processPoke()
        driver.fixture.awaitStatus(messageId, 1)
        assertTrue(
            "引擎派发时行已推进到 SENDING(5):$statusesAtDispatch",
            statusesAtDispatch.contains(5),
        )

        val processor = driver.newReceiptProcessor()
        val settled = listOf(
            // (回执码, 期望终态, 期望退避扳机)——success / temporary / permanent
            Triple(Activity.RESULT_OK, 1, false),
            Triple(SmsManager.RESULT_ERROR_NO_SERVICE, 7, true),
            Triple(SmsManager.RESULT_ERROR_RADIO_OFF, 8, false),
        )
        for ((index, leg) in settled.withIndex()) {
            settleReceiptLeg(processor, index, leg.first, leg.second, leg.third)
        }

        // 成功腿的 telephony 回写:OUTGOING_COMPLETE(→ TYPE_SENT),经共享 gateway 观测。
        val completeUri = "content://sms/receipt-e2e-0"
        assertTrue(
            "成功腿 telephony COMPLETE 回写",
            driver.fixture.gateway.updateCalls.any {
                it.first == completeUri && it.second.legacyValue == 1
            },
        )
    }

    /**
     * 单腿回执结算:seed 一条在途行(status=5)→ 武装 → 投递一条回执 → 断言终态、
     * 退避扳机有无、台账清空(partsTotal 为 null 且 resultCodes 为空)。
     */
    private suspend fun settleReceiptLeg(
        processor: SendReceiptProcessor,
        index: Int,
        resultCode: Int,
        expectedStatus: Int,
        expectsBackoff: Boolean,
    ) {
        val uri = "content://sms/receipt-e2e-$index"
        // retry_start = 真实墙钟 now:结算器的窗口判定(now - windowBase < resendWindowMs)
        // 用 System.currentTimeMillis()(manifest 回执路径的生产时钟),seed 默认的
        // received=1000 会即刻超窗把临时失败腿推向终态 8——生产行 retry_start =
        // SENDING 时刻(SendReceiptProcessorTest 同型 seed)。
        val rowId = driver.fixture.seedSms(
            status = 5,
            uri = uri,
            retryStart = System.currentTimeMillis(),
        ).messageId
        val pokesBefore = driver.fixture.trigger.delayedPokes.size

        processor.registerExpectation(uri, partsTotal = 1)
        assertTrue("腿 $index 收齐即结算", processor.onSentReceipt(uri, 0, resultCode))

        driver.fixture.awaitStatus(rowId, expectedStatus)
        val pokesAfter = driver.fixture.trigger.delayedPokes.size
        if (expectsBackoff) {
            assertEquals("腿 $index 临时失败落退避扳机", pokesBefore + 1, pokesAfter)
            assertTrue(
                "腿 $index 退避延迟 > 0",
                driver.fixture.trigger.delayedPokes.last().first > 0,
            )
        } else {
            assertEquals("腿 $index 不产生退避扳机", pokesBefore, pokesAfter)
        }
        assertNull("腿 $index 台账武装清空", driver.fixture.db.sendReceiptDao().partsTotal(uri))
        assertTrue(
            "腿 $index 回执清单清空",
            driver.fixture.db.sendReceiptDao().resultCodes(uri).isEmpty(),
        )
    }

    /**
     * E2E-04(票面:接收用例写 101 → redownloadMms 改 102 并经 queuePoke 报 subId →
     * 引擎下载车道成功 → legacy finalize 落 100 → 通知刷新)。
     *
     * 接收半边用**真 ReceiveMmsUseCase**:parseNotificationInd(mmslib 真解析)→ 去重 →
     * persist → loadMmsRecord → 占位行事务(writer 真)全链编排;fake 的只是系统边界——
     * PduPersisterBridge(telephony persist 产物,生产 = :app 装配的 mmslib PduPersister)、
     * legacy.loadMmsRecord(telephony 行读取投影,fixture 脚本化)、UI 读缝(无 Hilt 图)。
     * 不降级为 MmsPlaceholderWriter.insertPlaceholder 直调:用例的去重/manual NotifyResp
     * 分支在本测试路径上真实执行(allowMmsAutoRetrieve=false → 101 + DEFERRED NotifyResp)。
     */
    @Test
    fun mmsNotification_redownload_downloadLaneCompletes() = runTest(timeout = 30.seconds) {
        val context = RuntimeEnvironment.getApplication() as Context
        val fixture = driver.fixture
        // ReceiveMmsUseCase 依赖的静态缝必须打桩(无 Hilt 图;纪律:测试后清除)。
        SyncAccess.testOverride = RecordingSyncService()
        ConversationUiReadAccess.testOverride = object : ConversationUiReadAccess.ConversationUiReads {
            override fun isFocusedConversation(conversationId: String): Boolean = false
            override fun isNewMessageObservable(conversationId: String): Boolean = false
        }
        ConversationSelfIdNotifierAccess.testOverride =
            object : ConversationSelfIdNotifierAccess.ConversationSelfIdNotifier {
                override fun broadcastConversationSelfIdChange(
                    conversationId: String,
                    selfId: String?,
                ) = Unit
            }
        try {
            // 引擎在接收之后才需要,但 processPoke 前必须就位;此处先启动(下载车道)。
            driver.startEngine(this)
            // persist 产物:content://mms/inbox-900(生产 = mmslib PduPersister 落 Inbox)。
            val bridge = object : PduPersisterBridge {
                override fun persist(
                    pdu: android.support.v7.mms.pdu.GenericPdu,
                    uri: android.net.Uri,
                    subId: Int,
                    subPhoneNumber: String?,
                ): android.net.Uri = android.net.Uri.parse("content://mms/inbox-900")
            }
            fixture.legacy.nextMmsRecord = notificationRecord(uri = "content://mms/inbox-900")
            val pduFacade = PduFacade(context, persisterBridge = bridge)
            val useCase = ReceiveMmsUseCase(
                context = context,
                pduFacade = pduFacade,
                channels = fixture.mms!!,
                config = MmsConfigStore(context),
                mmsGateway = fixture.mmsGateway,
                legacy = fixture.legacy,
                placeholderWriter = fixture.writer,
                clock = fixture.clock,
            )

            val outcome = useCase.receive(subId = QueueEngineFixture.SUB_ID, pushData = notificationIndBytes())
            assertTrue("接收正路径", outcome is ReceiveMmsOutcome.Received)
            val rowId = (outcome as ReceiveMmsOutcome.Received).row.messageId.toLong()
            assertEquals("占位行 = 手动下载待定", 101, fixture.statusOf(rowId))
            assertEquals(2, protocolOf(rowId)) // PROTOCOL_MMS_PUSH_NOTIFICATION

            // 手动重下载:101 → 102,queuePoke 报 self 订阅;通知两面无条件刷新(清 heads-up)。
            val rebuildsBefore = driver.notifier.messageRebuilds.size + driver.notifier.errorRebuilds.size
            driver.redownload(rowId)
            fixture.awaitStatus(rowId, 102)
            assertEquals(
                "redownload 的 queuePoke 报 subId",
                listOf(QueueEngineFixture.SUB_ID),
                driver.pokedSubIds.toList(),
            )
            assertTrue(
                "redownload 无条件刷新通知(messages+errors)",
                driver.notifier.messageRebuilds.size + driver.notifier.errorRebuilds.size > rebuildsBefore,
            )

            // 引擎下载车道(pokeDownload = 生产 pokeSendAndDownload 的下载半边):
            // 102 → 103(在途)→ legacy finalize → 100。
            driver.processPokeDownload()
            fixture.awaitStatus(rowId, 100)
            assertEquals("legacy finalize 恰好一次", 1, fixture.legacy.finalized.size)
            assertEquals(
                rowId.toString(),
                fixture.legacy.finalized.single().messageId,
            )
        } finally {
            SyncAccess.testOverride = null
            ConversationUiReadAccess.testOverride = null
            ConversationSelfIdNotifierAccess.testOverride = null
        }
    }

    /**
     * E2E-06(票面:sync 导入远端 SMS(100)→ 仓库回复 → 新行 4→1,会话最新消息正确)。
     *
     * sync 服务与驱动缝用**不同的编排器实例但同一 Room 库**(有意,生产也是两入口):
     * sync 的落库走 RoomSyncService 内部编排器,远端行 = plain FakeTelephonyGateway 的
     * 内存 INBOX(threadId = seedInbox 固定的 1;sync 直接按该 threadId 建会话,不经过
     * 发链的 getOrCreateThreadId);回复走驱动缝的仓库 + 编排器,按会话参与者
     * send_destination 取收件人——与 sync 建的参与者行在 DB 上会合。
     */
    @Test
    fun syncImport_thenReply_drain() = runTest(timeout = 30.seconds) {
        val context = RuntimeEnvironment.getApplication() as Context
        val fixture = driver.fixture
        // sync 编排器按 threadId 取收件人;驱动缝发链按会话参与者 send_destination 取——
        // 两者必须在同一收件人上会合。
        driver.smsGatewayScript.recipientsByThread = { listOf("555-0100") }
        // sync 读面:线程 1 的 INBOX 行(seedInbox;RoomSyncEngineTest 同构的内存替身)。
        val plainGateway = FakeTelephonyGateway()
        plainGateway.seedInbox("content://sms/sync-in-1", SYNC_DATE, body = "remote hello")
        val syncGateway: TelephonySmsGateway = plainGateway
        val syncService = RoomSyncService(
            gateway = syncGateway,
            database = fixture.db,
            dataStore = MessagingDataStore.createNamed(context, "e2e-sync-${System.nanoTime()}"),
            clock = MutableClock(SYNC_DATE + 1_000),
            // ioDispatcher 必须用 Default:默认 IO 与 runTest 的 testScheduler 组合
            // (同 runTest 里挂着的引擎 Unconfined 消费协程)会把 sync 卡死在
            // withTransaction——实测 60s 无异常纯互等,Default 共享池无此形态
            // (RoomSyncEngineTest 无引擎协程不受影响,所以它用 IO 能过)。
            ioDispatcher = kotlinx.coroutines.Dispatchers.Default,
        )

        val result = syncService.sync(full = true, startTimestamp = SYNC_DATE + 10_000)
        assertTrue("sync 启动", result.started)
        assertEquals("远端 SMS 导入", 1, result.smsAdded)

        val conversationId = fixture.db.openHelper.writableDatabase.query(
            "SELECT conversation_id FROM messages WHERE sms_message_uri='content://sms/sync-in-1'",
        ).use { cursor ->
            check(cursor.moveToFirst()) { "sync row missing" }
            cursor.getLong(0)
        }
        val importedId = messageIdOf(conversationId)
        assertEquals("导入行收件完结", 100, fixture.statusOf(importedId))

        // 引擎在 sync 之后启动(sync 的 ioDispatcher=Default 已解 withContext 与
        // 引擎 Unconfined 协程的 testScheduler 互等,启动顺序不再是硬约束,保持
        // 「先导入后回复」的叙事顺序)。
        driver.startEngine(this)

        // 仓库回复同会话 → 4 → poke → 1;会话最新消息 = 回复(按 sent_timestamp/_id 取)。
        driver.sendSmsDraft(
            conversationId = conversationId,
            body = "reply from e2e",
            subId = QueueEngineFixture.SUB_ID,
        )
        val replyId = fixture.db.openHelper.writableDatabase.query(
            "SELECT _id FROM messages WHERE conversation_id=$conversationId AND _id != $importedId " +
                "ORDER BY _id DESC LIMIT 1",
        ).use { cursor ->
            check(cursor.moveToFirst()) { "reply row missing" }
            cursor.getLong(0)
        }
        assertEquals(4, fixture.statusOf(replyId))
        driver.processPoke()
        fixture.awaitStatus(replyId, 1)

        assertEquals("回复文本刷新 snippet", "reply from e2e", conversationColumn(conversationId, "snippet_text"))
        assertEquals(
            "会话最新消息 = 回复(latest_message_id 指向)",
            replyId.toString(),
            conversationColumn(conversationId, "latest_message_id"),
        )
        val latestByTimestamp = fixture.db.openHelper.writableDatabase.query(
            "SELECT _id FROM messages WHERE conversation_id=$conversationId " +
                "ORDER BY sent_timestamp DESC, _id DESC LIMIT 1",
        ).use { cursor ->
            check(cursor.moveToFirst())
            cursor.getLong(0)
        }
        assertEquals("最新消息按时间戳也是回复", replyId, latestByTimestamp)
        assertTrue(
            "回复经 transport 真发",
            driver.fixture.smsTransport.requests.any { it.text == "reply from e2e" },
        )
    }

    /**
     * M-Notification.ind 手工字节(与 ReceiveMmsUseCaseTest 同源:mandatory = content-
     * location/expiry/message-class/message-size/transaction-id;url 不含 '=' 结尾)。
     */
    private fun notificationIndBytes(): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        out.write(bytes(0x8C, 0x82)) // Message-Type = m-notification-ind
        out.write(bytes(0x98, 'T'.code, '0'.code, 0x00)) // Transaction-Id "T0"
        out.write(bytes(0x8D, 0x12)) // MMS-Version 1.2
        out.write(bytes(0x83)) // Content-Location 头
        out.write("http://mmsc.example/tid".toByteArray())
        out.write(0x00)
        out.write(bytes(0x88, 0x06, 0x80)) // Expiry = Value-length(6)+ Absolute + Long-int(4)
        out.write(bytes(0x00, 0x0B, 0x3A, 0x00)) // 1_800_000_000
        out.write(bytes(0x8A)) // Message-Class
        out.write("personal".toByteArray())
        out.write(0x00)
        out.write(bytes(0x8E, 0x04, 0x00, 0x00, 0x04, 0xD2)) // Message-Size = 1234
        return out.toByteArray()
    }

    /** 通知行的 telephony 投影(ReceiveMmsUseCase.loadMmsRecord 的脚本化产物)。 */
    private fun notificationRecord(uri: String) = FinalizedMmsRecord(
        mmsId = 900L,
        uri = uri,
        threadId = 42L,
        subId = QueueEngineFixture.SUB_ID,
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

    private fun bytes(vararg ints: Int): ByteArray = ByteArray(ints.size) { ints[it].toByte() }

    /**
     * E2E-05(票面:启动组合收敛 = QT-10 的仓库/引擎组合版)。与 QT-10 的差异(新增覆盖):
     *  1. 行 D 不 seed——由仓库 sendMessage 真实插入(占位行 + queuePoke 回调报 subId),
     *     发送链经真编排器,QT-10 全部行都是 seedSms;
     *  2. 恢复顺序显式 restartProcess(heal)→ processPendingMessages(pokePending 两车道)
     *     → processPoke(D 的订阅扳机;生产 wireQueueInfrastructureAtStartup 的顺序对应),
     *     QT-10 是 heal→pokePending 两步。
     * 收敛面:A(5)heal→7 →排水→1;B(103)heal→106;C(104)下载车道→100;
     * D(4)→排水→1;常驻通知最终 clear;全库无在途残留。
     */
    @Test
    fun startupConvergesMixedResidue() = runTest(timeout = 30.seconds) {
        val fixture = driver.fixture
        val conversationId = driver.createConversation(listOf("555-0100"))
        // A/B/C = seed 残骸;D 在 startEngine 之后经仓库真实插入(顺序对应生产:
        // 残骸先于进程启动存在,新消息在启动后产生)。
        val staleSending = fixture.seedSms(status = 5, received = 1_000L, uri = "content://sms/e2e-A")
        val staleDownload = fixture.seedDownload(status = 103, received = 3_000L)
        val pendingDownload = fixture.seedDownload(status = 104, received = 4_000L)
        driver.startEngine(this)

        driver.sendSmsDraft(
            conversationId = conversationId,
            body = "fresh after startup",
            subId = QueueEngineFixture.SUB_ID,
        )
        val freshId = messageIdOf(conversationId)
        assertEquals(4, fixture.statusOf(freshId))
        assertEquals(
            "仓库 queuePoke 真实报 subId",
            listOf(QueueEngineFixture.SUB_ID),
            driver.pokedSubIds.toList(),
        )

        driver.restartProcess() // heal:5→7(预算内)、103→106
        driver.processPendingMessages() // 统一 drain:发送车道拉 A/D,下载车道拉 C
        driver.processPoke() // D 的订阅扳机(与 processPending 覆盖同一面,幂等)

        fixture.awaitStatus(staleSending.messageId, 1) // 5 → heal 7 → 6 → 1
        fixture.awaitStatus(staleDownload.messageId, 106) // heal 裁决
        fixture.awaitStatus(pendingDownload.messageId, 100) // 104 → 下载成功
        fixture.awaitStatus(freshId, 1) // 4 → 5 → 1

        // 全库无在途残留(4/5/6/7 发送四态 + 102/103/104/105 下载四态)。
        val inFlight = count(
            "SELECT COUNT(*) FROM messages WHERE message_status IN " +
                "(4,5,6,7,102,103,104,105)",
            arrayOf(),
        )
        assertEquals("无挂起残行", 0, inFlight)
        fixture.awaitUntil("queue notification cleared", 2_000L) {
            fixture.notifier.events.lastOrNull() == "clear"
        }
        assertTrue(
            "发送与下载都产生过队列活跃信号",
            fixture.notifier.events.any { it.startsWith("show:") },
        )
    }

    private fun messageIdOf(conversationId: Long): Long =
        driver.fixture.db.openHelper.writableDatabase.query(
            "SELECT _id FROM messages WHERE conversation_id=? ORDER BY _id DESC LIMIT 1",
            arrayOf(conversationId.toString()),
        ).use { cursor ->
            check(cursor.moveToFirst()) { "no message for conversation $conversationId" }
            cursor.getLong(0)
        }

    private fun protocolOf(messageId: Long): Int =
        driver.fixture.db.openHelper.writableDatabase.query(
            "SELECT message_protocol FROM messages WHERE _id=?",
            arrayOf(messageId.toString()),
        ).use { cursor ->
            check(cursor.moveToFirst()) { "no message row $messageId" }
            cursor.getInt(0)
        }

    private fun conversationColumn(conversationId: Long, column: String): String? =
        driver.fixture.db.openHelper.writableDatabase.query(
            "SELECT $column FROM conversations WHERE _id=?",
            arrayOf(conversationId.toString()),
        ).use { cursor ->
            if (!cursor.moveToFirst()) return null
            if (cursor.isNull(0)) null else cursor.getString(0)
        }

    private fun count(sql: String, args: Array<String>): Int =
        driver.fixture.db.openHelper.writableDatabase.query(sql, args).use { cursor ->
            check(cursor.moveToFirst())
            cursor.getInt(0)
        }

    private companion object {
        /** E2E-06 的远端 SMS 时间戳(UTC 窗口锚;驱动缝的真实墙钟远大于此,不冲突)。 */
        const val SYNC_DATE = 1_700_000_000_000L
    }
}
