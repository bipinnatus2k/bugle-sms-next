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

    // ---- u13:离线预训练(资产兜底 / 用户反馈优先 / 直接启用)------------------

    /** 以 v2 布局内存拼装的预训练替身(大 trainedCount 使其直接过门槛)。 */
    private fun fakePretrainedBytes(bias: Float = 0f, weight: Float = 4f): ByteArray {
        // 复用一条真实参与训练正文的桶:用模型自身算桶比手抄哈希更稳(trust the impl)。
        val probe = AdaptiveSpamModel(MemoryStore())
        val bucket = probe.featureBucketsForTest("中奖")
        val out = java.io.ByteArrayOutputStream()
        java.io.DataOutputStream(out).use { d ->
            d.writeByte(AdaptiveSpamModel.FORMAT_VERSION_V2)
            d.writeInt(192666)
            d.writeFloat(bias)
            d.writeInt(1)
            d.writeInt(bucket)
            d.writeFloat(weight)
        }
        return out.toByteArray()
    }

    @Test
    fun pretrainedAsset_scoresImmediatelyWithoutFeedback() {
        val model = AdaptiveSpamModel(MemoryStore(), fakePretrainedBytes())
        assertTrue("预训练来源标记", model.isPretrained)
        assertTrue("出厂即过门槛直接出分(直接启用)", model.score("中奖了")!! > 0.9f)
        assertEquals(192666, model.modelStatus().trainedCount)
        assertTrue(model.modelStatus().fromPretrain)
    }

    @Test
    fun storedFeedback_winsOverPretrainedAsset() {
        val store = MemoryStore()
        val feedback = AdaptiveSpamModel(store)
        repeat(AdaptiveSpamModel.MIN_TRAINED_EVENTS) {
            feedback.train("正常通知正文", isSpam = false)
        }
        // 同 store 新实例 + 预训练资产:必须读 store(反馈优先),不得被资产盖过。
        val model = AdaptiveSpamModel(store, fakePretrainedBytes())
        assertTrue("反馈优先于资产", !model.isPretrained)
        assertEquals(10, model.modelStatus().trainedCount)
    }

    @Test
    fun v1Bytes_stillDecode() {
        val store = MemoryStore()
        val trained = AdaptiveSpamModel(store)
        repeat(AdaptiveSpamModel.MIN_TRAINED_EVENTS) {
            trained.train("中奖了点击领取奖金", isSpam = true)
        }
        val v1 = store.bytes!!.copyOf().apply { this[0] = 1 }
        val restored = AdaptiveSpamModel(object : AdaptiveModelStore {
            override fun load(): ByteArray? = v1
            override fun save(bytes: ByteArray) = Unit
        })
        assertNotNull("v1 存量字节仍可读", restored.score("中奖了点击领取奖金"))
    }
}
