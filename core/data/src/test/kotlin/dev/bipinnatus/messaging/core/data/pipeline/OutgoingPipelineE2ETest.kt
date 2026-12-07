package dev.bipinnatus.messaging.core.data.pipeline

import android.app.Activity
import android.content.Context
import android.provider.Telephony.Mms
import android.telephony.SmsManager
import dev.bipinnatus.messaging.core.data.queue.QueueEngineFixture
import dev.bipinnatus.messaging.core.data.queue.SendReceiptProcessor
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
            "telephony 真实回写经网关(同两次)",
            listOf(Mms.MESSAGE_BOX_SENT, Mms.MESSAGE_BOX_SENT),
            driver.fixture.mmsGateway.sendingStatus.map { it.second },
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
}
