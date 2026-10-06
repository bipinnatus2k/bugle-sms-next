package dev.bipinnatus.messaging.core.data

import android.content.Context
import dev.bipinnatus.messaging.core.data.sync.SyncConversationOrchestrator
import dev.bipinnatus.messaging.core.domain.TelephonySmsGateway
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * S9/T3.2 特征裁判:消息生命周期(删除/重发/重下载)Room 直写的语义锁定。
 *
 * 语义锚 = 旧 MessagingOpsDirect.deleteMessage/resendMessage/redownloadMessage
 * (DeleteMessageAction/ResendMessageAction/RedownloadMmsAction 三体的直连收编):
 *  - 删除 = 事务内删行 + 空会话级联删或元数据刷新 + 事务后 telephony 按
 *    sms_message_uri 删行;
 *  - 重发 = 仅 OUTGOING_FAILED(8)态,状态回 YET_TO_SEND(4)+ retry_start=now
 *    (MMS 取整秒);
 *  - 重下载 = 仅 DOWNLOAD_FAILED(106)/YET_TO_MANUAL_DOWNLOAD(101)态,状态回
 *    RETRYING_MANUAL_DOWNLOAD(102)。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RoomMessageLifecycleTest {

    private lateinit var database: BugleDatabase
    private lateinit var ops: SyncConversationOrchestrator
    private lateinit var deletedUris: MutableList<String>
    private val db get() = database.openHelper.writableDatabase

    @Before
    fun setUp() {
        val context = RuntimeEnvironment.getApplication() as Context
        database = BugleDatabase.create(context, "s9-lifecycle-${System.nanoTime()}")
        deletedUris = mutableListOf()
        val gateway = object : TelephonySmsGateway by FakeTelephonyGateway() {
            private val ids = HashMap<String, Long>()
            private var next = 100L

            /** 线程 id 合成器(同收件人集合恒同 id,真 Telephony.Threads 幂等语义)。 */
            override suspend fun getOrCreateThreadId(recipients: List<String>): Long {
                val key = recipients.sorted().joinToString("|")
                return ids.getOrPut(key) { ++next }
            }

            override suspend fun deleteTelephonyMessage(uri: String): Int {
                deletedUris += uri
                return 1
            }
        }
        ops = SyncConversationOrchestrator(
            database = database,
            gateway = gateway,
            simCountryForSub = { null },
        )
    }

    /** 会话 fixture:走既有裁判路径(创建默认 self 行 + 他人参与者 + conversations 行)。 */
    private suspend fun createConversation(): Long =
        ops.getOrCreateConversationFromRecipients(listOf("+8610001"))!!

    private fun defaultSelfId(): Long =
        db.query("SELECT _id FROM participants WHERE sub_id=-1 ORDER BY _id LIMIT 1").use {
            it.moveToFirst()
            it.getLong(0)
        }

    private fun insertMessage(
        conversationId: Long,
        selfId: Long?,
        status: Int,
        protocol: Int,
        uri: String?,
    ): Long {
        val values = android.content.ContentValues()
        values.put("conversation_id", conversationId)
        values.put("sender_id", selfId?.toString())
        values.put("self_id", selfId?.toString())
        values.put("message_status", status)
        values.put("message_protocol", protocol)
        values.put("received_timestamp", 1000L)
        values.put("sent_timestamp", 1000L)
        values.put("sms_message_uri", uri)
        values.put("retry_start_timestamp", 0L)
        return db.insert("messages", android.database.sqlite.SQLiteDatabase.CONFLICT_NONE, values)
    }

    private fun messageStatus(messageId: Long): Int =
        db.query("SELECT message_status FROM messages WHERE _id=?", arrayOf(messageId.toString()))
            .use {
                assertTrue(it.moveToFirst())
                it.getInt(0)
            }

    private fun count(sql: String, args: Array<String> = emptyArray()): Int =
        db.query(sql, args).use {
            it.moveToFirst()
            it.getInt(0)
        }

    @Test
    fun resendFailedMessage_flipsToYetToSend_andReturnsSelfSubId() = runTest {
        val conversationId = createConversation()
        val selfId = defaultSelfId()
        val messageId = insertMessage(conversationId, selfId, status = 8, protocol = 0, uri = null)

        val subId = ops.resendMessage(messageId)

        assertEquals(-1, subId) // 默认 self 行的 sub_id
        assertEquals(4, messageStatus(messageId)) // YET_TO_SEND
        db.query("SELECT retry_start_timestamp FROM messages WHERE _id=?", arrayOf(messageId.toString()))
            .use {
                assertTrue(it.moveToFirst())
                assertTrue(it.getLong(0) > 0) // retry_start = now
            }
    }

    @Test
    fun resendNonFailedMessage_isNoop() = runTest {
        val conversationId = createConversation()
        val selfId = defaultSelfId()
        val messageId = insertMessage(conversationId, selfId, status = 1, protocol = 0, uri = null)

        val subId = ops.resendMessage(messageId)

        assertEquals(null, subId)
        assertEquals(1, messageStatus(messageId)) // 状态不动
    }

    @Test
    fun redownloadManualDownloadMessage_flipsToRetrying() = runTest {
        val conversationId = createConversation()
        val selfId = defaultSelfId()
        val messageId = insertMessage(conversationId, selfId, status = 101, protocol = 1, uri = null)

        val subId = ops.redownloadMms(messageId)

        assertEquals(-1, subId)
        assertEquals(102, messageStatus(messageId)) // RETRYING_MANUAL_DOWNLOAD
    }

    @Test
    fun deleteMessage_removesRow_andKeepsNonEmptyConversation() = runTest {
        val conversationId = createConversation()
        val selfId = defaultSelfId()
        val keep = insertMessage(conversationId, selfId, status = 1, protocol = 0, uri = null)
        val remove = insertMessage(
            conversationId, selfId, status = 8, protocol = 0,
            uri = "content://sms/9001",
        )

        ops.deleteMessage(remove)

        assertTrue(deletedUris.contains("content://sms/9001"))
        assertEquals(1, count("SELECT COUNT(*) FROM messages WHERE conversation_id=?",
            arrayOf(conversationId.toString())))
        val remaining = db.query(
            "SELECT _id FROM messages WHERE conversation_id=?",
            arrayOf(conversationId.toString()),
        ).use { c ->
            c.moveToFirst()
            c.getLong(0)
        }
        assertEquals(keep, remaining) // 幸存的是未删那条
        assertEquals(1, count("SELECT COUNT(*) FROM conversations WHERE _id=?",
            arrayOf(conversationId.toString()))) // 非空会话保留
    }

    @Test
    fun deleteLastMessage_cascadesEmptyConversationAway() = runTest {
        val conversationId = createConversation()
        val selfId = defaultSelfId()
        val messageId = insertMessage(
            conversationId, selfId, status = 1, protocol = 0,
            uri = "content://sms/9002",
        )

        ops.deleteMessage(messageId)

        assertEquals(0, count("SELECT COUNT(*) FROM messages WHERE _id=?",
            arrayOf(messageId.toString())))
        assertEquals(0, count("SELECT COUNT(*) FROM conversations WHERE _id=?",
            arrayOf(conversationId.toString()))) // 空会话级联删
        assertTrue(deletedUris.contains("content://sms/9002"))
    }

    @Test
    fun deleteCapturesTelephonyUri_beforeRowGone() = runTest {
        // 两消息同 uri 结构不同:删除后仍能对 telephony 侧发起删除(读行在删行前)。
        val conversationId = createConversation()
        val selfId = defaultSelfId()
        val a = insertMessage(conversationId, selfId, status = 1, protocol = 0, uri = "content://sms/1")
        val b = insertMessage(conversationId, selfId, status = 1, protocol = 0, uri = "content://sms/2")
        assertNotEquals(a, b)

        ops.deleteMessage(a)
        assertTrue(deletedUris.contains("content://sms/1"))
    }
}
