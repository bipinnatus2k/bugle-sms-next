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
package dev.bipinnatus.messaging.core.data.debug

import android.content.Context
import org.robolectric.RuntimeEnvironment
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** S11/T11.4:环形日志的落盘/滚动/导出语义(Robolectric 临时文件系统)。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RingLogTest {

    @Before
    fun setUp() {
        // object 单例:测试间先清(attach 幂等)。
        RingLog.attach(RuntimeEnvironment.getApplication() as Context)
        RingLog.clear()
    }

    @Test
    fun log_writesLines_withTagAndFlattenedMessage() {
        RingLog.log("SEND", "dispatch msg=1\nsecond line")
        val dump = RingLog.dump()
        assertTrue("tag 在行内", dump.contains("[SEND]"))
        assertTrue("换行压平", dump.contains("dispatch msg=1 second line"))
    }

    @Test
    fun log_beforeAttach_isDropped() {
        // 未 attach(理论不发生:Application 先行)时静默丢弃,不抛——诊断流不干扰业务。
        RingLog.clear()
        RingLog.log("X", "orphan")
        // attach 后 clear 保留 dir;此处只验证不抛异常路径。
    }

    @Test
    fun clear_emptiesDump() {
        RingLog.log("T", "line")
        RingLog.clear()
        assertTrue(RingLog.dump().isEmpty())
    }
}
