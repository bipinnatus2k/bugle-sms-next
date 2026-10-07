/*
 * Copyright (C) 2026 The Android Open Source Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package dev.bipinnatus.messaging.core.data.queue

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import dev.bipinnatus.messaging.core.data.debug.RingLog
import java.util.concurrent.TimeUnit

/**
 * 无线电恢复扳机(S11/T11.2):飞行模式关闭/蜂窝网络恢复后唤醒队列续发可重试行
 * (4/7)。缺陷面 = 进程死亡后退避 poke 链断裂,关飞行模式无任何唤醒源(真机批注:
 * "再关闭飞行模式,队列等一会"仍不结算)。两腿:
 *
 *  - **进程内**([RadioRecoveryMonitor]):蜂窝网络 available 回调 → 即时扳机(低延迟腿);
 *  - **进程外兜底**([RadioRecoveryWorker] 周期):进程死亡重启后周期兜底(≥15min,WM
 *    下限),约束 = 网络连接(飞行模式下不空转)。
 *
 * 两腿都汇入 [onRecover] 钩子(装配 = `engine::pokeRecoverable`);引擎侧自守卫
 * (无可续发行即 no-op),空转成本 = 一次 DAO 计数。
 */
class RadioRecoveryWorker(
    context: Context,
    parameters: WorkerParameters,
) : CoroutineWorker(context, parameters) {

    override suspend fun doWork(): Result {
        onRecover?.invoke()
        return Result.success()
    }

    companion object {
        private const val UNIQUE_NAME = "radio_recovery_poke"

        /** 进程生命周期接线点(生产 = QueueEngineAccess 挂 engine::pokeRecoverable)。 */
        @JvmStatic
        @Volatile
        var onRecover: (() -> Unit)? = null

        /** 周期兜底(幂等注册,KEEP);15min = WorkManager 周期下限。 */
        fun ensurePeriodic(context: Context) {
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                UNIQUE_NAME,
                ExistingPeriodicWorkPolicy.KEEP,
                PeriodicWorkRequestBuilder<RadioRecoveryWorker>(15, TimeUnit.MINUTES)
                    .setConstraints(
                        Constraints.Builder()
                            .setRequiredNetworkType(NetworkType.CONNECTED)
                            .build(),
                    )
                    .build(),
            )
        }
    }
}

/** 进程内蜂窝恢复监视(API 26+ 默认网络回调;注册失败按无扳机降级,不抛)。 */
class RadioRecoveryMonitor(private val context: Context) {

    fun start(onRecover: () -> Unit) {
        try {
            val connectivity =
                context.getSystemService(ConnectivityManager::class.java) ?: return
            val request = NetworkRequest.Builder()
                .addTransportType(NetworkCapabilities.TRANSPORT_CELLULAR)
                .build()
            connectivity.registerNetworkCallback(
                request,
                object : ConnectivityManager.NetworkCallback() {
                    override fun onAvailable(network: Network) {
                        RingLog.log("TRIGGER", "cellular available → recovery poke")
                        onRecover()
                    }
                },
            )
            RingLog.log("TRIGGER", "radio recovery monitor started")
        } catch (e: Exception) {
            RingLog.log("TRIGGER", "radio recovery monitor unavailable: $e")
        }
    }
}
