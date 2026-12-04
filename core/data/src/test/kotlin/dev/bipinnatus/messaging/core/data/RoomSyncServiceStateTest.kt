package dev.bipinnatus.messaging.core.data

import android.content.Context
import dev.bipinnatus.messaging.core.data.datastore.MessagingDataStore
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * RoomSyncService 状态机特征镜像(phase-2 X4)——对照 W1d 报告 §2.3 与
 * `app/src/test/.../SyncManagerCharacterizationTest.java` 逐条:
 *
 * | W1d 测试(旧 SyncManager) | 本类测试(新 SyncService) |
 * |---|---|
 * | shouldSyncAllowsOneFlightAtATime | shouldSync_allowsSingleFlight_completeReleases |
 * | fullSyncIsThrottledByLastFullSyncTimeButIncrementalIsNot | fullSync_throttledByLastFullSyncTime_incrementalNot |
 * | isBatchDirtyTracksInsertsInsideTheBatchWindow | batchWindow_dirtySemantics_clampLockedAsLegacy |
 * | batchStateIsSingleShotAndEnforcedByAsserts | batchState_singleShot_violationThrowsIllegalState |
 * | isSyncingByUpperBoundDetectsOrphanBatches | isSyncingByUpperBound_detectsOrphanBatches |
 * | firstSyncCompletedFlagMirrorsLastSyncTimePref | firstSyncCompleted_mirrorsLastSyncTime_reset |
 *
 * 已知断言改型(票面授权,见 x4-report):旧 Assert 的 AssertionError → IllegalStateException,
 * 触发条件逐一相同。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RoomSyncServiceStateTest {

    private lateinit var db: BugleDatabase
    private lateinit var dataStore: MessagingDataStore
    private lateinit var service: RoomSyncService
    private lateinit var clock: MutableClock

    @Before
    fun setUp() {
        val context = RuntimeEnvironment.getApplication() as Context
        db = BugleDatabase.create(context, "x4-state-test-${System.nanoTime()}")
        dataStore = MessagingDataStore.create(context)
        clock = MutableClock(10_000L)
        service = RoomSyncService(
            gateway = FakeTelephonyGateway(),
            database = db,
            dataStore = dataStore,
            clock = clock,
        )
    }

    @After
    fun tearDown() {
        db.close()
    }

    /** W1d: shouldSyncAllowsOneFlightAtATime(旧 SyncManager.java:169-199/252-260)。 */
    @Test
    fun shouldSync_allowsSingleFlight_completeReleases() = runBlocking {
        assertEquals(false, service.isSyncing())
        assertTrue("首个增量允许", service.shouldSync(false, 1_000L))
        assertTrue("startTimestamp 记为在飞标记(旧 196)", service.isSyncing())

        assertFalse("在飞期间增量被拒(旧 184-190)", service.shouldSync(false, 2_000L))
        assertFalse("在飞期间全量被拒(旧 184-190)", service.shouldSync(true, 2_000L))

        service.complete() // 旧 252-260
        assertFalse(service.isSyncing())
        assertTrue("complete 后允许再次同步", service.shouldSync(false, 3_000L))
    }

    /**
     * W1d: fullSyncIsThrottledByLastFullSyncTimeButIncrementalIsNot
     * (旧 delayUntilFullSync,SyncManager.java:206-220;节流先于单飞,173-182 → 184)。
     */
    @Test
    fun fullSync_throttledByLastFullSyncTime_incrementalNot() = runBlocking {
        val hour = 60L * 60L * 1000L

        // LAST_FULL_SYNC_TIME 默认 -1 → 以 startTimestamp 为基线 → 延迟 0(旧 212-215)。
        assertEquals(0L, service.delayUntilFullSync(5_000L))
        assertTrue(service.shouldSync(true, 5_000L))
        service.complete()

        // 记录完成于 t=5000 的全量(旧 processBackgroundResponse,Action.java:451)→ 1h 退避。
        dataStore.setLastFullSyncTimestamp(5_000L)

        assertEquals("delay = (last + 1h) - now(旧 212-215)", hour, service.delayUntilFullSync(5_000L))
        assertEquals(1L, service.delayUntilFullSync(5_000L + hour - 1))
        assertEquals("退避已过 → 0", 0L, service.delayUntilFullSync(5_000L + hour))

        assertFalse("退避窗口内全量被拒(旧 173-182)", service.shouldSync(true, 5_000L + hour - 1))
        assertFalse("被节流的全量未置单飞标记(旧 184 在退避检查之后)", service.isSyncing())
        assertTrue("增量不受全量节流", service.shouldSync(false, 5_000L + hour - 1))
    }

    /**
     * W1d: isBatchDirtyTracksInsertsInsideTheBatchWindow(含两条"惊讶":clamp 恒脏、
     * 超上界静默忽略;旧 SyncManager.java:126-161)。
     */
    @Test
    fun batchWindow_dirtySemantics_clampLockedAsLegacy() {
        val upper = 10_000L

        // 批 1:无插入 → clean(旧 130:max 为 -1)。
        service.startSyncBatch(upper)
        assertFalse(service.isBatchDirty(0))

        // 批 2:恰在上界的插入算窗口内(旧 150:timestamp <= upperBound)。
        service.startSyncBatch(upper)
        service.onNewMessageInserted(upper)
        assertTrue("上界插入使批次变脏", service.isBatchDirty(upper - 5_000))

        // 批 3(惊讶):低于 lowerBound 的插入仍使批次变脏——clamp 到 upperBound(旧 152
        // Math.max(upperBound, timestamp)),与旧一致如实复刻,不修正(Phase 3 决策点)。
        service.startSyncBatch(upper)
        service.onNewMessageInserted(upper - 1_000)
        assertTrue("窗口内插入必脏:标记被 clamp 到上界(旧 152)", service.isBatchDirty(upper))

        // 批 4(惊讶):晚于上界的插入被静默忽略(旧 150),当前批次保持 clean。
        service.startSyncBatch(upper)
        service.onNewMessageInserted(upper + 9_999)
        assertFalse("超上界插入不弄脏当前批次", service.isBatchDirty(0))
    }

    /** W1d: batchStateIsSingleShotAndEnforcedByAsserts(旧 116/127;改型见类 KDoc)。 */
    @Test
    fun batchState_singleShot_violationThrowsIllegalState() {
        service.startSyncBatch(10_000L)
        assertFalse("clean 批返回 false 且同时消费批次(旧 130/138-139)", service.isBatchDirty(0))
        assertThrows(
            "无开启批次时 isBatchDirty 判违(旧 127 AssertionError → ISE)",
            IllegalStateException::class.java,
        ) { service.isBatchDirty(0) }

        service.startSyncBatch(20_000L)
        assertThrows(
            "批次已开时重复 startSyncBatch 判违(旧 116 AssertionError → ISE)",
            IllegalStateException::class.java,
        ) { service.startSyncBatch(21_000L) }
    }

    /** W1d: isSyncingByUpperBoundDetectsOrphanBatches(旧 234-237)。 */
    @Test
    fun isSyncingByUpperBound_detectsOrphanBatches() {
        service.startSyncBatch(777L)

        assertTrue("当前批次 upperBound 匹配", service.isSyncing(777L))
        assertFalse("不同 upperBound → orphan 批次", service.isSyncing(778L))
        assertThrows("负 upperBound 判违(旧 235 AssertionError → ISE)", IllegalStateException::class.java) {
            service.isSyncing(-1L)
        }

        service.isBatchDirty(0) // 排干,保持状态机闲置
    }

    /** W1d: firstSyncCompletedFlagMirrorsLastSyncTimePref(旧 242-247/318-323)。 */
    @Test
    fun firstSyncCompleted_mirrorsLastSyncTime_reset() = runBlocking {
        assertFalse(service.hasFirstSyncCompleted())

        dataStore.setLastSyncTimestamp(12_345L)
        assertTrue(service.hasFirstSyncCompleted())

        service.resetLastSyncTimestamps()
        assertEquals(-1L, dataStore.getLastSyncTimestamp())
        assertEquals(-1L, dataStore.getLastFullSyncTimestamp())
        assertFalse(service.hasFirstSyncCompleted())
    }

    /** SI-05:首同步 pending 流随 LAST_SYNC 水位翻真/翻假。 */
    @Test
    fun observeInitialSyncPending_trueThenFalse() = runBlocking {
        assertTrue(service.observeInitialSyncPending().first())

        dataStore.setLastSyncTimestamp(12_345L)
        assertFalse(service.observeInitialSyncPending().first())
    }
}
