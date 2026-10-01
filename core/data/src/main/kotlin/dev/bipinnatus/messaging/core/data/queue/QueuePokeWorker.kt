package dev.bipinnatus.messaging.core.data.queue

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import dev.bipinnatus.messaging.core.domain.QueueTrigger

/**
 * WorkManager 扳机 Worker(phase-3 Y2,ADR-0002 决定 2):发送扳机为 expedited 一次性
 * 任务,约束面:网络 **NOT_REQUIRED**(短信走 radio,不依赖 data network)、不要求充电
 * (MMS 下载扳机的网络约束见 [buildMmsRequest];ADR-0002 决定 2 的车道化措辞已经
 * V 评审修订落实)。
 *
 * **Y3 接线点**:[onPoke] 钩子在 Y2 为 null(worker 直接成功返回);Y3 装配 SendQueueEngine
 * 单例时注入 `onPoke = { subId -> engine.poke(subId) }` 形态的桥(引擎侧路由函数;
 * 票面"暂不用 Hilt——Y1 票管 DI,提供构造函数注入形态,Y3 接线时装配")。
 * WorkManager 不会保留非静态引用,本钩子注册即进程生命周期内有效,进程重建后由 Y3 的
 * Application 装配路径重挂。
 *
 * Robolectric 侧测试用 androidx.work:work-testing(本票向 catalog 追加,见
 * build.gradle.kts 注释)。
 */
class QueuePokeWorker(
    context: Context,
    parameters: WorkerParameters,
) : CoroutineWorker(context, parameters) {

    override suspend fun doWork(): Result {
        val subId = inputData.getInt(KEY_SUB_ID, DEFAULT_SUB_ID)
        if (inputData.getBoolean(KEY_MMS_LANE, false)) {
            onMmsPoke?.invoke(subId)
        } else {
            onPoke?.invoke(subId)
        }
        return Result.success()
    }

    companion object {
        const val KEY_SUB_ID: String = "sub_id"
        const val DEFAULT_SUB_ID: Int = -1

        /** 车道标记(Z2):true = MMS 下载车道(回程走 [onMmsPoke])。 */
        const val KEY_MMS_LANE: String = "mms_lane"

        /** 唯一工作名(expedited 扳机收敛:同订阅多扳机合并为一次排队)。 */
        fun uniqueNameOf(subId: Int): String = "queue_poke_sub_$subId"

        /** MMS 下载车道的唯一工作名(Z2;独立命名空间,不与发送扳机互相 REPLACE)。 */
        fun uniqueMmsNameOf(subId: Int): String = "queue_mms_poke_sub_$subId"

        /** Y3 接线点(见类 KDoc);Y2 测试以 TestListenableWorkerBuilder 注入验证。 */
        @JvmStatic
        @Volatile
        var onPoke: ((Int) -> Unit)? = null

        /** MMS 下载车道的回程接线点(Z2;QueueEngineAccess.hookPokeWorker 挂 engine::pokeDownload)。 */
        @JvmStatic
        @Volatile
        var onMmsPoke: ((Int) -> Unit)? = null

        /**
         * expedited + 零网络约束 + 不要求充电(票面;约束细节见类 KDoc)。
         * expedited 与 initialDelay 互斥(WorkManager 硬约束"Expedited jobs cannot be
         * delayed"):立即扳机走 expedited;退避延迟扳机(分钟级重试,ADR-0002 决定 2)
         * 走普通一次性延迟任务——延迟场景不存在配额紧迫性,与 ADR 语义一致。
         */
        fun buildRequest(subId: Int, delayMillis: Long = 0L) =
            OneTimeWorkRequestBuilder<QueuePokeWorker>()
                .setInputData(workDataOf(KEY_SUB_ID to subId))
                .apply {
                    if (delayMillis <= 0L) {
                        setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
                    } else {
                        setInitialDelay(java.time.Duration.ofMillis(delayMillis))
                    }
                }
                .setConstraints(
                    Constraints.Builder()
                        .setRequiredNetworkType(NetworkType.NOT_REQUIRED) // SMS:网络 not_required
                        .setRequiresCharging(false)
                        .build(),
                )
                .addTag(TAG)
                .build()

        /**
         * MMS 下载车道的请求(Z2):**带 NETWORK_CONNECTED 约束**(MMS 走数据网络;
         * 网络未通任务挂起,通网自动执行,替代旧 ConnectivityListener register 路径,
         * ProcessPendingMessagesAction.java:109-127。ADR-0002 决定 2 的车道化扳机措辞
         * 已经 V 评审修订落入 ADR 正文)。下载无 shortService 需求,恒普通一次性任务
         * (expedited 与延迟互斥的约束与发送扳机一致;立即扳机经 [enqueueMms] 的
         * delay=0 路径,同样普通任务——下载不在 FGS 配额语义内)。
         */
        fun buildMmsRequest(subId: Int, delayMillis: Long = 0L) =
            OneTimeWorkRequestBuilder<QueuePokeWorker>()
                .setInputData(
                    workDataOf(KEY_SUB_ID to subId, KEY_MMS_LANE to true),
                )
                .apply {
                    if (delayMillis > 0L) {
                        setInitialDelay(java.time.Duration.ofMillis(delayMillis))
                    }
                }
                .setConstraints(
                    Constraints.Builder()
                        .setRequiredNetworkType(NetworkType.CONNECTED) // MMS:数据网络
                        .setRequiresCharging(false)
                        .build(),
                )
                .addTag(TAG)
                .build()

        /**
         * 扳机入队:唯一工作 + REPLACE(新扳机取代在队旧扳机——镜像旧码
         * unregister→register 的"清旧闹钟、排新闹钟"语义,ProcessPendingMessagesAction.java:79/:163;
         * 立即扳机不被在队延迟扳机拖住,新退避取代旧退避)。
         * 票面所称 "enqueueUniqueExpeditedWork" 在 WorkManager 2.12 API 面上的实际形态 =
         * [WorkManager.enqueueUniqueWork] + 请求级 setExpedited(expedited 是 WorkRequest
         * 的属性,且与 initialDelay 互斥,见 buildRequest;票面语义"expedited 一次性扳机"
         * 保留在立即路径)。
         */
        fun enqueue(context: Context, subId: Int, delayMillis: Long = 0L) {
            WorkManager.getInstance(context).enqueueUniqueWork(
                uniqueNameOf(subId),
                ExistingWorkPolicy.REPLACE,
                buildRequest(subId, delayMillis),
            )
        }

        /** MMS 下载车道扳机入队(Z2;唯一工作 + REPLACE,语义同 [enqueue])。 */
        fun enqueueMms(context: Context, subId: Int, delayMillis: Long = 0L) {
            WorkManager.getInstance(context).enqueueUniqueWork(
                uniqueMmsNameOf(subId),
                ExistingWorkPolicy.REPLACE,
                buildMmsRequest(subId, delayMillis),
            )
        }

        const val TAG: String = "queue_poke"
    }
}

/**
 * [QueueTrigger] 的 WorkManager 实现(ADR-0002 决定 2):expedited 一次性任务扳机,
 * 分钟级重试用 setInitialDelay 的一次性延迟任务(替代旧 AlarmManager
 * ELAPSED_REALTIME_WAKEUP 精确闹钟路径,ProcessPendingMessagesAction.java:137-164 退役)。
 */
class WorkManagerQueueTrigger(private val context: Context) : QueueTrigger {

    override fun pokeNow(subId: Int) {
        QueuePokeWorker.enqueue(context, subId)
    }

    override fun pokeAfter(delayMillis: Long, subId: Int) {
        QueuePokeWorker.enqueue(context, subId, delayMillis)
    }

    override fun pokeMmsNow(subId: Int) {
        QueuePokeWorker.enqueueMms(context, subId)
    }

    override fun pokeMmsAfter(delayMillis: Long, subId: Int) {
        QueuePokeWorker.enqueueMms(context, subId, delayMillis)
    }
}
