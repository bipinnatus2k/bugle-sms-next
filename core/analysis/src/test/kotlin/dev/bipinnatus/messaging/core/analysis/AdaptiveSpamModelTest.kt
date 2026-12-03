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
package dev.bipinnatus.messaging.core.analysis

import dev.bipinnatus.messaging.core.domain.AdaptiveModelStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 在线自适应模型单测(u11):冷启动 null 挡板、SGD 方向性(翻案拉低/标垃圾拉高)、
 * 序列化往返、持久化失败安全。内存 store 替身驱动。
 */
class AdaptiveSpamModelTest {

    /** 内存 store 替身(记录 save 次数;可注入损坏字节驱动失败安全)。 */
    private class MemoryStore : AdaptiveModelStore {
        var bytes: ByteArray? = null
        var failLoad = false
        var saves = 0

        override fun load(): ByteArray? = if (failLoad) {
            ByteArray(3) { 0x7f } // 必然解析失败的垃圾
        } else {
            bytes
        }

        override fun save(bytes: ByteArray) {
            this.bytes = bytes
            saves++
        }
    }

    /** 达到贡献门槛的替身构造(训练 [AdaptiveSpamModel.MIN_TRAINED_EVENTS] 次噪声)。 */

    @Test
    fun untrainedModel_returnsNull() {
        val model = AdaptiveSpamModel(MemoryStore())
        assertNull("冷启动挡板:未达训练门槛不产出分数", model.score("任何正文"))
    }

    @Test
    fun markSpamFeedback_raisesScoreForSimilarBody() {
        val store = MemoryStore()
        val model = AdaptiveSpamModel(store)
        // 20 次 = 门槛 2 倍:测试正文与训练正文仅共享部分 n-gram,需足量累计
        // (bias 也在累计)才能让"同类但不同文"的得分过阈值。
        repeat(AdaptiveSpamModel.MIN_TRAINED_EVENTS * 2) {
            model.train("中奖了点击领取奖金", isSpam = true)
        }
        val score = model.score("又一条中奖了点击领取奖金的短信")
        assertNotNull(score)
        assertTrue("垃圾样本训练后同类正文得分上升", score!! > 0.9f)
    }

    @Test
    fun markNotSpamFeedback_lowersScoreForSameBody() {
        val store = MemoryStore()
        val model = AdaptiveSpamModel(store)
        repeat(AdaptiveSpamModel.MIN_TRAINED_EVENTS) {
            model.train("购物促销信息", isSpam = true)
        }
        assertTrue(model.score("购物促销信息")!! > 0.9f)
        // 翻案修正(误报回流):同正文标 clean,分数回落到阈值之下。
        repeat(AdaptiveSpamModel.MIN_TRAINED_EVENTS) {
            model.train("购物促销信息", isSpam = false)
        }
        assertTrue(
            "clean 修正后同正文分数回落",
            model.score("购物促销信息")!! < 0.5f,
        )
    }

    @Test
    fun serializationRoundTrip_preservesKnowledge() {
        val store = MemoryStore()
        val model = AdaptiveSpamModel(store)
        repeat(AdaptiveSpamModel.MIN_TRAINED_EVENTS) {
            model.train("中奖了点击领取奖金", isSpam = true)
        }
        val before = model.score("又一条中奖了点击领取奖金的短信")!!

        // 新实例从同 store 加载(跨进程恢复形态);同一正文 → 分数必须逐位一致。
        val restored = AdaptiveSpamModel(store)
        val after = restored.score("又一条中奖了点击领取奖金的短信")!!
        assertEquals("序列化往返保知识", before, after, 0.0001f)
        assertEquals(store.saves, 10)
    }

    @Test
    fun corruptedStore_loadsAsEmpty() {
        val store = MemoryStore().apply { failLoad = true }
        val model = AdaptiveSpamModel(store)
        assertNull("损坏字节 = 空模型重来(失败安全)", model.score("任何正文"))
    }
}
