package dev.bipinnatus.messaging.core.data.queue

import android.content.Context
import androidx.work.Configuration
import androidx.work.NetworkType
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.testing.TestListenableWorkerBuilder
import androidx.work.testing.WorkManagerTestInitHelper
import androidx.work.workDataOf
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
import java.util.Collections

/**
 * WorkManager 扳机测试(phase-3 Y2;票面:expedited 扳机,网络 not_required,SMS;
 * Robolectric 下用 androidx.work:work-testing——本票向 catalog 追加该条目,已注明)。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class QueuePokeWorkerTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication() as Context
    }

    @After
    fun tearDown() {
        QueuePokeWorker.onPoke = null
        QueuePokeWorker.onMmsPoke = null
    }

    @Test
    fun worker_invokesPokeHook_withSubIdFromInput() = runTest {
        val poked = Collections.synchronizedList(mutableListOf<Int>())
        QueuePokeWorker.onPoke = { subId -> poked.add(subId) } // Y3 接线点的形态验证

        val worker = TestListenableWorkerBuilder<QueuePokeWorker>(context)
            .setInputData(workDataOf(QueuePokeWorker.KEY_SUB_ID to 7))
            .build()
        val result = worker.doWork()

        assertEquals(listOf(7), poked)
        assertEquals(result, androidx.work.ListenableWorker.Result.success())
    }

    @Test
    fun trigger_enqueuesUniqueExpeditedWork_noNetworkConstraint_andReplaces() {
        WorkManagerTestInitHelper.initializeTestWorkManager(
            context,
            Configuration.Builder().build(),
        )
        val workManager = WorkManager.getInstance(context)
        val trigger = WorkManagerQueueTrigger(context)

        trigger.pokeNow(3)
        trigger.pokeAfter(60_000L, 3) // 同订阅重复扳机:REPLACE 取代(唯一工作仍恰一条)

        val infos = workManager
            .getWorkInfosForUniqueWork(QueuePokeWorker.uniqueNameOf(3))
            .get()
        assertEquals(1, infos.size)
        val info = infos[0]
        assertEquals(WorkInfo.State.ENQUEUED, info.state) // 延迟扳机在队等待
        // SMS 约束面(票面):网络 not_required、不要求充电(Z2 注:MMS 网络约束归下载
        // 车道专用扳机,见下一条)。
        assertEquals(NetworkType.NOT_REQUIRED, info.constraints.requiredNetworkType)
        assertFalse(info.constraints.requiresCharging())
    }

    @Test
    fun worker_routesMmsLaneInputToMmsHook() = runTest {
        val poked = Collections.synchronizedList(mutableListOf<Int>())
        val mmsPoked = Collections.synchronizedList(mutableListOf<Int>())
        QueuePokeWorker.onPoke = { subId -> poked.add(subId) }
        QueuePokeWorker.onMmsPoke = { subId -> mmsPoked.add(subId) }

        val worker = TestListenableWorkerBuilder<QueuePokeWorker>(context)
            .setInputData(
                workDataOf(QueuePokeWorker.KEY_SUB_ID to 7, QueuePokeWorker.KEY_MMS_LANE to true),
            )
            .build()
        worker.doWork()

        assertEquals(listOf<Int>(), poked) // 发送车道钩子不受 MMS 车道扳机扰动
        assertEquals(listOf(7), mmsPoked)
    }

    /** 缺省输入腿(P2,票面"QueuePokeWorker 缺省输入"):空 data → subId 落 DEFAULT(-1)、走发送钩子。 */
    @Test
    fun worker_defaultInput_fallsBackToSendLaneWithDefaultSubId() = runTest {
        val poked = Collections.synchronizedList(mutableListOf<Int>())
        val mmsPoked = Collections.synchronizedList(mutableListOf<Int>())
        QueuePokeWorker.onPoke = { subId -> poked.add(subId) }
        QueuePokeWorker.onMmsPoke = { subId -> mmsPoked.add(subId) }

        val worker = TestListenableWorkerBuilder<QueuePokeWorker>(context).build()
        val result = worker.doWork()

        assertEquals(listOf(QueuePokeWorker.DEFAULT_SUB_ID), poked)
        assertEquals(listOf<Int>(), mmsPoked)
        assertEquals(result, androidx.work.ListenableWorker.Result.success())
    }

    /** 缺省输入腿(P2):mms_lane 缺省 = false → 即便有 sub_id 也走发送钩子。 */
    @Test
    fun worker_mmsLaneAbsent_defaultsToSendLane() = runTest {
        val poked = Collections.synchronizedList(mutableListOf<Int>())
        val mmsPoked = Collections.synchronizedList(mutableListOf<Int>())
        QueuePokeWorker.onPoke = { subId -> poked.add(subId) }
        QueuePokeWorker.onMmsPoke = { subId -> mmsPoked.add(subId) }

        val worker = TestListenableWorkerBuilder<QueuePokeWorker>(context)
            .setInputData(workDataOf(QueuePokeWorker.KEY_SUB_ID to 9))
            .build()
        worker.doWork()

        assertEquals(listOf(9), poked)
        assertEquals(listOf<Int>(), mmsPoked)
    }

    /** 缺省输入腿(P2):钩子未接线(Y3 前/进程重建窗口)→ 仍 success,不崩。 */
    @Test
    fun worker_hooksUnwired_stillSucceeds() = runTest {
        QueuePokeWorker.onPoke = null
        QueuePokeWorker.onMmsPoke = null

        val worker = TestListenableWorkerBuilder<QueuePokeWorker>(context)
            .setInputData(workDataOf(QueuePokeWorker.KEY_SUB_ID to 7))
            .build()
        val result = worker.doWork()

        assertEquals(result, androidx.work.ListenableWorker.Result.success())
    }

    @Test
    fun mmsTrigger_enqueuesNetworkConstrainedTask_andReplaces() {
        WorkManagerTestInitHelper.initializeTestWorkManager(
            context,
            Configuration.Builder().build(),
        )
        val workManager = WorkManager.getInstance(context)
        val trigger = WorkManagerQueueTrigger(context)

        trigger.pokeMmsNow(5)
        trigger.pokeMmsAfter(60_000L, 5) // 同订阅重复扳机:REPLACE 取代(独立命名空间)

        val infos = workManager
            .getWorkInfosForUniqueWork(QueuePokeWorker.uniqueMmsNameOf(5))
            .get()
        assertEquals(1, infos.size)
        val info = infos[0]
        assertEquals(WorkInfo.State.ENQUEUED, info.state)
        // MMS 约束面(Z2,ADR-0002 决定 2 的 MMS 措辞):NETWORK_CONNECTED——网络未通
        // 任务挂起、通网自动执行(旧 ConnectivityListener register 路径的 WM 对应物)。
        assertEquals(NetworkType.CONNECTED, info.constraints.requiredNetworkType)
        // MMS 扳机与发送扳机互不 REPLACE(独立唯一工作名)
        val sendInfos = workManager
            .getWorkInfosForUniqueWork(QueuePokeWorker.uniqueNameOf(5))
            .get()
        assertEquals(0, sendInfos.size)
    }
}
