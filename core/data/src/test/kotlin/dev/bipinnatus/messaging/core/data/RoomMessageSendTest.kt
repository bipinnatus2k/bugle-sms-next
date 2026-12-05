package dev.bipinnatus.messaging.core.data

import android.content.Context
import dev.bipinnatus.messaging.core.data.sync.SyncConversationOrchestrator
import dev.bipinnatus.messaging.core.domain.OutgoingAttachment
import dev.bipinnatus.messaging.core.domain.TelephonySmsGateway
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * S9/T3.3 特征裁判:发送+草稿状态机(旧 MessagingOpsDirect.insertNewMessage 全链 +
 * writeDraftMessage 的直连收编,原 :app 特征测试 harness 同票退役,语义锁迁移至此)。
 *
 * 语义锚:
 *  - 单发 SMS:status=YET_TO_SEND(4)+read/seen=1+received=sent=retry_start=ts+
 *    sms_message_uri=telephony 行;1 条文本部件;清草稿(show_draft=0);
 *  - broadcast SMS(>1 收件人):镜像行 status=COMPLETE(1)@ts+1(destination 空格连接)+
 *    逐收件人 1:1 会话 get-or-create + 发送行(不刷源会话元数据);
 *  - MMS:占位行 protocol=1+subject+文本/附件 parts(width/height=0)@ts 取整秒;
 *    清草稿走有内容分支(show_draft=1 + snippet/preview)——旧 :1448-1444 逐字;
 *  - 草稿:status=DRAFT(3)+received=now+seen/read=0+文本部件;空文本 = 清除。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RoomMessageSendTest {

    private lateinit var database: BugleDatabase
    private lateinit var ops: SyncConversationOrchestrator
    private val sentTelephony = mutableListOf<TelephonySmsGateway.SentSmsInsert>()
    private val destroyedOrphans = mutableListOf<String>()
    private var telephonySeq = 0
    private val db get() = database.openHelper.writableDatabase

    @Before
    fun setUp() {
        val context = RuntimeEnvironment.getApplication() as Context
        database = BugleDatabase.create(context, "s9-send-${System.nanoTime()}")
        val gateway = object : TelephonySmsGateway by FakeTelephonyGateway() {
            private val threadIds = HashMap<String, Long>()
            override suspend fun getOrCreateThreadId(recipients: List<String>): Long {
                val key = recipients.sorted().joinToString("|")
                return threadIds.getOrPut(key) { 500L + threadIds.size }
            }

            /** broadcast 扇出的单收件人腿(同一合成映射)。 */
            override suspend fun getOrCreateThreadId(recipient: String): Long =
                getOrCreateThreadId(listOf(recipient))

            override suspend fun insertSentMessage(
                message: TelephonySmsGateway.SentSmsInsert,
            ): String {
                sentTelephony += message
                telephonySeq += 1
                return "content://sms/tele-$telephonySeq"
            }
        }
        ops = SyncConversationOrchestrator(
            database = database,
            gateway = gateway,
            simCountryForSub = { null },
            deleteOrphanAttachments = { destroyedOrphans.addAll(it) },
        )
    }

    @Test
    fun sendMessage_nonDefaultSmsApp_gateBlocksWithoutRows() = runTest {
        // S11/T11.3:非默认短信应用禁发——编排器早退不落行(无 telephony 镜像、无会话行)。
        val blocked = SyncConversationOrchestrator(
            database = database,
            gateway = object : TelephonySmsGateway by FakeTelephonyGateway() {},
            simCountryForSub = { null },
            defaultSmsAppGate = dev.bipinnatus.messaging.core.domain.DefaultSmsAppGate { false },
        )
        val conversationId = createConversation("+8610001")

        val subId = blocked.sendMessage(conversationId, "hello", subject = null,
            attachments = emptyList(), requestedSubId = -1)

        assertNull(subId)
        assertEquals(0, messageRows(conversationId).size)
        assertTrue(sentTelephony.isEmpty())
    }

    private suspend fun createConversation(vararg recipients: String): Long =
        ops.getOrCreateConversationFromRecipients(recipients.toList())!!

    private fun messageRows(conversationId: Long): List<List<Any?>> =
        db.query(
            "SELECT message_status, message_protocol, sms_message_uri, seen, read, " +
                "sender_id, self_id FROM messages WHERE conversation_id=? " +
                "ORDER BY _id",
            arrayOf(conversationId.toString()),
        ).use { c ->
            buildList {
                while (c.moveToNext()) {
                    add(listOf(c.getInt(0), c.getInt(1), c.getString(2), c.getInt(3),
                        c.getInt(4), c.getString(5), c.getString(6)))
                }
            }
        }

    private fun partCount(messageId: Long): Int =
        db.query("SELECT COUNT(*) FROM parts WHERE message_id=?", arrayOf(messageId.toString()))
            .use { it.moveToFirst(); it.getInt(0) }

    private fun conversationColumn(conversationId: Long, column: String): String? =
        db.query("SELECT $column FROM conversations WHERE _id=?", arrayOf(conversationId.toString()))
            .use { c -> if (c.moveToFirst()) (if (c.isNull(0)) null else c.getString(0)) else null }

    @Test
    fun sendMessageSingleSms_insertsSendingRow_clearsDraft_pokesSubId() = runTest {
        val conversationId = createConversation("+8610001")

        val subId = ops.sendMessage(conversationId, "hello", subject = null,
            attachments = emptyList(), requestedSubId = -1)

        assertEquals(-1, subId) // 默认 self 行 sub_id
        assertEquals(1, sentTelephony.size)
        assertEquals("+8610001", sentTelephony.single().destination)
        val rows = messageRows(conversationId)
        assertEquals(1, rows.size)
        val row = rows.single()
        assertEquals(4, row[0]) // YET_TO_SEND
        assertEquals(0, row[1]) // SMS
        assertEquals("content://sms/tele-1", row[2]) // telephony uri 回填
        assertEquals(1, row[3]) // seen
        assertEquals(1, row[4]) // read
        assertEquals(1, partCount(db.query(
            "SELECT _id FROM messages WHERE conversation_id=?", arrayOf(conversationId.toString()),
        ).use { it.moveToFirst(); it.getLong(0) }))
        assertEquals("0", conversationColumn(conversationId, "show_draft")) // 清草稿
        assertTrue((conversationColumn(conversationId, "sort_timestamp") ?: "0").toLong() > 0)
    }

    @Test
    fun sendMessageBroadcast_createsMirrorRow_andPerRecipientConversations() = runTest {
        val conversationId = createConversation("+8610001", "+8610002")

        val subId = ops.sendMessage(conversationId, "hi all", subject = null,
            attachments = emptyList(), requestedSubId = -1)

        assertEquals(-1, subId)
        assertEquals(3, sentTelephony.size) // 镜像 1 + 逐收件人 2
        assertEquals("+8610001 +8610002", sentTelephony[0].destination) // 空格连接
        assertEquals(0, sentTelephony[0].telephonyStatus) // STATUS_COMPLETE
        assertEquals(500L, sentTelephony[0].threadId) // 镜像行走源会话线程(fixture 合成值)
        // 3 条消息行:源会话镜像(SENT)+ 两个 1:1 新会话的发送行
        assertEquals(3, count("SELECT COUNT(*) FROM messages"))
        val mirror = messageRows(conversationId).single()
        assertEquals(1, mirror[0]) // COMPLETE
        assertEquals("+8610001", sentTelephony[1].destination) // 1:1 单收件人
        assertEquals("+8610002", sentTelephony[2].destination)
        assertEquals(3, count("SELECT COUNT(*) FROM conversations")) // 源 + 2 个新建 1:1
    }

    @Test
    fun sendMessageMms_placeholderRowAndPreservedAttachmentsInDraftClear() = runTest {
        val conversationId = createConversation("+8610001")

        val subId = ops.sendMessage(
            conversationId, "see pic", subject = "pic",
            attachments = listOf(OutgoingAttachment("content://scratch/1", "image/png")),
            requestedSubId = -1,
        )

        assertEquals(-1, subId)
        assertEquals(0, sentTelephony.size) // MMS 占位无 telephony 行
        val rows = messageRows(conversationId)
        assertEquals(1, rows.size)
        assertEquals(4, rows.single()[0]) // YET_TO_SEND
        assertEquals(1, rows.single()[1]) // MMS
        assertNull(rows.single()[2]) // 无 sms_message_uri
        val messageId = db.query(
            "SELECT _id FROM messages WHERE conversation_id=?", arrayOf(conversationId.toString()),
        ).use { it.moveToFirst(); it.getLong(0) }
        assertEquals(2, partCount(messageId)) // 文本 + 附件
        // 清草稿走有内容分支(旧 :1448-1444):show_draft=1 + snippet/preview
        assertEquals("1", conversationColumn(conversationId, "show_draft"))
        assertEquals("see pic", conversationColumn(conversationId, "draft_snippet_text"))
        assertEquals("content://scratch/1", conversationColumn(conversationId, "draft_preview_uri"))
        assertEquals(0, count("SELECT COUNT(*) FROM messages WHERE message_status=3"))
    }

    @Test
    fun writeDraft_createsDraftRow_andEmptyBodyClearsIt() = runTest {
        val conversationId = createConversation("+8610001")

        val draftId = ops.writeDraft(conversationId, "draft text")

        assertTrue(draftId != null)
        val rows = messageRows(conversationId)
        assertEquals(1, rows.size)
        assertEquals(3, rows.single()[0]) // DRAFT
        assertEquals(0, rows.single()[3]) // seen
        assertEquals(0, rows.single()[4]) // read
        assertEquals("1", conversationColumn(conversationId, "show_draft"))
        assertEquals("draft text", conversationColumn(conversationId, "draft_snippet_text"))

        // 空文本 = 旧 CLEAR 语义(删草稿行 + show_draft=0)
        val cleared = ops.writeDraft(conversationId, "")
        assertNull(cleared)
        assertEquals(0, messageRows(conversationId).size)
        assertEquals("0", conversationColumn(conversationId, "show_draft"))
        assertEquals("", conversationColumn(conversationId, "draft_snippet_text"))
    }

    @Test
    fun draftAttachmentsOrphanedOnSend_destroyCallbackFires() = runTest {
        // 升级遗留形态:草稿带附件部件(现代 writeDraft 不产,legacy 库存量)→ 发送后孤儿回收
        val conversationId = createConversation("+8610001")
        val values = android.content.ContentValues()
        values.put("conversation_id", conversationId)
        values.put("message_status", 3)
        values.put("message_protocol", 0)
        values.put("received_timestamp", 1L)
        val draftMessageId = db.insert(
            "messages", android.database.sqlite.SQLiteDatabase.CONFLICT_NONE, values,
        )
        insertRawPart(draftMessageId, conversationId, uri = "content://scratch/orphan")

        ops.sendMessage(conversationId, "hello", subject = null,
            attachments = emptyList(), requestedSubId = -1)

        assertEquals(listOf("content://scratch/orphan"), destroyedOrphans)
        assertEquals(0, count("SELECT COUNT(*) FROM messages WHERE message_status=3"))
    }

    /** OR-07:草稿 received_timestamp = now(旧 createDraftSmsMessage :716)。 */
    @Test
    fun writeDraft_receivedTimestampIsNow() = runTest {
        val conversationId = createConversation("+8610001")
        val before = System.currentTimeMillis()

        val draftId = ops.writeDraft(conversationId, "draft text")

        val after = System.currentTimeMillis()
        assertTrue(draftId != null)
        val received = db.query(
            "SELECT received_timestamp FROM messages WHERE _id=?",
            arrayOf(draftId.toString()),
        ).use {
            assertTrue(it.moveToFirst())
            it.getLong(0)
        }
        assertTrue("received = now", received in (before - 2_000L)..(after + 2_000L))
    }

    /** OR-07:会话缺失 → null,不落草稿行(旧 writeDraftMessage :412-417)。 */
    @Test
    fun writeDraft_missingConversation_returnsNull() = runTest {
        assertNull(ops.writeDraft(Long.MAX_VALUE, "draft text"))
        assertEquals(0, count("SELECT COUNT(*) FROM messages WHERE message_status=3"))
    }

    /**
     * OR-08:写新草稿时旧草稿的附件部件必须回收(旧 :1420-1438 孤儿附件腿):
     * 回调收到旧 uri,旧草稿行删除。
     */
    @Test
    fun writeDraft_orphanAttachmentsDestroyed() = runTest {
        val conversationId = createConversation("+8610001")
        val legacyDraft = android.content.ContentValues().apply {
            put("conversation_id", conversationId)
            put("message_status", 3)
            put("message_protocol", 0)
            put("received_timestamp", 1L)
        }
        val legacyDraftId = db.insert(
            "messages",
            android.database.sqlite.SQLiteDatabase.CONFLICT_NONE,
            legacyDraft,
        )
        insertRawPart(legacyDraftId, conversationId, uri = "content://scratch/orphan-draft")

        val newDraftId = ops.writeDraft(conversationId, "new draft")

        assertTrue(newDraftId != null && newDraftId != legacyDraftId)
        assertEquals(listOf("content://scratch/orphan-draft"), destroyedOrphans)
        assertEquals(0, count("SELECT COUNT(*) FROM messages WHERE _id=$legacyDraftId"))
    }

    private fun insertRawPart(messageId: Long, conversationId: Long, uri: String) {
        val values = android.content.ContentValues()
        values.put("message_id", messageId)
        values.put("conversation_id", conversationId)
        values.put("uri", uri)
        values.put("content_type", "image/png")
        values.put("width", 0)
        values.put("height", 0)
        db.insert("parts", android.database.sqlite.SQLiteDatabase.CONFLICT_NONE, values)
    }

    private fun count(sql: String): Int =
        db.query(sql).use { it.moveToFirst(); it.getInt(0) }
}
