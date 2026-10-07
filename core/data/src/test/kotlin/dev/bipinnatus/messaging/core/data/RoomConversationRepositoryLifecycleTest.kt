package dev.bipinnatus.messaging.core.data

import android.content.Context
import dev.bipinnatus.messaging.core.data.di.ConversationUiAccess
import dev.bipinnatus.messaging.core.data.sync.SyncConversationOrchestrator
import dev.bipinnatus.messaging.core.domain.ArchiveMode
import dev.bipinnatus.messaging.core.domain.ConversationDeletion
import dev.bipinnatus.messaging.core.domain.MessagingNotifier
import dev.bipinnatus.messaging.core.domain.TelephonySmsGateway
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * S12 会话列表写族的**直写裁判**(替代原委托零漂移测试——委托腿已随
 * LegacyConversationOperations 退役):仓库写操作在真 bugle_db(生产构造:触发器 + FK +
 * 默认 self 行)上落行,telephony/通知/UI 面由记录型 fake 捕获。行号锚 = 旧
 * UpdateConversationArchiveStatusAction / DeleteConversationAction / MarkAsReadAction /
 * UpdateDestinationBlockedAction 体(逐条见编排器/仓库 KDoc)。
 *
 * 与旧 harness 的分工:markConversationRead 的真实链特征裁判仍在 :app
 * (SmokeCharacterizationTest,telephony 双写 + 本地置位);本类补齐归档/删除/拉黑在
 * legacy 时代**没有**特征裁判的面(旧侧只有记录型委托断言)。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RoomConversationRepositoryLifecycleTest {

    private lateinit var db: BugleDatabase
    private lateinit var repository: RoomConversationRepository
    private lateinit var gateway: RecordingTelephonyGateway
    private lateinit var notifier: RecordingNotifier
    private lateinit var uiReads: RecordingUiReads

    @Before
    fun setUp() {
        val context = RuntimeEnvironment.getApplication() as Context
        // 每测试独立文件:走生产构造(onCreate 装触发器 + 默认 self 行,onOpen 开 FK)。
        db = BugleDatabase.create(context, "s12-life-${System.nanoTime()}")
        gateway = RecordingTelephonyGateway()
        notifier = RecordingNotifier()
        uiReads = RecordingUiReads()
        repository = RoomConversationRepository(
            db,
            object : dev.bipinnatus.messaging.core.data.subscription.ActiveSubscriptionsSource {
                override fun activeSubIds(): Set<Int> = emptySet()
            },
            SyncConversationOrchestrator(
                database = db,
                gateway = gateway,
                simCountryForSub = { null },
            ),
            gateway,
            notifier,
            uiReads,
        )
    }

    private fun execSql(sql: String) {
        db.openHelper.writableDatabase.execSQL(sql)
    }

    private fun queryLong(sql: String): Long? {
        db.openHelper.writableDatabase.query(sql).use { cursor ->
            if (cursor.moveToFirst()) return cursor.getLong(0)
        }
        return null
    }

    private fun allMessageIds(): List<Long> =
        db.openHelper.writableDatabase.query("SELECT _id FROM messages ORDER BY _id").use { c ->
            buildList { while (c.moveToNext()) add(c.getLong(0)) }
        }

    private fun insertConversation(
        id: Long,
        sortTimestamp: Long,
        archiveStatus: Int = 0,
        threadId: Long? = null,
        participantCount: Int? = null,
    ) {
        execSql(
            "INSERT INTO conversations (_id, sort_timestamp, archive_status, sms_thread_id, " +
                "participant_count) VALUES ($id, $sortTimestamp, $archiveStatus, " +
                (threadId?.toString() ?: "NULL") + ", " +
                (participantCount?.toString() ?: "NULL") + ")",
        )
    }

    private fun insertMessage(
        id: Long,
        conversationId: Long,
        status: Int,
        receivedTimestamp: Long,
        read: Int? = null,
        seen: Int? = null,
        telephonyUri: String? = null,
    ) {
        execSql(
            "INSERT INTO messages (_id, conversation_id, message_status, received_timestamp, read, " +
                "seen, sms_message_uri) VALUES ($id, $conversationId, $status, $receivedTimestamp, " +
                (read?.toString() ?: "NULL") + ", " + (seen?.toString() ?: "NULL") + ", " +
                (telephonyUri?.let { "'$it'" } ?: "NULL") + ")",
        )
    }

    // ------------------------------------------------------------------
    // 归档/取消归档(旧 UpdateConversationArchiveStatusAction 事务体)
    // ------------------------------------------------------------------

    @Test
    fun archiveFlipsArchiveStatus() = runTest {
        insertConversation(5, sortTimestamp = 100)

        repository.archiveConversation("5")
        assertEquals(1L, queryLong("SELECT archive_status FROM conversations WHERE _id=5"))

        repository.unarchiveConversation("5")
        assertEquals(0L, queryLong("SELECT archive_status FROM conversations WHERE _id=5"))
    }

    @Test
    fun archiveUnknownIsNoOp() = runTest {
        // 旧行为:updateConversationRowIfExists 更新 0 行,静默。
        repository.archiveConversation("404")
        assertEquals(0L, queryLong("SELECT COUNT(*) FROM conversations WHERE _id=404"))
    }

    // ------------------------------------------------------------------
    // 删除(旧 DeleteConversationAction.doBackgroundWork 顺序)
    // ------------------------------------------------------------------

    @Test
    fun deleteCutoffKeepsRest() = runTest {
        insertConversation(10, sortTimestamp = 1000, threadId = 77)
        insertMessage(101, 10, status = 100, receivedTimestamp = 500, telephonyUri = "content://sms/101")
        insertMessage(102, 10, status = 100, receivedTimestamp = 1500, telephonyUri = "content://sms/102")
        // 草稿时刻可大于 cutoff(发送中场景):草稿腿独立于 cutoff(旧 :473-484,b/20262204)。
        insertMessage(103, 10, status = 3, receivedTimestamp = 2000)

        repository.deleteConversations(listOf(ConversationDeletion("10", 1_000L)))

        assertEquals(
            "≤cutoff 与草稿被删,>cutoff 保留(会话行不删)",
            listOf(102L),
            allMessageIds(),
        )
        assertEquals(1L, queryLong("SELECT COUNT(*) FROM conversations WHERE _id=10"))
        // 本地未删空 → 旧码 false 早退:通知/telephony/渠道腿都不执行。
        assertTrue(notifier.messageRebuilds.isEmpty())
        assertTrue(gateway.threadDeletes.isEmpty())
        assertTrue(gateway.messageDeletes.isEmpty())
        assertTrue(notifier.channelDeletions.isEmpty())
    }

    @Test
    fun deleteEmptyRunsAllLegs() = runTest {
        insertConversation(11, sortTimestamp = 900, threadId = 78)
        insertMessage(111, 11, status = 100, receivedTimestamp = 100, telephonyUri = "content://sms/111")

        repository.deleteConversations(listOf(ConversationDeletion("11", Long.MAX_VALUE)))

        assertEquals(0L, queryLong("SELECT COUNT(*) FROM conversations WHERE _id=11"))
        assertEquals(0L, queryLong("SELECT COUNT(*) FROM messages WHERE conversation_id=11"))
        // 静默通知刷新(旧 BugleNotifications.update(true, null, UPDATE_MESSAGES))。
        assertEquals(listOf(true to null), notifier.messageRebuilds)
        assertEquals(listOf(78L to Long.MAX_VALUE), gateway.threadDeletes)
        assertEquals(listOf("11"), notifier.channelDeletions)
    }

    @Test
    fun deleteNoThreadPerMessage() = runTest {
        // Unknown Sender 会话形态:无有效 telephony 线程(旧 :117-122 走逐消息删兜底)。
        insertConversation(12, sortTimestamp = 800, threadId = null)
        insertMessage(121, 12, status = 100, receivedTimestamp = 100, telephonyUri = "content://sms/121")
        insertMessage(122, 12, status = 100, receivedTimestamp = 200, telephonyUri = "content://mms/122")

        repository.deleteConversations(listOf(ConversationDeletion("12", Long.MAX_VALUE)))

        assertEquals(0L, queryLong("SELECT COUNT(*) FROM conversations WHERE _id=12"))
        assertTrue(gateway.threadDeletes.isEmpty())
        // **零漂移怪状锚**:兜底腿在旧码里位于本地删成功**之后**(原 DeleteConversationAction
        // 同序)——执行时消息行已删,读取恒空表,逐消息删实际 no-op。保留腿形状、按真实
        // 语义断言(修复该腿 = 行为变更,另票)。
        assertEquals(emptyList<String>(), gateway.messageDeletes)
        assertEquals(listOf("12"), notifier.channelDeletions)
    }

    @Test
    fun multiDeleteInOrder() = runTest {
        insertConversation(20, sortTimestamp = 100, threadId = 90)
        insertConversation(21, sortTimestamp = 200, threadId = 91)

        repository.deleteConversations(
            listOf(ConversationDeletion("20", Long.MAX_VALUE), ConversationDeletion("21", Long.MAX_VALUE)),
        )

        // 逐会话保序(旧 AbstractConversationListActivity.java:132-140 for 循环),不并行。
        assertEquals(listOf(90L to Long.MAX_VALUE, 91L to Long.MAX_VALUE), gateway.threadDeletes)
        assertEquals(listOf("20", "21"), notifier.channelDeletions)
    }

    // ------------------------------------------------------------------
    // 标已读(旧 MarkAsReadAction 顺序:telephony 回写 → 本地置位 → 通知刷新)
    // ------------------------------------------------------------------

    @Test
    fun markReadFlagsAndNotifies() = runTest {
        insertConversation(30, sortTimestamp = 100, threadId = 88)
        insertMessage(301, 30, status = 100, receivedTimestamp = 100, read = 0, seen = 0)
        insertMessage(302, 30, status = 100, receivedTimestamp = 200, read = 1, seen = 0)
        insertMessage(303, 30, status = 100, receivedTimestamp = 300, read = 1, seen = 1)

        repository.markConversationRead("30")

        assertEquals(
            "全部行 read=1 seen=1('if they read it, they saw it')",
            3L,
            queryLong("SELECT COUNT(*) FROM messages WHERE conversation_id=30 AND read=1 AND seen=1"),
        )
        assertEquals(listOf(88L to Long.MAX_VALUE), gateway.threadReads)
        assertEquals(listOf("30"), notifier.markReadRefreshes)
    }

    // ------------------------------------------------------------------
    // 拉黑(旧 UpdateDestinationBlockedAction:置位 → 反查会话 → 联动归档 → toast)
    // ------------------------------------------------------------------

    @Test
    fun blockFlipsAndArchives() = runTest {
        // 1:1 会话形态(participant_count = 1,反查 join 的过滤条件)。
        insertConversation(40, sortTimestamp = 100, participantCount = 1)
        execSql(
            "INSERT INTO participants (_id, normalized_destination, sub_id, blocked) " +
                "VALUES (7, '+86100', -2, 0)",
        )
        execSql(
            "INSERT INTO conversation_participants (conversation_id, participant_id) " +
                "VALUES (40, 7)",
        )

        // 拉黑列表行形态:conversationId 为空 → 按目的地反查。
        repository.setDestinationBlocked("+86100", true, null)

        assertEquals(
            1L,
            queryLong("SELECT blocked FROM participants WHERE normalized_destination='+86100'"),
        )
        assertEquals(1L, queryLong("SELECT archive_status FROM conversations WHERE _id=40"))
        assertEquals(listOf(true), uiReads.blockedToasts)

        repository.setDestinationBlocked("+86100", false, "40")
        assertEquals(
            0L,
            queryLong("SELECT blocked FROM participants WHERE normalized_destination='+86100'"),
        )
        assertEquals(0L, queryLong("SELECT archive_status FROM conversations WHERE _id=40"))
        assertEquals(listOf(true, false), uiReads.blockedToasts)
    }

    @Test
    fun blockNoConversationToasts() = runTest {
        execSql(
            "INSERT INTO participants (normalized_destination, sub_id, blocked) " +
                "VALUES ('+86200', -2, 0)",
        )

        repository.setDestinationBlocked("+86200", true, null)

        assertEquals(
            1L,
            queryLong("SELECT blocked FROM participants WHERE normalized_destination='+86200'"),
        )
        assertEquals(listOf(true), uiReads.blockedToasts)
    }

    // ------------------------------------------------------------------
    // 聚焦(DataModel 内存态,经 UiReads 缝)
    // ------------------------------------------------------------------

    @Test
    fun focusPassesThroughUiReads() = runTest {
        repository.setConversationFocus("9")
        assertEquals(listOf("9"), uiReads.focusWrites)

        repository.unsetConversationFocus()
        assertEquals(listOf("9", null), uiReads.focusWrites)
    }

    // ------------------------------------------------------------------
    // 读路径冒烟(委托测试时代的保留项)
    // ------------------------------------------------------------------

    @Test
    fun listItemReadSmoke() = runTest {
        val items = repository.observeConversationListItems(ArchiveMode.ACTIVE).first()
        assertEquals(0, items.size)
    }
}

/** 记录型 telephony 面(其余操作沿 FakeTelephonyGateway 的写即炸哨兵)。 */
private class RecordingTelephonyGateway : TelephonySmsGateway by FakeTelephonyGateway() {
    val threadDeletes = mutableListOf<Pair<Long, Long>>()
    val messageDeletes = mutableListOf<String>()
    val threadReads = mutableListOf<Pair<Long, Long>>()

    override suspend fun deleteTelephonyThread(threadId: Long, cutoffTimestampMillis: Long): Int {
        threadDeletes += threadId to cutoffTimestampMillis
        return 1
    }

    override suspend fun deleteTelephonyMessage(uri: String): Int {
        messageDeletes += uri
        return 1
    }

    override suspend fun markThreadRead(threadId: Long, beforeTimestampMillis: Long): Int {
        threadReads += threadId to beforeTimestampMillis
        return 1
    }
}

/** 记录型通知面(未列操作 = 意外调用即炸)。 */
private class RecordingNotifier : MessagingNotifier {
    val messageRebuilds = mutableListOf<Pair<Boolean, String?>>()
    val markReadRefreshes = mutableListOf<String>()
    val channelDeletions = mutableListOf<String>()

    override suspend fun updateMessages(silent: Boolean, conversationId: String?) {
        messageRebuilds += silent to conversationId
    }

    override suspend fun updateErrors(silent: Boolean) = error("unexpected updateErrors")

    override suspend fun refreshAfterMarkRead(conversationId: String) {
        markReadRefreshes += conversationId
    }

    override suspend fun refreshAfterMarkAllSeen() = error("unexpected refreshAfterMarkAllSeen")

    override suspend fun deleteConversationChannel(conversationId: String) {
        channelDeletions += conversationId
    }
}

/** 记录型 UI 缝(焦点写入 + 拉黑 toast)。 */
private class RecordingUiReads : ConversationUiAccess.UiReads {
    val focusWrites = mutableListOf<String?>()
    val blockedToasts = mutableListOf<Boolean>()

    override fun isFocusedConversation(conversationId: String): Boolean = false

    override fun isNewMessageObservable(conversationId: String): Boolean = false

    override fun broadcastConversationSelfIdChange(conversationId: String, selfId: String?) =
        error("unexpected broadcastConversationSelfIdChange")

    override fun setFocusedConversation(conversationId: String?) {
        focusWrites += conversationId
    }

    override fun showDestinationBlockedToast(blocked: Boolean) {
        blockedToasts += blocked
    }
}
