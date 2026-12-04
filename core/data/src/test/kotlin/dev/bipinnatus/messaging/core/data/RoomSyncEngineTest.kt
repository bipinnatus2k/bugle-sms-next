package dev.bipinnatus.messaging.core.data

import android.content.Context
import dev.bipinnatus.messaging.core.data.datastore.MessagingDataStore
import dev.bipinnatus.messaging.core.data.entity.MessageEntity
import dev.bipinnatus.messaging.core.domain.MessageState
import dev.bipinnatus.messaging.core.domain.TelephonySmsGateway
import dev.bipinnatus.messaging.core.domain.TelephonySmsGateway.TelephonySmsRecord
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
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
 * RoomSyncService 批次循环测试(phase-2 X4)——对照 W1d 报告的阻塞点清单 §5.1(批量扫描
 * 语义留待后续票)与票面测试清单:批次推进、脏窗口重扫/不重扫、clamp 的引擎级表现、
 * 全量节流、单飞并发、注入时钟的时间推进、入口提升/olders 复查/同刻组替换/失败路径。
 *
 * 干扰注入走 [FakeTelephonyGateway.beforeQuery](扫描期挂起钩子),复刻旧栈里
 * ReceiveSmsMessageAction 与同步扫描并发的真实竞态;telephony 侧为内存替身,
 * bugle 侧为真实 Room(逐测试独立文件)。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RoomSyncEngineTest {

    private lateinit var db: BugleDatabase
    private lateinit var dataStore: MessagingDataStore
    private lateinit var gateway: FakeTelephonyGateway
    private lateinit var service: RoomSyncService
    private lateinit var clock: MutableClock

    @Before
    fun setUp() {
        val context = RuntimeEnvironment.getApplication() as Context
        db = BugleDatabase.create(context, "x4-engine-test-${System.nanoTime()}")
        dataStore = MessagingDataStore.create(context)
        gateway = FakeTelephonyGateway()
        clock = MutableClock(10_000L)
        service = RoomSyncService(gateway, db, dataStore, clock)
    }

    @After
    fun tearDown() {
        db.close()
    }

    private suspend fun localRows(): List<MessageEntity> {
        // 复用扫描 DAO 的窗口读(null/ null = 无界)取本地全量行。
        return db.openHelper.writableDatabase.query("SELECT * FROM messages").use { cursor ->
            val rows = ArrayList<MessageEntity>()
            val idIdx = cursor.getColumnIndexOrThrow("_id")
            val uriIdx = cursor.getColumnIndexOrThrow("sms_message_uri")
            val receivedIdx = cursor.getColumnIndexOrThrow("received_timestamp")
            val statusIdx = cursor.getColumnIndexOrThrow("message_status")
            while (cursor.moveToNext()) {
                rows.add(
                    MessageEntity(
                        id = cursor.getLong(idIdx),
                        smsMessageUri = if (cursor.isNull(uriIdx)) null else cursor.getString(uriIdx),
                        receivedTimestamp = cursor.getLong(receivedIdx),
                        status = cursor.getInt(statusIdx),
                    ),
                )
            }
            rows
        }
    }

    private fun insertLocalRow(uri: String, receivedTimestamp: Long, status: Int = 100) =
        kotlinx.coroutines.runBlocking {
            db.syncDao().insertSyncMessage(
                MessageEntity(
                    smsMessageUri = uri,
                    receivedTimestamp = receivedTimestamp,
                    protocol = 0,
                    status = status,
                ),
            )
        }

    /** SI-08b 的远端 MMS 行:type=1(inbox)/mType=132,与 SMS 共享同一 dateMillis。 */
    private fun mmsRecord(
        id: Long,
        dateMillis: Long,
        type: Int = 1,
        mType: Int = 132,
    ): TelephonySmsGateway.MmsRecord = TelephonySmsGateway.MmsRecord(
        uri = "content://mms/$id",
        id = id,
        threadId = 1,
        subId = 1,
        type = type,
        mType = mType,
        dateMillis = dateMillis,
        sentMillis = dateMillis,
        subject = null,
        subjectCharset = 0,
        read = false,
        seen = false,
        contentLocation = "http://mmsc.example/$id",
        transactionId = "T$id",
        priority = 0,
        expirySeconds = 0,
        responseStatus = 0,
        retrieveStatus = 129,
        messageSize = 0,
    )

    // ------------------------------------------------------------------
    // 批次推进(批次循环 + lastTimestamp+1 推进 + 终局双持久化)
    // ------------------------------------------------------------------

    @Test
    fun fullSync_importsTelephonySmsAndConverges() = runTest {
        gateway.sms += TelephonySmsRecord(
            uri = "uri-A", threadId = 1, address = "555-0100", body = "in",
            dateMillis = 100, dateSentMillis = null, type = 1, status = -1,
            subId = 1, read = false, seen = false,
        )
        gateway.sms += TelephonySmsRecord(
            uri = "uri-B", threadId = 2, address = "555-0111", body = "out",
            dateMillis = 200, dateSentMillis = 190, type = 2, status = 0,
            subId = 1, read = true, seen = true,
        )

        val result = service.sync(full = true, startTimestamp = 10_000L)

        // 单批扫尽(未触上限)→ SYNC_COMPLETE → 直接终局(旧 :170-173;lastTimestamp+1
        // 推进仅发生在被上限截断的批次,旧 :168-169 + :427)。
        assertTrue(result.started)
        assertEquals(2, result.smsAdded)
        assertEquals(1, result.batches)
        assertEquals(0, result.dirtyRescans)
        assertEquals(10_000L, dataStore.getLastSyncTimestamp())
        assertEquals("全量完成 → 全量节流水位(Action.java:449-452)", 10_000L, dataStore.getLastFullSyncTimestamp())
        assertTrue(service.hasFirstSyncCompleted())

        // 落库行:状态映射照 bugleStatusForSms(收件→INCOMING_COMPLETE;SENT+STATUS_COMPLETE
        // →OUTGOING_DELIVERED),received_timestamp = telephony date。
        val rows = localRows().associateBy { it.smsMessageUri }
        assertEquals(setOf("uri-A", "uri-B"), rows.keys)
        assertEquals(MessageState.INCOMING_COMPLETE.toLegacyValue(), rows.getValue("uri-A").status)
        assertEquals(MessageState.OUTGOING_DELIVERED.toLegacyValue(), rows.getValue("uri-B").status)
        assertEquals(100L, rows.getValue("uri-A").receivedTimestamp)
        assertEquals(200L, rows.getValue("uri-B").receivedTimestamp)

        // 复同步收敛:增量批(无新行)单批完成,LAST_SYNC 推进,LAST_FULL 不动。
        val second = service.sync(full = false, startTimestamp = 20_000L)
        assertTrue(second.started)
        assertEquals(0, second.smsAdded)
        assertEquals(1, second.batches)
        assertEquals(20_000L, dataStore.getLastSyncTimestamp())
        assertEquals(10_000L, dataStore.getLastFullSyncTimestamp())
    }

    @Test
    fun batchProgression_splitsOnUpdateCap() = runTest {
        // 200 条(日期 1..200):更新上限 80(BugleGservicesKeys.java:70,初始 0 经
        // Action.java:201-202 收敛)→ 批 1 增 80(200..121)→ 批 2 增 80(120..41)→
        // 批 3 增 40(40..1)→ SYNC_COMPLETE 终局。
        for (date in 1L..200L) {
            gateway.seedInbox("uri-$date", date)
        }

        val result = service.sync(full = true, startTimestamp = 100_000L)

        assertTrue(result.started)
        assertEquals(3, result.batches)
        assertEquals(200, result.smsAdded)
        assertEquals(200, localRows().size)
        assertEquals(100_000L, dataStore.getLastSyncTimestamp())
        assertEquals(100_000L, dataStore.getLastFullSyncTimestamp())
    }

    // ------------------------------------------------------------------
    // 脏窗口重扫 / 不重扫(W1d 惊讶 3/4 的引擎级表现)
    // ------------------------------------------------------------------

    @Test
    fun dirtyWindow_midScanInsertRedoesBatch() = runTest {
        gateway.seedInbox("uri-A", 100)
        var queries = 0
        gateway.beforeQuery = {
            if (queries++ == 0) {
                // 复刻扫描期并发插入(ReceiveSmsMessageAction 路径):本地落行 + 通知引擎。
                insertLocalRow("uri-A", receivedTimestamp = 100)
                service.onNewMessageInserted(100)
            }
        }

        val result = service.sync(full = true, startTimestamp = 10_000L)

        assertTrue(result.started)
        assertEquals("isBatchDirty==true → 同窗口重扫(Action.java:372-382)", 1, result.dirtyRescans)
        assertEquals("首批(脏,弃)+ 重扫批", 2, result.batches)
        assertEquals("重扫批复核无新增(行已在本地)", 0, result.smsAdded)
        assertEquals(1, localRows().size)
        assertEquals(10_000L, dataStore.getLastSyncTimestamp())
    }

    @Test
    fun dirtyWindow_noInterferenceDoesNotRescan() = runTest {
        gateway.seedInbox("uri-A", 100)

        val result = service.sync(full = true, startTimestamp = 10_000L)

        assertTrue(result.started)
        assertEquals(0, result.dirtyRescans)
        assertEquals("单批扫尽即终局(无上限截断)", 1, result.batches)
        assertEquals(1, result.smsAdded)
    }

    @Test
    fun insertsPastUpperBound_doNotDirtyCurrentBatch() = runTest {
        gateway.seedInbox("uri-A", 100)
        var queries = 0
        gateway.beforeQuery = {
            if (queries++ == 0) {
                // 晚于批次上界(10000)的插入:旧 150 静默忽略(W1d 惊讶 4)。
                service.onNewMessageInserted(20_000L)
            }
        }

        val result = service.sync(full = true, startTimestamp = 10_000L)

        assertTrue(result.started)
        assertEquals("超上界插入不触发重扫", 0, result.dirtyRescans)
        assertEquals(1, result.batches)
        assertEquals(1, result.smsAdded)
    }

    // ------------------------------------------------------------------
    // 全量节流(引擎级;函数级断言见 RoomSyncServiceStateTest)
    // ------------------------------------------------------------------

    @Test
    fun fullSyncThrottled_engineLevelRefusal() = runTest {
        dataStore.setLastSyncTimestamp(1_000L)
        dataStore.setLastFullSyncTimestamp(9_000L)

        val refused = service.sync(full = true, startTimestamp = 10_000L)
        assertFalse("退避窗口内全量同步被拒(旧 Action.java:179 拒绝路径)", refused.started)
        assertFalse("拒绝路径未置单飞标记", service.isSyncing())

        val incremental = service.sync(full = false, startTimestamp = 10_000L)
        assertTrue("增量不受全量节流", incremental.started)
    }

    // ------------------------------------------------------------------
    // 单飞(并发调用只进一个;Mutex tryLock = 拒绝不排队)
    // ------------------------------------------------------------------

    @Test
    fun concurrentSync_singleFlightOnlyOneEnters() = runTest {
        for (date in 1L..5L) {
            gateway.seedInbox("uri-$date", date)
        }
        val gate = CompletableDeferred<Unit>()
        gateway.beforeQuery = { gate.await() }

        val results = List(3) { async { service.sync(full = true, startTimestamp = 10_000L) } }

        // 胜者停在闸门内;败者经 shouldSync 的 tryLock 即时被拒。等到恰有两个完成。
        while (results.count { it.isCompleted } < 2) {
            yield()
        }
        val losers = results.filter { it.isCompleted }.map { it.await() }
        gate.complete(Unit)
        val winner = results.filter { !it.isCompleted }.awaitAll().single()

        assertEquals(2, losers.size)
        assertTrue("并发调用全部被拒(started=false)", losers.all { !it.started })
        assertTrue(winner.started)
        assertEquals(5, winner.smsAdded)
        assertFalse("胜者终局后单飞释放", service.isSyncing())
    }

    // ------------------------------------------------------------------
    // 注入时钟的时间推进(recents 复查以 clock.millis() 为"现在")
    // ------------------------------------------------------------------

    @Test
    fun clockAdvance_arrivalsAfterWindowTriggerRecentsRescan() = runTest {
        gateway.seedInbox("uri-A", 100)
        var queries = 0
        gateway.beforeQuery = {
            if (queries++ == 0) {
                // 首批扫描期间:时钟推进 + 新消息落在 [startTimestamp, now) 窗口——
                // 旧终局 recents 复查(Action.java:454-469)应发现并追加新批。
                clock.nowMillis = 10_500L
                gateway.seedInbox("uri-B", 10_100)
            }
        }

        val result = service.sync(full = true, startTimestamp = 10_000L)

        assertTrue(result.started)
        assertEquals("recents 复查发现窗口后新到消息 → 追加批次(Action.java:454-469)", 2, result.batches)
        assertEquals(2, result.smsAdded)
        assertEquals(10_000L, dataStore.getLastSyncTimestamp())
        assertEquals(10_000L, dataStore.getLastFullSyncTimestamp())
    }

    // ------------------------------------------------------------------
    // 入口检查:提升为全量 / olders 复查(Action.java:153-176 / :470-479)
    // ------------------------------------------------------------------

    @Test
    fun entryOutOfSync_promotesToFull() = runTest {
        dataStore.setLastSyncTimestamp(1_000L)
        gateway.seedInbox("uri-A", 500)

        val result = service.sync(full = false, startTimestamp = 10_000L)

        assertTrue(result.started)
        assertTrue("窗口之下失同步 + 全量退避已过 → 提升(Action.java:158-165)", result.promotedToFull)
        assertEquals(1, result.smsAdded)
        assertEquals(10_000L, dataStore.getLastSyncTimestamp())
        assertEquals("提升批按全量终局持久化全量水位", 10_000L, dataStore.getLastFullSyncTimestamp())
    }

    @Test
    fun localOnlyRowDeleted_viaOldersRescan_whenPromotionThrottled() = runTest {
        dataStore.setLastSyncTimestamp(1_000L)
        dataStore.setLastFullSyncTimestamp(9_000L) // 全量退避未过 → 不提升,走 olders 复查
        insertLocalRow("uri-X", receivedTimestamp = 500)

        val result = service.sync(full = false, startTimestamp = 10_000L)

        assertTrue(result.started)
        assertFalse(result.promotedToFull)
        assertEquals("增量批(空窗)+ olders 追加的全量批(Action.java:470-479)", 2, result.batches)
        assertEquals(1, result.smsDeleted)
        assertEquals("本地独有行被删除", 0, localRows().size)
        assertEquals(10_000L, dataStore.getLastSyncTimestamp())
        assertEquals("olders 批为全量 → LAST_FULL 被推进(Action.java:449-452)", 10_000L, dataStore.getLastFullSyncTimestamp())
    }

    // ------------------------------------------------------------------
    // 扫描比对:同时间戳组按 uri 判等(旧 DatabaseMessage.equals,DatabaseMessages.java:66-81)
    // ------------------------------------------------------------------

    @Test
    fun sameTimestampGroup_uriMismatchReplacesLocalRow() = runTest {
        insertLocalRow("old-uri", receivedTimestamp = 100)
        gateway.seedInbox("new-uri", 100)

        val result = service.sync(full = true, startTimestamp = 10_000L)

        assertTrue(result.started)
        assertEquals("远端独有(组内 uri 不等)→ 增", 1, result.smsAdded)
        assertEquals("本地独有 → 删", 1, result.smsDeleted)
        assertEquals(listOf("new-uri"), localRows().map { it.smsMessageUri })
    }

    // ------------------------------------------------------------------
    // 失败路径(SQLiteException → SYNC_FAILED;Action.java:310-313/:361-371)
    // ------------------------------------------------------------------

    @Test
    fun syncFailure_persistsThrottleTimestampsAndReleases() = runTest {
        db.openHelper.writableDatabase.execSQL("DROP TABLE messages")

        val failed = service.sync(full = true, startTimestamp = 10_000L)

        assertTrue(failed.started)
        assertTrue(failed.failed)
        assertEquals("失败也持久化 last_sync(压失败重试率,Action.java:367)", 10_000L, dataStore.getLastSyncTimestamp())
        assertEquals("失败也持久化 last_full(Action.java:369)", 10_000L, dataStore.getLastFullSyncTimestamp())
        assertFalse("失败路径 complete,单飞不悬挂", service.isSyncing())

        // 释放后允许再次同步(增量不做全量节流检查;失败已按旧语义压了 1h 全量退避)。
        val again = service.sync(full = false, startTimestamp = 20_000L)
        assertTrue(again.started)
    }

    /** SI-06:计数查询失败视为已同步(旧 :690-694 的容错),不得无限分批。 */
    @Test
    fun countQueryFailure_treatedAsSynchronized() = runTest {
        val failingGateway = object : FakeTelephonyGateway() {
            override suspend fun countSmsInWindow(fromMillis: Long, toMillis: Long): Int =
                error("count query failed")

            override suspend fun countMmsInWindow(fromMillis: Long, toMillis: Long): Int =
                error("count query failed")
        }
        failingGateway.sms += TelephonySmsRecord(
            uri = "uri-count",
            threadId = 1,
            address = "555-0100",
            body = "in",
            dateMillis = 100L,
            dateSentMillis = null,
            type = 1,
            status = -1,
            subId = 1,
            read = false,
            seen = false,
        )
        val failingService = RoomSyncService(failingGateway, db, dataStore, clock)

        val result = failingService.sync(full = true, startTimestamp = 10_000L)

        assertTrue(result.started)
        assertEquals("扫描结果照常落库", 1, result.smsAdded)
        assertEquals("计数失败 → 视为已同步,单批收尾", 1, result.batches)
        assertEquals(1, localRows().size)
        assertEquals(10_000L, dataStore.getLastSyncTimestamp())
    }

    /** SI-07:同刻本地重复行只删一份,远端已存在不新增。 */
    @Test
    fun duplicateLocalRows_sameTimestamp_deletedOnce() = runTest {
        insertLocalRow("uri-dup", receivedTimestamp = 100L)
        insertLocalRow("uri-dup", receivedTimestamp = 100L)
        gateway.sms += TelephonySmsRecord(
            uri = "uri-dup",
            threadId = 1,
            address = "555-0100",
            body = "in",
            dateMillis = 100L,
            dateSentMillis = null,
            type = 1,
            status = -1,
            subId = 1,
            read = false,
            seen = false,
        )

        val result = service.sync(full = true, startTimestamp = 10_000L)

        assertEquals("重复本地行删 1", 1, result.smsDeleted)
        assertEquals("远端已存在 → 不新增", 0, result.smsAdded)
        assertEquals(1, localRows().count { it.smsMessageUri == "uri-dup" })
    }

    /**
     * SI-08:同刻组混合本地/远端——本地 2 行(一条与远端同 uri、一条本地独有)对
     * 远端 2 行(一条匹配、一条新增)：精确匹配各取所需，只删本地独有、只增远端独有，
     * 匹配行保留不误删。
     */
    @Test
    fun sameTimestampGroup_mixedLocalRemote() = runTest {
        insertLocalRow("uri-match", receivedTimestamp = 100L)
        insertLocalRow("uri-local", receivedTimestamp = 100L)
        gateway.seedInbox("uri-match", dateMillis = 100L)
        gateway.seedInbox("uri-new", dateMillis = 100L)

        val result = service.sync(full = true, startTimestamp = 10_000L)

        assertTrue(result.started)
        assertEquals("组内远端独有 → 增 1", 1, result.smsAdded)
        assertEquals("组内本地独有 → 删 1", 1, result.smsDeleted)
        assertEquals(
            "精确匹配集 = 保留的匹配行 + 新增的远端行",
            setOf("uri-match", "uri-new"),
            localRows().map { it.smsMessageUri }.toSet(),
        )
        assertEquals("匹配行只保留一份", 1, localRows().count { it.smsMessageUri == "uri-match" })
        assertEquals("落库行多重集 = 2（set 会折叠重复落库）", 2, localRows().size)
    }

    /**
     * SI-08b:同刻组含 SMS 与 MMS(uri 不同,不判等)→ 两条都新增、无删除。
     * 归并 `sms.date >= mms.date` 取 SMS 先行(SyncCursorPair 规则),落库顺序经行 id
     * 可观察:SMS 先插 → `_id` 更小。
     */
    @Test
    fun sameTimestampSmsAndMms_smsFirst_bothImported() = runTest {
        gateway.seedInbox("content://sms/1", dateMillis = 100L)
        gateway.mms += mmsRecord(id = 1, dateMillis = 100L)

        val result = service.sync(full = true, startTimestamp = 10_000L)

        assertTrue(result.started)
        assertEquals("SMS 新增 1", 1, result.smsAdded)
        assertEquals("MMS 新增 1", 1, result.mmsAdded)
        assertEquals("uri 不同 → 无删除", 0, result.smsDeleted)
        // 计数来自 scan.adds（RoomSyncService.kt:309-310），不是落库行数；store 侧重复
        // 插入同一 uri 会被 key set/set 折叠——按落库行多重集断言（size + 逐 uri count）。
        val rows = localRows()
        assertEquals("落库行多重集 = 2", 2, rows.size)
        assertEquals(
            "SMS 落库恰好一行",
            1,
            rows.count { it.smsMessageUri == "content://sms/1" },
        )
        assertEquals(
            "MMS 落库恰好一行",
            1,
            rows.count { it.smsMessageUri == "content://mms/1" },
        )
        val smsRow = rows.single { it.smsMessageUri == "content://sms/1" }
        val mmsRow = rows.single { it.smsMessageUri == "content://mms/1" }
        assertTrue(
            "同刻归并 SMS 先落库（行 id 更小）",
            smsRow.id < mmsRow.id,
        )
    }

    /** SO-12:129 条本地独有行按 128/组分块删除,一次扫描全清。 */
    @Test
    fun deleteChunksAt128() = runTest {
        repeat(129) { index ->
            insertLocalRow("uri-local-$index", receivedTimestamp = 1_000L + index)
        }

        val result = service.sync(full = true, startTimestamp = 10_000L)

        assertEquals("129 条全部删除", 129, result.smsDeleted)
        assertEquals(0, localRows().size)
    }
}
