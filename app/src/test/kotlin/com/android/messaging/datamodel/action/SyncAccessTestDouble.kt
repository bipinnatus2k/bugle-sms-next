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
package com.android.messaging.datamodel.action

import dev.bipinnatus.messaging.core.data.di.SyncAccess
import dev.bipinnatus.messaging.core.domain.SyncResult
import dev.bipinnatus.messaging.core.domain.SyncService

/**
 * S6/C3 测试替身:legacy 动作路径经 [SyncAccess] 触达同步服务,而特征测试无 Hilt 图
 * (CharacterizationTestApplication 是 no-op Application)——与 [QueueEngineAccess.testOverride]
 * 同一纪律,由 CharacterizationTestRule 在每测试安装/清除。
 *
 * 记录型(非行为型):[RecordingSyncService.insertedTimestamps] 收集
 * [SyncService.onNewMessageInserted] 喂点,供需要断言脏标记喂点的测试使用;
 * 其余方法按"未同步、可立即重试"的惰性默认实现。
 */
object SyncAccessTestDouble {

    val instance = RecordingSyncService()

    fun install() {
        SyncAccess.testOverride = instance
        instance.insertedTimestamps.clear()
    }

    fun clear() {
        SyncAccess.testOverride = null
    }
}

class RecordingSyncService : SyncService {

    val insertedTimestamps = mutableListOf<Long>()

    override fun onNewMessageInserted(timestamp: Long) {
        insertedTimestamps.add(timestamp)
    }

    override suspend fun sync(full: Boolean, startTimestamp: Long): SyncResult =
        SyncResult(started = false)

    override suspend fun shouldSync(full: Boolean, startTimestamp: Long): Boolean = false

    override fun startSyncBatch(upperBoundTimestamp: Long) = Unit

    override fun isBatchDirty(lowerBoundTimestamp: Long): Boolean = false

    override fun complete() = Unit

    override fun isSyncing(): Boolean = false

    override fun isSyncing(upperBoundTimestamp: Long): Boolean = false

    override suspend fun delayUntilFullSync(startTimestamp: Long): Long = 0L

    override suspend fun hasFirstSyncCompleted(): Boolean = false

    override suspend fun resetLastSyncTimestamps() = Unit

    override fun observeInitialSyncPending(): kotlinx.coroutines.flow.Flow<Boolean> =
        kotlinx.coroutines.flow.flowOf(false)
}
