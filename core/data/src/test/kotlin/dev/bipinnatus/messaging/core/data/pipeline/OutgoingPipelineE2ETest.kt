package dev.bipinnatus.messaging.core.data.pipeline

import android.content.Context
import dev.bipinnatus.messaging.core.data.queue.QueueEngineFixture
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
import kotlin.time.Duration.Companion.seconds

/**
 * Phase 4 E2E-01:仓库发 SMS → 真编排器落行 4 → 仓库 queuePoke 记录 subId →
 * 测试显式 processPoke → 真 SendQueueEngine + 真 Room + 记录型 SmsTransport 排水到 1。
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
