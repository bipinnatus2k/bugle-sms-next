package dev.bipinnatus.messaging.core.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import dev.bipinnatus.messaging.core.data.datastore.MessagingDataStore
import dev.bipinnatus.messaging.core.data.entity.MessageEntity
import dev.bipinnatus.messaging.core.domain.MessageState
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * S6/C2 loop 特征镜像:对照 :app 的 `SyncLoopCharacterizationTest.java`(C1,权威裁判)
 * 六场景,在 :core:data 以 [RoomSyncService] + **真实 [TelephonySmsGatewayImpl] +
 * FakeTelephonyProvider 副本**(与 C1 同构:legacy 手拼选择子原样跑在替身 provider 上)
 * 复刻,并覆盖 C2 的 MMS 侧:
 *
 * | C1 场景(:app) | 本类测试 |
 * |---|---|
 * | firstRunHistoryBatchImportsRemoteAndAdvancesBothWatermarks | firstRun_importsSmsAndMmsWithFullOrchestration(SMS+MMS 各一,断言会话/参与者/parts/MMS 专有列) |
 * | deleteConvergenceRemovesLocalRowThenEmptiedConversation | deleteConvergence_removesLocalRowThenEmptiedConversation |
 * | incrementalSyncPullsOnlyNewWindowKeepsFullSyncWatermark | incrementalSync_pullsOnlyNewWindow_keepsFullWatermark |
 * | repeatScanOverSyncedWindowIsIdempotent | repeatScan_isIdempotent |
 * | dirtyBatchIsRedoneWithoutAdvancingWatermark | dirtyBatch_redoneWithoutAdvancingWatermarkByDirtyRound |
 * | failedSyncThrottlesBothWatermarksAndClosesBatch | failedSync_throttlesBothWatermarks |
 *
 * C2 追加:MMS 本地行不被误删回归(勘记 1:本地 `sms_message_uri NOT NULL` 命中 MMS 行,
 * 远端 MMS 存在 → 重扫不删)、群发 MMS 发件人解析(addr 表)、无部件 MMS 补 empty part
 * (MmsUtils.java:1531-1533)。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RoomSyncServiceLoopTest {

    companion object {
        private val T_FULL = 1_000_000L   // 首次(全量)同步 start/upper bound
        private val T_INC = 2_000_000L    // 第二次(增量)同步界
        private const val THREAD_ID = 100L
        private const val REMOTE_NUMBER = "+15550001111"
    }

    private lateinit var context: Context
    private lateinit var db: BugleDatabase
    private lateinit var dataStore: MessagingDataStore
    private lateinit var gateway: TelephonySmsGatewayImpl
    private lateinit var service: RoomSyncService
    private lateinit var clock: MutableClock
    private lateinit var smsProvider: FakeTelephonyProvider
    private lateinit var mmsProvider: FakeTelephonyProvider
    private lateinit var threadsProvider: FakeTelephonyProvider

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication() as Context
        smsProvider = FakeTelephonyProvider.create("sms")
        mmsProvider = FakeTelephonyProvider.create("mms")
        threadsProvider = FakeTelephonyProvider.create("mms-sms")
        seedThread(THREAD_ID, listOf(1L to REMOTE_NUMBER))
        db = BugleDatabase.create(context, "s6c2-loop-${System.nanoTime()}")
        dataStore = MessagingDataStore.create(context)
        clock = MutableClock(10_000L)
        gateway = TelephonySmsGatewayImpl(context)
        service = RoomSyncService(gateway, db, dataStore, clock)
    }

    @After
    fun tearDown() {
        db.close()
    }

    // ------------------------------------------------------------------
    // C1 场景 1(扩充 MMS):首启全量,SMS+MMS 各一,会话/参与者/parts/专有列齐备
    // ------------------------------------------------------------------

    @Test
    fun firstRun_importsSmsAndMmsWithFullOrchestration() = runBlocking {
        seedRemoteSms(id = 1L, dateMillis = 900_000L, type = 1)
        // MMS:date 秒(950s = 950_000ms);主题按 legacy 存储形态(UTF-8 字节以 ISO_8859_1
        // 落列,"♥" = E2 99 A5)→ sub_cs=106(utf-8)解码还原;exp 秒。
        seedRemoteMms(
            id = 2L, dateSeconds = 950L, msgBox = 1, mType = 132,
            subject = "â\u0099\u00A5", subjectCharset = 106,
            priority = 15, expirySeconds = 3600L, responseStatus = 0, retrieveStatus = 129,
            contentLocation = "http://mms.example/2", transactionId = "txn-2", messageSize = 0L,
        )
        seedMmsPart(partId = 11, messageId = 2, charset = 0, contentType = "text/plain", text = "hello")
        seedMmsPart(partId = 12, messageId = 2, charset = 0, contentType = "image/jpeg")

        val result = service.sync(full = true, startTimestamp = T_FULL)

        assertTrue(result.started)
        assertEquals(1, result.smsAdded)
        assertEquals("MMS 归并流导入(C2)", 1, result.mmsAdded)
        assertEquals(1, result.batches)
        assertEquals(T_FULL, dataStore.getLastSyncTimestamp())
        assertEquals("全量完成 → 全量节流水位(Action.java:449-452)", T_FULL, dataStore.getLastFullSyncTimestamp())

        // ---- 会话(单会话承载两消息;去规范化元数据 = 最新消息,即 MMS)----
        val conversation = queryRow(
            "SELECT _id, name, sms_thread_id, participant_count, sort_timestamp, latest_message_id, " +
                "snippet_text, subject_text, archive_status, include_email_addr FROM conversations",
        )!!
        assertEquals(THREAD_ID, conversation.long("sms_thread_id"))
        assertEquals(1, conversation.int("participant_count"))
        assertEquals("sort = 最新消息时刻(MMS 950_000)", 950_000L, conversation.long("sort_timestamp"))
        assertEquals("snippet = 最新消息(纯文本部件拼接)", "hello", conversation.string("snippet_text"))
        assertEquals("subject_text = mms_subject", "♥", conversation.string("subject_text"))
        assertEquals(0, conversation.int("archive_status"))
        assertEquals(0, conversation.int("include_email_addr"))

        // ---- 参与者:默认 self(sub_id=-1,onCreate 种子行)+ 发件人(-2,规范化地址)----
        val self = queryRow("SELECT _id FROM participants WHERE sub_id = -1")!!
        val sender = queryRow(
            "SELECT _id, normalized_destination, send_destination, sim_slot_id " +
                "FROM participants WHERE sub_id = -2",
        )!!
        assertEquals(REMOTE_NUMBER, sender.string("normalized_destination"))
        assertEquals(-1, sender.int("sim_slot_id"))
        assertEquals("会话名单只挂线程收件人(self 仅作 current_self_id)", 1, countRows("conversation_participants"))
        assertEquals(
            sender.long("_id"),
            queryLong("SELECT participant_id FROM conversation_participants"),
        )
        assertEquals(
            "会话 current_self_id = 默认 self(selfId 以字符串落列)",
            self.long("_id"),
            queryRow("SELECT current_self_id FROM conversations")!!
                .string("current_self_id")!!.toLong(),
        )
        assertEquals(
            "单人会话名 = 参与者显示名(generateConversationName;显示名经 formatForDisplay 本地相关,与库内 display 对齐断言)",
            queryRow("SELECT display_destination FROM participants WHERE sub_id = -2")!!
                .string("display_destination"),
            conversation.string("name"),
        )

        // ---- SMS 消息行 + 一条 text part ----
        val sms = queryRow(
            "SELECT m._id, m.conversation_id, m.sender_id, m.self_id, m.message_protocol, " +
                "m.message_status, m.received_timestamp, m.sent_timestamp FROM messages m " +
                "WHERE m.sms_message_uri = 'content://sms/1'",
        )!!
        assertEquals(0, sms.int("message_protocol"))
        assertEquals(
            MessageState.INCOMING_COMPLETE.toLegacyValue(),
            sms.int("message_status"),
        )
        assertEquals(conversation.long("_id"), sms.long("conversation_id"))
        assertEquals(sender.long("_id"), sms.long("sender_id"))
        assertEquals(self.long("_id"), sms.long("self_id"))
        assertEquals(900_000L, sms.long("received_timestamp"))
        assertEquals(
            "text part(contentType text/plain,uri 空,MessageData.createSmsMessage 语义)",
            1,
            countRows("parts", "message_id = ${sms.long("_id")} AND content_type = 'text/plain' AND uri IS NULL AND text = 'sync 1'"),
        )

        // ---- MMS 消息行(专有列)+ parts(text/media,SMIL 过滤)----
        val mms = queryRow(
            "SELECT m._id, m.conversation_id, m.sender_id, m.message_protocol, m.message_status, " +
                "m.mms_subject, m.mms_expiry, m.sms_priority, m.raw_status, m.mms_content_location, " +
                "m.mms_transaction_id, m.received_timestamp, m.sent_timestamp " +
                "FROM messages m WHERE m.sms_message_uri = 'content://mms/2'",
        )!!
        assertEquals(conversation.long("_id"), mms.long("conversation_id"))
        assertEquals(sender.long("_id"), mms.long("sender_id"))
        assertEquals(1, mms.int("message_protocol"))
        assertEquals("入向非通知 → INCOMING_COMPLETE(bugleStatusForMms)", 100, mms.int("message_status"))
        assertEquals("主题解码:MmsMessage.load :336-345(ISO_8859_1 → sub_cs)", "♥", mms.string("mms_subject"))
        assertEquals("expiry 秒×1000(DatabaseMessages.java:358)", 3_600_000L, mms.long("mms_expiry"))
        assertEquals(15, mms.int("sms_priority"))
        assertEquals("入向 raw = responseStatus(MmsUtils.java:1514-1515 旧实现原样)", 0, mms.int("raw_status"))
        assertEquals("http://mms.example/2", mms.string("mms_content_location"))
        assertEquals("txn-2", mms.string("mms_transaction_id"))
        assertEquals(950_000L, mms.long("received_timestamp"))
        assertEquals("latest_message_id = 最新消息(MMS)", mms.long("_id"), conversation.long("latest_message_id"))
        assertEquals(
            "text part:chset 解码 + contentType 恒 text/plain(createMmsMessagePart)",
            1,
            countRows("parts", "message_id = ${mms.long("_id")} AND content_type = 'text/plain' AND text = 'hello' AND uri IS NULL"),
        )
        assertEquals(
            "media part:contentType/uri 原样(content://mms/part/<id>)",
            1,
            countRows("parts", "message_id = ${mms.long("_id")} AND content_type = 'image/jpeg' AND uri = 'content://mms/part/12'"),
        )
    }

    // ------------------------------------------------------------------
    // C1 场景 2:删除收敛(行删 → 空会话级联清)
    // ------------------------------------------------------------------

    @Test
    fun deleteConvergence_removesLocalRowThenEmptiedConversation() = runBlocking {
        seedRemoteSms(id = 1L, dateMillis = 900_000L, type = 1)
        val first = service.sync(full = true, startTimestamp = T_FULL)
        assertEquals(1, countRows("messages"))

        // telephony 侧删除;1h 全量退避过后,pre-window 检查发现失同步 → 提升为全量(C1 同型)。
        val tAfterBackoff = T_FULL + 60L * 60L * 1000L
        clock.nowMillis = tAfterBackoff
        smsProvider.db().delete("sms", "_id = 1", null)

        val second = service.sync(full = false, startTimestamp = tAfterBackoff)

        assertTrue(second.started)
        assertTrue(second.promotedToFull)
        assertEquals("本地独有行删除(SyncCursorPair.java:174-185)", 1, second.smsDeleted)
        assertEquals(0, countRows("messages"))
        assertEquals("空会话级联清理(deleteConversationIfEmpty,Batch.java:325-327)", 0, countRows("conversations"))
        assertEquals(tAfterBackoff, dataStore.getLastSyncTimestamp())
    }

    /**
     * SO-10:删除后仍有剩余行时,会话元数据刷新为剩余最新(旧 Batch.updateConversations
     * 的删除分支);会话本身保留。
     */
    @Test
    fun deleteWithRemainingRows_refreshesConversationMetadata() = runBlocking {
        seedRemoteSms(id = 1L, dateMillis = 900_000L, type = 1)
        seedRemoteSms(id = 2L, dateMillis = 950_000L, type = 1)
        service.sync(full = true, startTimestamp = T_FULL)
        assertEquals(1, countRows("conversations"))

        val tAfterBackoff = T_FULL + 60L * 60L * 1000L
        clock.nowMillis = tAfterBackoff
        smsProvider.db().delete("sms", "_id = 2", null)

        val second = service.sync(full = false, startTimestamp = tAfterBackoff)

        assertTrue(second.promotedToFull)
        assertEquals(1, second.smsDeleted)
        val remainingId = queryLong("SELECT _id FROM messages")!!
        val conversation = queryRow(
            "SELECT sort_timestamp, latest_message_id, snippet_text FROM conversations",
        )!!
        assertEquals("sort 回落到剩余最新", 900_000L, conversation.long("sort_timestamp"))
        assertEquals("latest 指向剩余行", remainingId, conversation.long("latest_message_id"))
        assertEquals("snippet 取剩余行正文", "sync 1", conversation.string("snippet_text"))
        assertEquals("非空会话保留", 1, countRows("conversations"))
    }

    // ------------------------------------------------------------------
    // C1 场景 3:增量窗口只拉新增;全量水位不动
    // ------------------------------------------------------------------

    @Test
    fun incrementalSync_pullsOnlyNewWindow_keepsFullWatermark() = runBlocking {
        seedRemoteSms(id = 1L, dateMillis = 900_000L, type = 1)
        seedRemoteSms(id = 2L, dateMillis = 950_000L, type = 2)
        service.sync(full = true, startTimestamp = T_FULL)

        seedRemoteSms(id = 3L, dateMillis = T_INC - 1_000L, type = 1)
        val second = service.sync(full = false, startTimestamp = T_INC)

        assertTrue(second.started)
        assertEquals(1, second.smsAdded)
        assertEquals(3, countRows("messages"))
        assertEquals(T_INC, dataStore.getLastSyncTimestamp())
        assertEquals("增量不动全量水位(Action.java:449-452 guard)", T_FULL, dataStore.getLastFullSyncTimestamp())
    }

    /**
     * SI-04:首次同步但调用方传 `full=false`——无水印时 lowerBound=-1,必须按全量窗口扫,
     * 且完成时双水位一起推进(Action.java:449-452 的 `currentLowerBound < 0` 分支)。
     */
    @Test
    fun firstIncremental_noWatermark_behavesAsFull() = runBlocking {
        seedRemoteSms(id = 1L, dateMillis = 900_000L, type = 1)
        seedRemoteSms(id = 2L, dateMillis = 950_000L, type = 2)
        assertFalse("新库无首同步", service.hasFirstSyncCompleted())

        val result = service.sync(full = false, startTimestamp = T_FULL)

        assertTrue(result.started)
        assertEquals("全量窗口导入两条", 2, result.smsAdded)
        assertEquals(2, countRows("messages"))
        assertEquals(T_FULL, dataStore.getLastSyncTimestamp())
        assertEquals("无水印增量视同全量 → 双水位推进", T_FULL, dataStore.getLastFullSyncTimestamp())
        assertTrue(service.hasFirstSyncCompleted())
    }

    // ------------------------------------------------------------------
    // C1 场景 4:已同步窗口重扫 = 幂等(不重复插入,水位照常推进)
    // ------------------------------------------------------------------

    @Test
    fun repeatScan_isIdempotent() = runBlocking {
        seedRemoteSms(id = 1L, dateMillis = 900_000L, type = 1)
        seedRemoteSms(id = 2L, dateMillis = 950_000L, type = 2)
        service.sync(full = true, startTimestamp = T_FULL)

        val second = service.sync(full = false, startTimestamp = T_INC)

        assertTrue(second.started)
        assertEquals(0, second.smsAdded)
        assertEquals(0, second.smsDeleted)
        assertEquals(2, countRows("messages"))
        assertEquals(1, countRows("conversations"))
        assertEquals(T_INC, dataStore.getLastSyncTimestamp())
        assertEquals(T_FULL, dataStore.getLastFullSyncTimestamp())
        assertFalse(service.isSyncing())
    }

    // ------------------------------------------------------------------
    // C1 场景 5:扫描期插入 → 脏批重做(脏批本身不推水位;重做轮收敛)
    // ------------------------------------------------------------------

    @Test
    fun dirtyBatch_redoneWithoutAdvancingWatermarkByDirtyRound() = runBlocking {
        seedRemoteSms(id = 1L, dateMillis = 9_000L, type = 1)

        // 脏轮:直接驱动状态机(镜像 C1 对三段 action 的手动驱动——executeAction 后注入
        // Receive-during-sync,再走裁决):
        service.startSyncBatch(10_000L)
        db.syncDao().insertSyncMessage(
            MessageEntity(
                smsMessageUri = "content://sms/1",
                receivedTimestamp = 9_000L,
                protocol = 0,
                status = MessageState.INCOMING_COMPLETE.toLegacyValue(),
            ),
        )
        service.onNewMessageInserted(9_000L) // SyncManager.java:149-161(窗口内插入记脏)
        assertTrue("窗口内插入使批次变脏 → 丢弃重扫(SyncMessagesAction.java:372-382)", service.isBatchDirty(0))
        assertEquals("脏轮不推进水位(C1:lastSyncTime()==-1)", -1L, dataStore.getLastSyncTimestamp())

        // 重做轮(完整引擎循环)收敛:
        val result = service.sync(full = true, startTimestamp = 10_000L)
        assertTrue(result.started)
        assertEquals("重做批复核:行已在本地,无新增", 0, result.smsAdded)
        assertEquals(1, countRows("messages"))
        assertEquals(10_000L, dataStore.getLastSyncTimestamp())
    }

    // ------------------------------------------------------------------
    // C1 场景 6:失败双水位节流 + 关窗
    // ------------------------------------------------------------------

    @Test
    fun failedSync_throttlesBothWatermarks() = runBlocking {
        smsProvider.setFailQueries(true)

        val result = service.sync(full = true, startTimestamp = T_FULL)

        assertTrue(result.started)
        assertTrue(result.failed)
        assertEquals(0, countRows("messages"))
        assertEquals("失败记 last_sync = startTimestamp(Action.java:367)", T_FULL, dataStore.getLastSyncTimestamp())
        assertEquals("失败也记 last_full(:369)", T_FULL, dataStore.getLastFullSyncTimestamp())
        assertFalse("批次关闭(Action.java:371;新引擎失败终局显式关窗)", service.isSyncing())
    }

    // ------------------------------------------------------------------
    // C2 回归:本地 MMS 行不被误删(勘记 1)
    // ------------------------------------------------------------------

    @Test
    fun mmsLocalRowsSurviveRescan() = runBlocking {
        // 本地 MMS 行(content://mms/7;X4 期接收路径的落库形态:sms_message_uri 承载 MMS uri)。
        db.syncDao().insertSyncMessage(
            MessageEntity(
                smsMessageUri = "content://mms/7",
                receivedTimestamp = 700_000L,
                protocol = 1,
                status = MessageState.INCOMING_COMPLETE.toLegacyValue(),
            ),
        )
        // 远端同一条 MMS(id=7,date=700s,毫秒恰等于本地 received_timestamp → 同刻组按 uri 判等)。
        seedRemoteMms(id = 7L, dateSeconds = 700L, msgBox = 1, mType = 132)
        seedThread(THREAD_ID, listOf(1L to REMOTE_NUMBER))

        val result = service.sync(full = true, startTimestamp = T_FULL)

        assertTrue(result.started)
        assertEquals("同刻同 uri → 双侧不动(无重复插入)", 0, result.mmsAdded)
        assertEquals("本地 MMS 行不得判'本地独有'误删(勘记 1)", 0, result.smsDeleted)
        assertEquals(
            1,
            countRows("messages", "sms_message_uri = 'content://mms/7'"),
        )
        // 重扫(增量越过退避)同样不删。
        val tAfterBackoff = T_FULL + 60L * 60L * 1000L
        clock.nowMillis = tAfterBackoff
        val second = service.sync(full = false, startTimestamp = tAfterBackoff)
        assertEquals(0, second.smsDeleted)
        assertEquals(1, countRows("messages", "sms_message_uri = 'content://mms/7'"))
    }

    // ------------------------------------------------------------------
    // C2 追加:无部件 MMS 补 empty part;群发 MMS 发件人走 addr 表
    // ------------------------------------------------------------------

    @Test
    fun mmsWithoutParts_getsEmptyPart() = runBlocking {
        seedRemoteMms(id = 5L, dateSeconds = 500L, msgBox = 1, mType = 132)

        val result = service.sync(full = true, startTimestamp = T_FULL)

        assertEquals(1, result.mmsAdded)
        val mmsId = queryLong("SELECT _id FROM messages WHERE sms_message_uri = 'content://mms/5'")!!
        assertEquals(
            "无部件 → 补 empty part(MmsUtils.java:1531-1533)",
            1,
            countRows("parts", "message_id = $mmsId AND content_type = 'text/plain' AND text = '' AND uri IS NULL"),
        )
    }

    @Test
    fun groupMms_senderResolvedFromAddrTable() = runBlocking {
        seedThread(THREAD_ID, listOf(1L to REMOTE_NUMBER, 2L to "+15550002222"))
        seedRemoteMms(id = 9L, dateSeconds = 800L, msgBox = 1, mType = 132)
        // 群发:发件人不在收件人短路里,走 addr 表(type = FROM 137)。
        seedMmsAddr(messageId = 9L, address = "+15550009999", charset = 0, type = 137)

        val result = service.sync(full = true, startTimestamp = T_FULL)

        assertEquals(1, result.mmsAdded)
        val senderId = queryLong(
            "SELECT m.sender_id FROM messages m WHERE m.sms_message_uri = 'content://mms/9'",
        )!!
        val addrSenderId = queryLong(
            "SELECT p._id FROM participants p " +
                "WHERE p.normalized_destination = '+15550009999' AND p.sub_id = -2",
        )
        assertEquals("发件人 = addr 表地址(非收件人短路)", senderId, addrSenderId)
        assertEquals("群发会话挂 2 名收件人", 2, countRows("conversation_participants"))
    }

    // ------------------------------------------------------------------
    // plumbing(与 C1 同构:行直插替身 db;本地断言走真实 Room)
    // ------------------------------------------------------------------

    private fun seedThread(threadId: Long, recipients: List<Pair<Long, String>>) {
        val thread = ContentValues()
        thread.put("_id", threadId)
        thread.put("recipient_ids", recipients.joinToString(" ") { it.first.toString() })
        threadsProvider.db().insertWithOnConflict(
            "threads", null, thread, SQLiteDatabase.CONFLICT_REPLACE,
        )
        for ((canonicalId, address) in recipients) {
            val canonical = ContentValues()
            canonical.put("_id", canonicalId)
            canonical.put("address", address)
            threadsProvider.db().insertWithOnConflict(
                "canonical_addresses", null, canonical, SQLiteDatabase.CONFLICT_REPLACE,
            )
        }
    }

    private fun seedRemoteSms(id: Long, dateMillis: Long, type: Int, status: Int = -1) {
        val values = ContentValues()
        values.put("_id", id)
        values.put("thread_id", THREAD_ID)
        values.put("address", REMOTE_NUMBER)
        values.put("body", "sync $id")
        values.put("date", dateMillis)
        values.put("date_sent", dateMillis)
        values.put("read", 1)
        values.put("seen", 1)
        values.put("status", status)
        values.put("type", type)
        values.put("sub_id", -1)
        smsProvider.db().insertWithOnConflict("sms", null, values, SQLiteDatabase.CONFLICT_REPLACE)
    }

    private fun seedRemoteMms(
        id: Long,
        dateSeconds: Long,
        msgBox: Int,
        mType: Int,
        subject: String? = null,
        subjectCharset: Int = 0,
        priority: Int = 0,
        expirySeconds: Long = 0L,
        responseStatus: Int = 0,
        retrieveStatus: Int = 0,
        contentLocation: String? = null,
        transactionId: String? = null,
        messageSize: Long = 0L,
        threadId: Long = THREAD_ID,
    ) {
        val values = ContentValues()
        values.put("_id", id)
        values.put("thread_id", threadId)
        values.put("msg_box", msgBox)
        values.put("sub", subject)
        values.put("sub_cs", subjectCharset)
        values.put("m_size", messageSize)
        values.put("date", dateSeconds)
        values.put("date_sent", dateSeconds)
        values.put("pri", priority)
        values.put("st", 0)
        values.put("read", 1)
        values.put("seen", 1)
        values.put("ct_l", contentLocation)
        values.put("tr_id", transactionId)
        values.put("m_type", mType)
        values.put("exp", expirySeconds)
        values.put("resp_st", responseStatus)
        values.put("retr_st", retrieveStatus)
        values.put("sub_id", -1)
        mmsProvider.db().insertWithOnConflict("mms", null, values, SQLiteDatabase.CONFLICT_REPLACE)
    }

    private fun seedMmsPart(partId: Long, messageId: Long, charset: Int, contentType: String, text: String? = null) {
        val values = ContentValues()
        values.put("_id", partId)
        values.put("mid", messageId)
        values.put("chset", charset)
        values.put("ct", contentType)
        values.put("text", text)
        mmsProvider.db().insertWithOnConflict("part", null, values, SQLiteDatabase.CONFLICT_REPLACE)
    }

    private fun seedMmsAddr(messageId: Long, address: String, charset: Int, type: Int) {
        val values = ContentValues()
        values.put("msg_id", messageId)
        values.put("address", address)
        values.put("charset", charset)
        values.put("type", type)
        mmsProvider.db().insertWithOnConflict("addr", null, values, SQLiteDatabase.CONFLICT_REPLACE)
    }

    // ---- 本地库断言 helpers(真实 Room 库的 raw 只读)----

    private fun countRows(table: String, where: String? = null): Int {
        val sql = "SELECT count() FROM $table" + (where?.let { " WHERE $it" } ?: "")
        db.openHelper.writableDatabase.query(sql).use { cursor ->
            cursor.moveToFirst()
            return cursor.getInt(0)
        }
    }

    private fun queryLong(sql: String): Long? =
        db.openHelper.writableDatabase.query(sql).use { cursor ->
            if (cursor.moveToFirst() && !cursor.isNull(0)) cursor.getLong(0) else null
        }

    private fun queryRow(sql: String): Row? =
        db.openHelper.writableDatabase.query(sql).use { cursor ->
            if (!cursor.moveToFirst()) return null
            // 游标在 use 块内读干,行值快照进 Map(cursor 关闭后仍可断言)。
            val values = HashMap<String, Any?>()
            for (i in 0 until cursor.columnCount) {
                values[cursor.getColumnName(i)] = if (cursor.isNull(i)) null else cursor.getString(i)
            }
            Row(values)
        }

    /** 单行读取器(列名 → 取值;测试可读性用)。 */
    private class Row(private val values: Map<String, Any?>) {
        fun string(column: String): String? = values[column] as String?

        fun int(column: String): Int = (values[column] as String?).let {
            checkNotNull(it) { "column $column is null" }.toInt()
        }

        fun long(column: String): Long = (values[column] as String?).let {
            checkNotNull(it) { "column $column is null" }.toLong()
        }
    }
}
