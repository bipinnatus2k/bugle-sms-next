package dev.bipinnatus.messaging.core.data

import android.content.ContentValues
import android.content.Context
import dev.bipinnatus.messaging.core.data.sync.SyncConversationOrchestrator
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

/**
 * P3-5（OR-20..24）：会话元数据刷新语义（旧 BugleDatabaseOperations
 * :1191-1216 / :1227-1250 / :1308-1331 / :603-645）。
 *
 * - OR-20：snippet 多文本 part 以 lineSeparator 拼接；preview = 首个可预览附件；
 *   subject = messages.mms_subject。
 * - OR-21：auto-switch 三分支——入向 + 活跃消息 self 且订阅不同 → 切；消息 self slot=-1
 *   → 不写；消息 self 缺失 → 不切。
 * - OR-22：被拉黑发送者的最新消息即使 keepArchived=false 也保持归档。
 * - OR-23：latest_message_id 已匹配时不刷新（归档位不动）。
 * - OR-24：离开消息形态——latest==leaving 刷新、不等不刷、id<0 无条件刷新。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SyncConversationMetadataTest {

    private lateinit var context: Context
    private lateinit var db: BugleDatabase
    private lateinit var ops: SyncConversationOrchestrator
    private val dbRaw get() = db.openHelper.writableDatabase

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication() as Context
        db = BugleDatabase.create(context, "s16-meta-${System.nanoTime()}")
        ops = SyncConversationOrchestrator(
            database = db,
            gateway = FakeTelephonyGateway(),
            simCountryForSub = { null },
        )
    }

    @After
    fun tearDown() {
        db.close()
    }

    private fun insertParticipant(
        subId: Int,
        normalized: String,
        slotId: Int = 0,
        blocked: Boolean = false,
    ): Long = dbRaw.insert(
        "participants",
        0,
        ContentValues().apply {
            put("sub_id", subId)
            put("sim_slot_id", slotId)
            put("normalized_destination", normalized)
            put("send_destination", normalized)
            put("blocked", if (blocked) 1 else 0)
        },
    )

    private fun insertConversation(
        selfId: Long?,
        threadId: Long = 1L,
        archiveStatus: Int = 0,
        latestMessageId: Long? = null,
    ): Long = dbRaw.insert(
        "conversations",
        0,
        ContentValues().apply {
            put("sms_thread_id", threadId)
            put("sort_timestamp", 1L)
            put("current_self_id", selfId)
            put("archive_status", archiveStatus)
            if (latestMessageId != null) put("latest_message_id", latestMessageId)
        },
    )

    private fun insertMessage(
        conversationId: Long,
        senderId: Long?,
        selfId: Long?,
        status: Int = 100,
        received: Long = 1_000L,
        subject: String? = null,
    ): Long = dbRaw.insert(
        "messages",
        0,
        ContentValues().apply {
            put("conversation_id", conversationId)
            put("sender_id", senderId)
            put("self_id", selfId)
            put("message_status", status)
            put("message_protocol", 0)
            put("received_timestamp", received)
            put("sent_timestamp", received)
            put("mms_subject", subject)
        },
    )

    private fun insertTextPart(messageId: Long, conversationId: Long, text: String) {
        dbRaw.insert(
            "parts",
            0,
            ContentValues().apply {
                put("message_id", messageId)
                put("conversation_id", conversationId)
                put("text", text)
                put("content_type", "text/plain")
            },
        )
    }

    private fun insertAttachmentPart(
        messageId: Long,
        conversationId: Long,
        uri: String,
        contentType: String,
    ) {
        dbRaw.insert(
            "parts",
            0,
            ContentValues().apply {
                put("message_id", messageId)
                put("conversation_id", conversationId)
                put("uri", uri)
                put("content_type", contentType)
                put("width", -1)
                put("height", -1)
            },
        )
    }

    private fun conversationString(conversationId: Long, column: String): String? =
        dbRaw.query(
            "SELECT $column FROM conversations WHERE _id=?",
            arrayOf(conversationId.toString()),
        ).use { cursor ->
            if (cursor.moveToFirst() && !cursor.isNull(0)) cursor.getString(0) else null
        }

    private fun conversationLong(conversationId: Long, column: String): Long? =
        dbRaw.query(
            "SELECT $column FROM conversations WHERE _id=?",
            arrayOf(conversationId.toString()),
        ).use { cursor ->
            if (cursor.moveToFirst() && !cursor.isNull(0)) cursor.getLong(0) else null
        }

    @Test
    fun metadataRefresh_snippetPreviewSubject() = runTest {
        val self = insertParticipant(subId = 1, normalized = "self-1")
        val sender = insertParticipant(subId = -2, normalized = "+8610001")
        val conversationId = insertConversation(selfId = self)
        val messageId = insertMessage(
            conversationId,
            senderId = sender,
            selfId = self,
            received = 2_000L,
            subject = "主题",
        )
        insertTextPart(messageId, conversationId, "第一行")
        insertTextPart(messageId, conversationId, "第二行")
        insertAttachmentPart(messageId, conversationId, "content://img", "image/jpeg")
        insertAttachmentPart(messageId, conversationId, "content://audio", "audio/mp4")

        ops.refreshConversationMetadataInTransaction(conversationId, false, false)

        assertEquals(
            "snippet = 多文本 part 以系统行分隔符拼接",
            "第一行" + System.lineSeparator() + "第二行",
            conversationString(conversationId, "snippet_text"),
        )
        assertEquals("subject = mms_subject", "主题", conversationString(conversationId, "subject_text"))
        assertEquals("preview 取首个可预览附件", "image/jpeg", conversationString(conversationId, "preview_content_type"))
        assertEquals("content://img", conversationString(conversationId, "preview_uri"))
        assertEquals("latest 指向最新非草稿", messageId, conversationLong(conversationId, "latest_message_id"))
    }

    @Test
    fun metadataAutoSwitch_dbBranches() = runTest {
        // 1) 入向 + 消息 self 活跃且订阅不同 → 切到消息 self。
        val convSelf1 = insertParticipant(subId = 1, normalized = "self-1")
        val msgSelf1 = insertParticipant(subId = 2, normalized = "self-2", slotId = 0)
        val conv1 = insertConversation(selfId = convSelf1, threadId = 11L)
        val msg1 = insertMessage(conv1, senderId = msgSelf1, selfId = msgSelf1, received = 1_000L)

        ops.updateConversationMetadataInTransaction(conv1, msg1, 1_000L, false, shouldAutoSwitchSelfId = true)
        assertEquals("订阅不同 → 切换", msgSelf1, conversationLong(conv1, "current_self_id"))

        // 2) 消息 self slot=-1（未活跃）→ 不写。
        val convSelf2 = insertParticipant(subId = 1, normalized = "self-3")
        val msgSelf2 = insertParticipant(subId = 2, normalized = "self-4", slotId = -1)
        val conv2 = insertConversation(selfId = convSelf2, threadId = 12L)
        val msg2 = insertMessage(conv2, senderId = msgSelf2, selfId = msgSelf2, received = 2_000L)

        ops.updateConversationMetadataInTransaction(conv2, msg2, 2_000L, false, shouldAutoSwitchSelfId = true)
        assertEquals("slot=-1 → 不切换", convSelf2, conversationLong(conv2, "current_self_id"))

        // 3) 消息 self 缺失（self_id NULL）→ 不切。
        val convSelf3 = insertParticipant(subId = 1, normalized = "self-5")
        val conv3 = insertConversation(selfId = convSelf3, threadId = 13L)
        val msg3 = insertMessage(conv3, senderId = convSelf3, selfId = null, received = 3_000L)

        ops.updateConversationMetadataInTransaction(conv3, msg3, 3_000L, false, shouldAutoSwitchSelfId = true)
        assertEquals("self 缺失 → 不切换", convSelf3, conversationLong(conv3, "current_self_id"))
    }

    @Test
    fun metadataBlockedSender_keepsArchive() = runTest {
        val self = insertParticipant(subId = 1, normalized = "self-1")
        val blockedSender = insertParticipant(subId = -2, normalized = "+8610001", blocked = true)
        val conversationId = insertConversation(selfId = self, archiveStatus = 1)
        val messageId = insertMessage(conversationId, senderId = blockedSender, selfId = self, received = 1_000L)

        ops.refreshConversationMetadataInTransaction(conversationId, false, keepArchived = false)

        assertEquals("被拉黑发送者 → 归档保持", 1L, conversationLong(conversationId, "archive_status"))
        assertEquals(messageId, conversationLong(conversationId, "latest_message_id"))

        // 对照：未拉黑 sender + keepArchived=false → 取消归档。
        val sender2 = insertParticipant(subId = -2, normalized = "+8610002")
        val conv2 = insertConversation(selfId = self, threadId = 2L, archiveStatus = 1)
        val msg2 = insertMessage(conv2, senderId = sender2, selfId = self, received = 1_000L)

        ops.refreshConversationMetadataInTransaction(conv2, false, keepArchived = false)

        assertEquals("未拉黑 → keepArchived=false 取消归档", 0L, conversationLong(conv2, "archive_status"))
    }

    @Test
    fun maybeRefresh_unchanged_doesNotWrite() = runTest {
        val self = insertParticipant(subId = 1, normalized = "self-1")
        val sender = insertParticipant(subId = -2, normalized = "+8610001")
        val conversationId = insertConversation(selfId = self, archiveStatus = 1)
        val messageId = insertMessage(conversationId, senderId = sender, selfId = self, received = 1_000L)
        // 预置 latest 已匹配 + 归档位 1。
        dbRaw.execSQL(
            "UPDATE conversations SET latest_message_id=? WHERE _id=?",
            arrayOf(messageId.toString(), conversationId.toString()),
        )

        ops.maybeRefreshConversationMetadataInTransaction(conversationId, false, keepArchived = false)

        assertEquals("latest 已匹配 → 不刷新（归档仍 1）", 1L, conversationLong(conversationId, "archive_status"))
        assertEquals(messageId, conversationLong(conversationId, "latest_message_id"))

        // 出现更新行 → 刷新：latest 指向新行、归档取消。
        val newer = insertMessage(conversationId, senderId = sender, selfId = self, received = 2_000L)
        ops.maybeRefreshConversationMetadataInTransaction(conversationId, false, keepArchived = false)

        assertEquals(newer, conversationLong(conversationId, "latest_message_id"))
        assertEquals(0L, conversationLong(conversationId, "archive_status"))
    }

    @Test
    fun maybeRefreshForLeavingMessage_equalityGate() = runTest {
        val self = insertParticipant(subId = 1, normalized = "self-1")
        val sender = insertParticipant(subId = -2, normalized = "+8610001")
        val conversationId = insertConversation(selfId = self)
        val leaving = insertMessage(conversationId, senderId = sender, selfId = self, received = 1_000L)
        val newer = insertMessage(conversationId, senderId = sender, selfId = self, received = 2_000L)
        dbRaw.execSQL(
            "UPDATE conversations SET latest_message_id=? WHERE _id=?",
            arrayOf(leaving.toString(), conversationId.toString()),
        )

        // latest == leaving → 刷新到更新的剩余行。
        assertTrue(
            ops.maybeRefreshConversationMetadataForLeavingMessageInTransaction(
                conversationId,
                leaving,
                false,
                false,
            ),
        )
        assertEquals(newer, conversationLong(conversationId, "latest_message_id"))

        // latest != leaving → 不刷。
        dbRaw.execSQL(
            "UPDATE conversations SET latest_message_id=? WHERE _id=?",
            arrayOf(leaving.toString(), conversationId.toString()),
        )
        assertTrue(
            !ops.maybeRefreshConversationMetadataForLeavingMessageInTransaction(
                conversationId,
                newer,
                false,
                false,
            ),
        )
        assertEquals("不等 → latest 不动", leaving, conversationLong(conversationId, "latest_message_id"))

        // id < 0 → 无条件刷新（回退到当前最新行）。
        assertTrue(
            ops.maybeRefreshConversationMetadataForLeavingMessageInTransaction(
                conversationId,
                -1L,
                false,
                false,
            ),
        )
        assertEquals(newer, conversationLong(conversationId, "latest_message_id"))
    }

    @Test
    fun conversationTelephonyMessageUris_skipsNull() = runTest {
        val self = insertParticipant(subId = 1, normalized = "self-1")
        val conversationId = insertConversation(selfId = self)
        insertMessage(conversationId, senderId = null, selfId = self, received = 1_000L).also {
            dbRaw.execSQL(
                "UPDATE messages SET sms_message_uri='content://sms/1' WHERE _id=?",
                arrayOf(it.toString()),
            )
        }
        insertMessage(conversationId, senderId = null, selfId = self, received = 2_000L)
        insertMessage(conversationId, senderId = null, selfId = self, received = 3_000L).also {
            dbRaw.execSQL(
                "UPDATE messages SET sms_message_uri='content://sms/3' WHERE _id=?",
                arrayOf(it.toString()),
            )
        }

        val uris = ops.conversationTelephonyMessageUris(conversationId)

        assertEquals("只返回非空 uri", listOf("content://sms/1", "content://sms/3"), uris)
    }
}
