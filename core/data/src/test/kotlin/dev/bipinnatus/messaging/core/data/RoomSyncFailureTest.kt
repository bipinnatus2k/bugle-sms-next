package dev.bipinnatus.messaging.core.data

import android.content.Context
import dev.bipinnatus.messaging.core.data.datastore.MessagingDataStore
import dev.bipinnatus.messaging.core.data.entity.MessageEntity
import dev.bipinnatus.messaging.core.domain.TelephonySmsGateway
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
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
 * S16 失败语义:Ring 0 的 D7/D10 回归。
 *
 * 非 SQLite 异常（扫描期 `check` 的 ISE、gateway 自定义异常）必须在 `runBatchLoop`
 * 统一结算为 `SyncResult.failed`：关批次窗口 + 双水位 + 释放单飞。否则下一次 `sync()`
 * 会在 `startSyncBatch` 因窗口仍开而再次抛 ISE，而 `SyncAccess` 的 fire-and-forget
 * launch 没有 catch，最终是进程崩溃循环。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RoomSyncFailureTest {

    private lateinit var context: Context
    private lateinit var db: BugleDatabase
    private lateinit var dataStore: MessagingDataStore
    private lateinit var clock: MutableClock

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication() as Context
        db = BugleDatabase.create(context, "s16-sync-failure-${System.nanoTime()}")
        dataStore = MessagingDataStore.create(context)
        clock = MutableClock(10_000L)
        // DataStore 文件按 Robolectric application 共享；每个测试从干净水位开始，
        // 否则前一个测试落下的 last_full 会把 full sync 节流成 started=false。
        runBlocking {
            dataStore.setLastSyncTimestamp(-1L)
            dataStore.setLastFullSyncTimestamp(-1L)
        }
    }

    @After
    fun tearDown() {
        db.close()
    }

    /** 首次扫描抛非 SQLite 异常，之后正常返回（证明第二次 sync 能真正再进入）。 */
    private class FlakyGateway(private val inner: FakeTelephonyGateway) :
        TelephonySmsGateway by inner {
        var throwNext = true

        override suspend fun querySmsInWindow(
            fromMillis: Long,
            toMillis: Long,
        ): List<TelephonySmsGateway.TelephonySmsRecord> {
            if (throwNext) {
                throwNext = false
                throw IllegalStateException("vendor provider returned a malformed row")
            }
            return inner.querySmsInWindow(fromMillis, toMillis)
        }
    }

    private fun smsRecord(
        uri: String,
        dateMillis: Long,
        body: String = "body-$uri",
    ): TelephonySmsGateway.TelephonySmsRecord =
        TelephonySmsGateway.TelephonySmsRecord(
            uri = uri,
            threadId = 1,
            address = "555-0100",
            body = body,
            dateMillis = dateMillis,
            dateSentMillis = dateMillis,
            type = 1, // inbox
            status = -1,
            subId = 1,
            read = false,
            seen = false,
        )

    private fun localRowCount(): Int =
        db.openHelper.writableDatabase.query("SELECT COUNT(*) FROM messages").use { c ->
            c.moveToFirst()
            c.getInt(0)
        }

    @Test
    fun nonSqliteException_settlesAsFailed_closesWindow_andNextSyncEnters() = runTest {
        val inner = FakeTelephonyGateway()
        inner.seedInbox("uri-A", 15_000L)
        val service = RoomSyncService(FlakyGateway(inner), db, dataStore, clock)

        val first = service.sync(full = true, startTimestamp = 10_000L)

        assertTrue("扫描期异常也走 started=true 的失败终局", first.started)
        assertTrue("非 SQLite 异常必须转 SyncResult.failed", first.failed)
        assertEquals("失败落 last_sync（压重试率）", 10_000L, dataStore.getLastSyncTimestamp())
        assertEquals("失败落 last_full", 10_000L, dataStore.getLastFullSyncTimestamp())
        assertFalse("失败后单飞必须释放", service.isSyncing())

        // 窗口若未关闭，这里会在 startSyncBatch 的 check(currentUpperBound < 0) 再次抛 ISE。
        val second = service.sync(full = false, startTimestamp = 20_000L)

        assertTrue("第二次 sync 必须能进入", second.started)
        assertFalse("第二次扫描已正常", second.failed)
        assertEquals("第二次真正落库", 1, second.smsAdded)
        assertEquals(1, localRowCount())
    }

    @Test
    fun duplicateRemoteUri_settlesAsSyncFailed_withoutWedgingTheNextSync() = runTest {
        val gateway = FakeTelephonyGateway()
        gateway.sms += smsRecord("content://sms/dup", 100L)
        gateway.sms += smsRecord("content://sms/dup", 100L)
        // 同刻组分支要求本地同刻有一行；否则远端重复只是逐条 add，不会触发 check。
        db.syncDao().insertSyncMessage(
            MessageEntity(
                smsMessageUri = "content://sms/local",
                receivedTimestamp = 100L,
                protocol = 0,
                status = 100,
            ),
        )
        val service = RoomSyncService(gateway, db, dataStore, clock)

        val first = service.sync(full = true, startTimestamp = 10_000L)

        assertTrue(first.failed)
        assertEquals("扫描期失败不落新行，旧行保留", 1, localRowCount())
        assertEquals(10_000L, dataStore.getLastSyncTimestamp())
        assertEquals("失败也落 last_full", 10_000L, dataStore.getLastFullSyncTimestamp())
        assertFalse(service.isSyncing())

        // 同刻坏数据只在全量窗内；provider 恢复后，增量 sync 不应被窗口楔死。
        gateway.sms.clear()
        val second = service.sync(full = false, startTimestamp = 20_000L)
        assertTrue("第二次 sync 必须能进入", second.started)
        assertFalse("坏数据移除后第二次同步正常完成", second.failed)
    }

    /**
     * SO-11：`applyBatch` 中途失败必须整批回滚（无半批消息/会话）。
     * 注入 = 测试专用 SQLite trigger：文本 part 插入时 RAISE(ABORT)。
     * 先落库的行与随后的失败在同一 `database.withTransaction` 内，失败即全回滚。
     */
    @Test
    fun applyBatchFailure_rollsBackWholeBatch() = runTest {
        val gateway = FakeTelephonyGateway()
        gateway.sms += smsRecord("content://sms/ok", 100L) // scan 按 date desc：先落这条
        gateway.sms += smsRecord("content://sms/boom", 50L, body = "BOOM") // 后落这条时炸
        val service = RoomSyncService(gateway, db, dataStore, clock)
        db.openHelper.writableDatabase.execSQL(
            "CREATE TRIGGER fail_boom_part BEFORE INSERT ON parts " +
                "WHEN NEW.text = 'BOOM' " +
                "BEGIN SELECT RAISE(ABORT, 'injected part failure'); END",
        )

        val failed = service.sync(full = true, startTimestamp = 10_000L)

        assertTrue("批次失败走 failed 终局", failed.failed)
        assertEquals("半批消息行必须回滚", 0, localRowCount())
        assertEquals("半批会话也必须回滚", 0, conversationCount())

        // 移除注入后重跑全量：失败不得污染库或批次窗口。
        db.openHelper.writableDatabase.execSQL("DROP TRIGGER fail_boom_part")
        dataStore.setLastFullSyncTimestamp(-1L)
        val retry = service.sync(full = true, startTimestamp = 20_000L)

        assertTrue(retry.started)
        assertFalse(retry.failed)
        assertEquals(2, retry.smsAdded)
        assertEquals(2, localRowCount())
    }

    private fun conversationCount(): Int =
        db.openHelper.writableDatabase.query("SELECT COUNT(*) FROM conversations").use { cursor ->
            cursor.moveToFirst()
            cursor.getInt(0)
        }
}
