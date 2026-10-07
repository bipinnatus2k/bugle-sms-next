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
package dev.bipinnatus.messaging.core.data

import dev.bipinnatus.messaging.core.domain.MessagingNotifier
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 合流通知刷新器(S11/T11.5 的 sync 导入腿):高频"新消息落库"事件(sync 批量导入
 * 每行一调)合并为一次尾部重建——挂起窗口内的新调用只续期标志,窗口结束后单次
 * [MessagingNotifier.updateMessages](静默;通知重建按 read=0 全量重发,幂等)。
 *
 * 事件源 = DataModule 的 onNewMessageInserted 接线(编排器导入/发送/接收共用的
 * "行已插入"回调);接收单条的即时刷新在 ReceiveSmsUseCase 已有,本面只兜批量导入。
 */
@Singleton
class NotificationRefresher @Inject constructor(
    private val notifier: MessagingNotifier,
) {

    private val pending = AtomicBoolean(false)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** 请求一次合流刷新(幂等;805ms 尾部窗口内的重复请求合并)。 */
    fun schedule() {
        if (pending.compareAndSet(false, true)) {
            scope.launch {
                delay(COALESCE_WINDOW_MS)
                pending.set(false)
                runCatching { notifier.updateMessages(silent = true) }
                    .onFailure { android.util.Log.w("NotificationRefresher", "rebuild failed", it) }
            }
        }
    }

    private companion object {
        /** 合流窗口:sync 导入行间隔的量级(毫秒),批量导入收敛为常数次重建。 */
        const val COALESCE_WINDOW_MS = 805L
    }
}
