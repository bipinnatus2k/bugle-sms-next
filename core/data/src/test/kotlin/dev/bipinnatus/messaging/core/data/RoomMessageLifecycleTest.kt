package dev.bipinnatus.messaging.core.data

import android.content.Context
import dev.bipinnatus.messaging.core.data.sync.SyncConversationOrchestrator
import dev.bipinnatus.messaging.core.data.sync.SyncParticipant
import dev.bipinnatus.messaging.core.domain.MessagingNotifier
import dev.bipinnatus.messaging.core.domain.TelephonySmsGateway
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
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
 *    RETRYING_MANUAL_DOWNLOAD(102);次用户恒拒绝(OR-12)。
 *
 * 用户可见面(旧 ConversationMessageView.java:322-350 + res/values/strings.xml:119-134):
 * 101 显示 "New MMS message to download"/"Tap to download";106 显示 "Couldn't download";
 * 选中态为 "Download or delete";107 显示 "Message expired or not available" 且不提供重试;
 * 次用户不显示下载入口。点击/选择下载 = RedownloadMmsAction(类注释 "manually start an
 * MMS download after failed or manual mms download"):canRedownloadMessage 只放行
 * 101/106 且非次用户,状态回 102、retry_start=now,并按消息 self 的订阅排水(这是
 * "返回 subId"的必要性),同时立即刷新通知以撤掉 heads-up。
 *
 * 票面 OR-12 是这些体验的测试投影:`101/106/100/107 + 次用户 → 仅 101/106 且非次用户
 * 回到 102;返回 subId`。票面没有"非默认订阅拒绝门"——返回该 sub 正是业务要求。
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

    /** OR-09:不存在的 id → 删除 no-op(无异常、无 telephony 删)。 */
    @Test
    fun deleteMessage_missingRow_noOp() = runTest {
        ops.deleteMessage(Long.MAX_VALUE)

        assertEquals(emptyList<String>(), deletedUris)
        assertEquals(0, count("SELECT COUNT(*) FROM messages"))
    }

    /** OR-10:MMS 重发 retry_start 秒取整,并返回消息 self 的 subId。 */
    @Test
    fun resendMms_roundsTimestamp_andReturnsSubId() = runTest {
        val conversationId = createConversation()
        val messageId = insertMessage(
            conversationId,
            defaultSelfId(),
            status = 8,
            protocol = 1,
            uri = null,
        )

        val subId = ops.resendMessage(messageId)

        assertEquals(-1, subId) // 默认 self 行的 sub_id
        assertEquals(4, messageStatus(messageId))
        val retryStart = db.query(
            "SELECT retry_start_timestamp FROM messages WHERE _id=?",
            arrayOf(messageId.toString()),
        ).use {
            assertTrue(it.moveToFirst())
            it.getLong(0)
        }
        assertTrue("retry_start = now", retryStart > 0)
        assertEquals("MMS 秒取整", 0L, retryStart % 1000L)
    }

    /** OR-11:状态 9(故障/紧急号终态)不可重发(旧 canResendMessage 只认 8)。 */
    @Test
    fun resendStatus9_notResendable() = runTest {
        val conversationId = createConversation()
        val messageId = insertMessage(
            conversationId,
            defaultSelfId(),
            status = 9,
            protocol = 0,
            uri = null,
        )

        assertNull(ops.resendMessage(messageId))
        assertEquals(9, messageStatus(messageId))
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

    /**
     * OR-12 状态门:仅 101(YET_TO_MANUAL_DOWNLOAD)/106(DOWNLOAD_FAILED)放行 → 102;
     * 100(COMPLETE)/107 等其他状态与缺行一律 null 早退、状态不动(旧
     * canRedownloadMessage :287-298 只认这两态)。
     */
    @Test
    fun redownloadMms_stateGates_onlyManualAndFailedRetry() = runTest {
        val conversationId = createConversation()
        val selfId = defaultSelfId()
        val manual = insertMessage(conversationId, selfId, status = 101, protocol = 1, uri = null)
        val failed = insertMessage(conversationId, selfId, status = 106, protocol = 1, uri = null)
        val complete = insertMessage(conversationId, selfId, status = 100, protocol = 1, uri = null)
        val other = insertMessage(conversationId, selfId, status = 107, protocol = 1, uri = null)

        assertEquals(-1, ops.redownloadMms(manual)) // 默认 self 行 sub_id
        assertEquals(102, messageStatus(manual))
        assertEquals(-1, ops.redownloadMms(failed))
        assertEquals(102, messageStatus(failed))

        assertNull("已完成(100)不可重下载", ops.redownloadMms(complete))
        assertEquals(100, messageStatus(complete))
        assertNull("其他状态(107)不可重下载", ops.redownloadMms(other))
        assertEquals(107, messageStatus(other))
        assertNull("缺行不可重下载", ops.redownloadMms(Long.MAX_VALUE))
    }

    /**
     * OR-12 次用户门:isSecondaryUser=true 时即使 101 也拒绝——状态不动、仓储不 poke;
     * 但 `MessageRepository.redownloadMms` 的通知刷新是无条件的(见仓储实现与
     * NotificationReceiver 的 S9/T3.4 注释),拒绝分支仍刷新消息/错误两面。
     */
    @Test
    fun redownloadMms_secondaryUser_rejected() = runTest {
        val conversationId = createConversation()
        val messageId = insertMessage(conversationId, defaultSelfId(), status = 101, protocol = 1, uri = null)
        val secondaryOps = SyncConversationOrchestrator(
            database = database,
            gateway = object : TelephonySmsGateway by FakeTelephonyGateway() {},
            simCountryForSub = { null },
            isSecondaryUser = { true },
        )
        val notifier = RecordingRedownloadNotifier()
        val pokes = mutableListOf<Int>()
        val repository = RoomMessageRepository(secondaryOps, database.conversationDao(), notifier) { pokes += it }

        repository.redownloadMms(messageId.toString())

        assertEquals("次用户不触发 poke", emptyList<Int>(), pokes)
        assertEquals(101, messageStatus(messageId)) // 状态不动
        assertEquals(1, notifier.messageRebuilds.size) // 无条件刷新,与是否放行无关
        assertEquals(1, notifier.errorRebuilds.size)
    }

    /**
     * 业务面:`RedownloadMmsAction` 用消息 self 的订阅排水(旧 :91-92
     * getSelfSubscriptionId),所以 106 行 sub=2 时必须返回 2,仓储才能 poke 到正确的
     * SIM;返回系统默认会让重试走错卡。拒绝分支(100/非法 id)不新增 poke,但通知仍
     * 无条件刷新(撤掉下载失败的 heads-up)。
     *
     * 同时锁定仓储的尾腿:`redownloadMms` 无论允许、拒绝(100)还是 messageId 非法,
     * 都无条件 `updateMessages` + `updateErrors`(旧 UPDATE_ALL,清 heads-up),poke
     * 只在编排器返回非 null 时发生。
     */
    @Test
    fun repositoryRedownloadMms_returnsSelfSubId_andPokesIt() = runTest {
        val conversationId = createConversation()
        val selfId2 = ops.getOrCreateParticipant(SyncParticipant.selfParticipant(2))
        val retryable = insertMessage(conversationId, selfId2, status = 106, protocol = 1, uri = null)
        val complete = insertMessage(conversationId, selfId2, status = 100, protocol = 1, uri = null)
        val notifier = RecordingRedownloadNotifier()
        val pokes = mutableListOf<Int>()
        val repository = RoomMessageRepository(ops, database.conversationDao(), notifier) { pokes += it }

        repository.redownloadMms(retryable.toString())

        assertEquals("非默认订阅原样返回并 poke", listOf(2), pokes)
        assertEquals(102, messageStatus(retryable))
        assertEquals(1, notifier.messageRebuilds.size)
        assertEquals(1, notifier.errorRebuilds.size)
        assertTrue(notifier.messageRebuilds.all { it.first.not() }) // silent=false

        repository.redownloadMms(complete.toString())

        assertEquals("拒绝不新增 poke", listOf(2), pokes)
        assertEquals(100, messageStatus(complete))
        assertEquals("拒绝也刷新消息通知", 2, notifier.messageRebuilds.size)
        assertEquals("拒绝也刷新错误通知", 2, notifier.errorRebuilds.size)

        repository.redownloadMms("not-a-number")

        assertEquals("非法 id 不 poke", listOf(2), pokes)
        assertEquals("非法 id 也刷新消息通知", 3, notifier.messageRebuilds.size)
        assertEquals("非法 id 也刷新错误通知", 3, notifier.errorRebuilds.size)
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

/** 重下载通知面记录替身:只实现 `MessageRepository.redownloadMms` 会触达的两条,其余意外调用即炸。 */
private class RecordingRedownloadNotifier : MessagingNotifier {

    val messageRebuilds = mutableListOf<Pair<Boolean, String?>>()
    val errorRebuilds = mutableListOf<Boolean>()

    override suspend fun updateMessages(silent: Boolean, conversationId: String?) {
        messageRebuilds += silent to conversationId
    }

    override suspend fun updateErrors(silent: Boolean) {
        errorRebuilds += silent
    }

    override suspend fun refreshAfterMarkRead(conversationId: String) =
        error("unexpected refreshAfterMarkRead")

    override suspend fun refreshAfterMarkAllSeen() = error("unexpected refreshAfterMarkAllSeen")

    override suspend fun deleteConversationChannel(conversationId: String) =
        error("unexpected deleteConversationChannel")
}
