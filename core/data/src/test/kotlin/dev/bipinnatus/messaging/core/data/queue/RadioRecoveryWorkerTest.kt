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
import androidx.work.Configuration
import androidx.work.WorkManager
import androidx.work.testing.TestListenableWorkerBuilder
import androidx.work.testing.WorkManagerTestInitHelper
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.Collections

/** S11/T11.2:无线电恢复扳机的 worker 回程与周期注册(work-testing,QueuePokeWorkerTest 同型)。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RadioRecoveryWorkerTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication() as Context
    }

    @After
    fun tearDown() {
        RadioRecoveryWorker.onRecover = null
    }

    @Test
    fun worker_invokesRecoverHook() = runTest {
        val calls = Collections.synchronizedList(mutableListOf<Unit>())
        RadioRecoveryWorker.onRecover = { calls.add(Unit) }

        val result = TestListenableWorkerBuilder<RadioRecoveryWorker>(context).build().doWork()

        assertEquals(1, calls.size)
        assertEquals(androidx.work.ListenableWorker.Result.success(), result)
    }

    @Test
    fun ensurePeriodic_registersUniqueConnectedWork() {
        WorkManagerTestInitHelper.initializeTestWorkManager(
            context,
            Configuration.Builder().build(),
        )
        RadioRecoveryWorker.ensurePeriodic(context)
        RadioRecoveryWorker.ensurePeriodic(context) // KEEP:幂等

        val infos = WorkManager.getInstance(context)
            .getWorkInfosForUniqueWork("radio_recovery_poke").get()
        assertEquals(1, infos.size)
        assertNotNull(infos.single())
    }
}
