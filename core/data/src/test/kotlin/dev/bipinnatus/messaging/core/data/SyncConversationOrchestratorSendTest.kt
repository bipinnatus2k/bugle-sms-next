package dev.bipinnatus.messaging.core.data

import android.content.Context
import dev.bipinnatus.messaging.core.data.sync.SyncConversationOrchestrator
import dev.bipinnatus.messaging.core.domain.TelephonySmsGateway
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * S16/D3:外部 `ACTION_RESPOND_VIA_MESSAGE` 的“仅收件人”路径必须尊重显式 subId。
 *
 * 修复前 `sendMessageToRecipients` 末尾传 `requestedSubId = DEFAULT_SELF_SUB_ID`，新建
 * 会话的 `current_self_id` 是默认 self(-1)，发送链回落到系统默认订阅；双卡下会从错误
 * SIM 发出。修复后显式 subId 透传为 `requestedSubId`，消息行 `self_id` 的 sub = 2。
 *
 * Phase 3 追加(OR-04/05/06):
 *  - OR-04 无收件人:`sendMessage` 在会话参与者为空时 null 早退、不落消息行、不碰 telephony;
 *  - OR-05 broadcast 扇出隔离:单个收件人的 telephony 入库失败(接口的 null 失败信号)或
 *    线程解析抛 IAE,只跳过该收件人——镜像行与其余收件人的发送行照常落;
 *  - OR-06 `forceMms` + 空主题:仍写 protocol=1/status=4 的占位行(read/seen=1、时间戳取整),
 *    并清掉草稿行。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SyncConversationOrchestratorSendTest {

    private lateinit var db: BugleDatabase
    private lateinit var gateway: ScriptedTelephonyGateway
    private lateinit var ops: SyncConversationOrchestrator

    @Before
    fun setUp() {
        val context = RuntimeEnvironment.getApplication() as Context
        db = BugleDatabase.create(context, "s16-send-sub-${System.nanoTime()}")
        gateway = ScriptedTelephonyGateway()
        ops = SyncConversationOrchestrator(
            database = db,
            gateway = gateway,
            simCountryForSub = { null },
            defaultSmsSubscriptionId = { 1 }, // 系统默认 = 1；请求 = 2
        )
    }

    @After
    fun tearDown() {
        db.close()
    }

    private fun sendingSelfSubId(): Int =
        db.openHelper.writableDatabase.query(
            "SELECT p.sub_id FROM messages m JOIN participants p ON m.self_id = p._id " +
                "WHERE m.message_status = 4",
        ).use { c ->
            assertEquals("应恰好一条 YET_TO_SEND 行", 1, c.count)
            c.moveToFirst()
            c.getInt(0)
        }

    @Test
    fun sendMessageToRecipients_explicitSubId_sendsOnThatSubscription() = runTest {
        val returned = ops.sendMessageToRecipients(
            recipientsJoined = "+15550001111",
            body = "quick reply",
            subject = null,
            subId = 2,
        )

        assertEquals("返回 dispatch 所需的 subId", 2, returned)
        assertEquals("消息行的 self 必须绑定请求订阅，而非系统默认 1", 2, sendingSelfSubId())
    }

    // -----------------------------------------------------------------------
    // OR-04:收件人为空 → null 早退、不落行
    // -----------------------------------------------------------------------

    /**
     * 会话参与者为空的构造面:`getOrCreateConversationFromRecipients(emptyList())` 经公开
     * 发送链入口建出零参与者会话(createConversationInTransaction 只挂传入的参与者)。
     * 随后 `sendMessage` 在 `recipientsForConversation` 空时返回 null(旧 :79-82 早退)——
     * 不写 message 行,也不调 telephony。
     */
    @Test
    fun sendMessage_noRecipients_returnsNullAndWritesNothing() = runTest {
        val conversationId = ops.getOrCreateConversationFromRecipients(emptyList())!!
        assertEquals(
            "夹具前提:会话存在但没有任何参与者",
            0,
            count("SELECT COUNT(*) FROM conversation_participants WHERE conversation_id=$conversationId"),
        )

        val returned = ops.sendMessage(
            conversationId = conversationId,
            body = "hello",
            subject = null,
            attachments = emptyList(),
            requestedSubId = 1,
        )

        assertNull("无收件人 → null 早退", returned)
        assertEquals("不得落消息行", 0, count("SELECT COUNT(*) FROM messages"))
        assertTrue("不得触达 telephony", gateway.inserted.isEmpty())
    }

    // -----------------------------------------------------------------------
    // OR-05:broadcast 单收件人失败隔离
    // -----------------------------------------------------------------------

    /**
     * 镜像行先落(status=1,telephony destination 为空格连接的全收件人);逐收件人扇出
     * 时第 1 个收件人的 `insertSentMessage` 返回 null(接口的失败信号,编排器按旧
     * `insertSendingSmsMessage` 的"telephony 失败 = null"跳过该行),第 2 个照常落
     * status=4。断言失败一路只留下已建的 1:1 会话、没有消息行,整体发送不中断。
     */
    @Test
    fun broadcastRecipientInsertFailure_isolated() = runTest {
        val first = "+15550001111"
        val second = "+15550002222"
        val conversationId = ops.getOrCreateConversationFromRecipients(listOf(first, second))!!
        gateway.threadIds[first] = 501L
        gateway.threadIds[second] = 502L
        gateway.failInsertDestinations += first

        val returned = ops.sendMessage(
            conversationId = conversationId,
            body = "hi all",
            subject = null,
            attachments = emptyList(),
            requestedSubId = 1,
        )

        assertEquals("单收件人 telephony 失败不得中断整体发送", 1, returned)
        assertEquals("镜像行 1", 1, count("SELECT COUNT(*) FROM messages WHERE message_status=1"))
        assertEquals("成功收件人的发送行 1", 1, count("SELECT COUNT(*) FROM messages WHERE message_status=4"))
        assertEquals("总行数 = 镜像 + 成功一路", 2, count("SELECT COUNT(*) FROM messages"))

        // 镜像 1 次 + 逐收件人 2 次(失败一路也确已尝试 telephony)
        assertEquals(3, gateway.inserted.size)
        val mirror = gateway.inserted.first()
        assertEquals(setOf(first, second), mirror.destination.split(" ").toSet())
        assertEquals(0, mirror.telephonyStatus) // 旧 :242 Telephony.Sms.STATUS_COMPLETE
        assertEquals(setOf(first, second), gateway.inserted.drop(1).map { it.destination }.toSet())

        // 失败一路:1:1 会话已建(线程解析先于 telephony 入库),但没有任何消息行
        assertEquals("失败收件人不得落消息行", 0, messagesInThread(501L))
        assertEquals("成功收件人落唯一发送行", 1, messagesInThread(502L))
    }

    /**
     * 工单 OR-05 的线程腿:第 1 个收件人的 `getOrCreateThreadId` 抛 IAE(旧
     * getOrCreateSmsThreadId 的 IAE 腿),编排器在会话创建前吞掉并跳过该收件人;镜像行与
     * 第 2 个收件人的发送行照常落,整体返回 subId。
     */
    @Test
    fun broadcastThreadResolutionFailure_isolated() = runTest {
        val first = "+15550001111"
        val second = "+15550002222"
        val conversationId = ops.getOrCreateConversationFromRecipients(listOf(first, second))!!
        gateway.threadIds[second] = 502L
        gateway.failThreadRecipients += first

        val returned = ops.sendMessage(
            conversationId = conversationId,
            body = "hi all",
            subject = null,
            attachments = emptyList(),
            requestedSubId = 1,
        )

        assertEquals("线程解析失败不得中断整体发送", 1, returned)
        assertEquals("镜像行 1", 1, count("SELECT COUNT(*) FROM messages WHERE message_status=1"))
        assertEquals("发送行 1", 1, count("SELECT COUNT(*) FROM messages WHERE message_status=4"))
        // 失败一路在会话创建前就退出:没有 501 线程会话;镜像 + 第 2 个收件人各一次 telephony
        assertEquals(0, count("SELECT COUNT(*) FROM conversations WHERE sms_thread_id=501"))
        assertEquals(1, count("SELECT COUNT(*) FROM conversations WHERE sms_thread_id=502"))
        assertEquals(2, gateway.inserted.size)
        assertEquals(second, gateway.inserted.drop(1).single().destination)
        assertEquals(1, messagesInThread(502L))
    }

    // -----------------------------------------------------------------------
    // OR-06:forceMms 空主题 → 占位 MMS 行 + 清草稿
    // -----------------------------------------------------------------------

    /**
     * `forceMms=true` 绕过 SMS 分流(主题可空),占位行 protocol=1、status=4(旧 :107-109);
     * 行写入列集带 read/seen=1、received=sent=retry_start=取整秒时间戳,无 telephony 腿。
     * `clearDraftToPlaceholder` 清掉 status=3 草稿行,正文非空 → show_draft=1 且
     * draft_snippet_text/sort_timestamp 取占位行(旧 :1448-1456)。
     */
    @Test
    fun forceMmsEmptySubject_writesPlaceholderAndClearsDraft() = runTest {
        val conversationId = ops.getOrCreateConversationFromRecipients(listOf("+15550001111"))!!
        val draftId = ops.writeDraft(conversationId, "draft text")
        assertNotNull("夹具前提:草稿行已写入", draftId)
        assertEquals(1, count("SELECT COUNT(*) FROM messages WHERE message_status=3"))

        val returned = ops.sendMessage(
            conversationId = conversationId,
            body = "see this",
            subject = null,
            attachments = emptyList(),
            requestedSubId = 1,
            forceMms = true,
        )

        assertEquals(1, returned)
        val placeholder = placeholderMmsRow(conversationId)
        assertEquals("MMS 协议", 1, placeholder.protocol)
        assertEquals("YET_TO_SEND", 4, placeholder.status)
        assertEquals("read=1", 1, placeholder.read)
        assertEquals("seen=1", 1, placeholder.seen)
        assertEquals("时间戳取整秒", 0L, placeholder.received % 1000)
        assertEquals("received == sent", placeholder.received, placeholder.sent)
        assertEquals("received == retry_start", placeholder.received, placeholder.retryStart)
        assertNull("空主题不落 subject", placeholder.subject)
        assertNull("MMS 占位无 telephony uri", placeholder.smsUri)
        assertTrue("MMS 占位无 telephony 腿", gateway.inserted.isEmpty())
        // 占位行的 self 绑定请求订阅 1(self_id 是字符串列,join participants 取值)
        assertEquals(1, placeholderSelfSubId(conversationId))

        // 清草稿:status=3 行及其文本部件消失
        assertEquals(0, count("SELECT COUNT(*) FROM messages WHERE message_status=3"))
        assertEquals(0, count("SELECT COUNT(*) FROM parts WHERE text='draft text'"))
        // 有内容分支:show_draft=1 + draft_snippet_text/sort_timestamp 跟随占位行
        assertEquals("1", conversationColumn(conversationId, "show_draft"))
        assertEquals("see this", conversationColumn(conversationId, "draft_snippet_text"))
        assertNull(conversationColumn(conversationId, "draft_subject_text"))
        assertEquals(placeholder.received.toString(), conversationColumn(conversationId, "sort_timestamp"))
    }

    // -----------------------------------------------------------------------
    // helpers
    // -----------------------------------------------------------------------

    private fun count(sql: String): Int =
        db.openHelper.writableDatabase.query(sql).use { c ->
            assertTrue("查询应有行: $sql", c.moveToFirst())
            c.getInt(0)
        }

    private fun messagesInThread(threadId: Long): Int = count(
        "SELECT COUNT(*) FROM messages m JOIN conversations c ON m.conversation_id=c._id " +
            "WHERE c.sms_thread_id=$threadId",
    )

    private fun conversationColumn(conversationId: Long, column: String): String? =
        db.openHelper.writableDatabase.query(
            "SELECT $column FROM conversations WHERE _id=?",
            arrayOf(conversationId.toString()),
        ).use { c -> if (c.moveToFirst()) (if (c.isNull(0)) null else c.getString(0)) else null }

    private fun placeholderMmsRow(conversationId: Long): PlaceholderMmsRow =
        db.openHelper.writableDatabase.query(
            "SELECT message_protocol, message_status, read, seen, received_timestamp, " +
                "sent_timestamp, retry_start_timestamp, mms_subject, sms_message_uri " +
                "FROM messages WHERE conversation_id=? AND message_status=4",
            arrayOf(conversationId.toString()),
        ).use { c ->
            assertTrue("应存在 status=4 的占位 MMS 行", c.moveToFirst())
            PlaceholderMmsRow(
                protocol = c.getInt(0),
                status = c.getInt(1),
                read = c.getInt(2),
                seen = c.getInt(3),
                received = c.getLong(4),
                sent = c.getLong(5),
                retryStart = c.getLong(6),
                subject = if (c.isNull(7)) null else c.getString(7),
                smsUri = if (c.isNull(8)) null else c.getString(8),
            )
        }

    private fun placeholderSelfSubId(conversationId: Long): Int =
        db.openHelper.writableDatabase.query(
            "SELECT p.sub_id FROM messages m JOIN participants p ON m.self_id = p._id " +
                "WHERE m.conversation_id=? AND m.message_status=4",
            arrayOf(conversationId.toString()),
        ).use { c ->
            assertTrue("占位行应绑定 self 参与者", c.moveToFirst())
            c.getInt(0)
        }
}

/** OR-06 占位 MMS 行快照(仅本测试消费的列)。 */
private data class PlaceholderMmsRow(
    val protocol: Int,
    val status: Int,
    val read: Int,
    val seen: Int,
    val received: Long,
    val sent: Long,
    val retryStart: Long,
    val subject: String?,
    val smsUri: String?,
)

/**
 * 发送链测试网关:在 [FakeTelephonyGateway] 的读面之上提供三段可脚本面——
 *  - [threadIds]:逐收件人 1:1 线程(broadcast 扇出);
 *  - [failThreadRecipients]:线程解析抛 IAE(旧 getOrCreateSmsThreadId 的 IAE 腿);
 *  - [failInsertDestinations]:按 destination 让 `insertSentMessage` 返回 null(接口的
 *    telephony 入库失败信号,编排器据此跳过该收件人)。
 * 其余接口方法委托给 fake 的默认(读面空集、写面 UnsupportedOperationException)。
 */
private class ScriptedTelephonyGateway : TelephonySmsGateway by FakeTelephonyGateway() {

    /** 每次 `insertSentMessage` 的入参(镜像 1 次 + 逐收件人各 1 次)。 */
    val inserted = mutableListOf<TelephonySmsGateway.SentSmsInsert>()

    /** 按 destination 脚本化 telephony 入库失败(= null)。 */
    val failInsertDestinations = mutableSetOf<String>()

    /** 按收件人脚本化线程解析抛 IAE。 */
    val failThreadRecipients = mutableSetOf<String>()

    /** 逐收件人 1:1 线程映射(seed 后由 fake 原样返回)。 */
    val threadIds = mutableMapOf<String, Long>()

    /** 会话创建入口(多收件人/空列表)的线程 id;每个用例只建一个源会话。 */
    var multiRecipientThreadId: Long = 400L

    override suspend fun getOrCreateThreadId(recipients: List<String>): Long =
        multiRecipientThreadId

    override suspend fun getOrCreateThreadId(recipient: String): Long {
        if (recipient in failThreadRecipients) {
            throw IllegalArgumentException("scripted thread failure: $recipient")
        }
        return threadIds.getOrPut(recipient) { 500L + threadIds.size + 1 }
    }

    override suspend fun insertSentMessage(
        message: TelephonySmsGateway.SentSmsInsert,
    ): String? {
        inserted += message
        if (message.destination in failInsertDestinations) return null
        return "content://sms/tele-${inserted.size}"
    }
}
