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
import dev.bipinnatus.messaging.core.domain.SpamFeedbackTrainer
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.abs

/**
 * 在线自适应垃圾模型(u11):哈希字符 n-gram(2/3-gram)特征 + 逻辑回归 SGD
 * 单步更新——纯 Kotlin 零依赖,消费误报/漏报修正事件(翻案/标垃圾)。
 *
 * 设计:
 *  - **特征**:正文小写后的字符 2/3-gram 存在性哈希到 [DIMENSIONS] 桶(CJK 友好,
 *    零分词依赖;哈希取 abs 折半防 Integer.MIN_VALUE 越界);
 *  - **更新**:SGD 单步 `w += lr·(y−p)·x`,幅值帽 [WEIGHT_CAP] 防炸;
 *  - **持久化**:稀疏文本序列化(仅非零权重),经 [store] bytes 搬运——域面不知道
 *    权重细节;加载失败/损坏 = 空模型重来(失败安全);
 *  - **贡献门槛**:trainedCount ≥ [MIN_TRAINED_EVENTS] 才产出分数(冷启动噪声挡板);
 *    阈值 0.9 在消费侧(分析器晋升规则)——模型只捕规则漏网的,不推翻规则判定。
 *
 * 线程形态:单例;score 在接收线程、train 在翻案/标垃圾动作线程——train 内加锁,
 * score 读快照引用(@Volatile 发布)。
 *
 * **u13 离线预训练**:构造可注入 [pretrainedBytes](资产文件 `pretrained_spam_model.bin`,
 * 离线训练器以 v2 同构格式导出);来源优先级 = 用户反馈 store > 预训练资产(用户反馈
 * 永远压过出厂权重)。预训练权重出厂 trainedCount 即 ≥ 门槛 → 冷启动直接出分
 * (用户裁定「直接启用晋升」;门槛 [MIN_TRAINED_EVENTS] 对纯反馈路径保留)。
 * 序列化格式 **v2** 与 v1 布局完全一致、仅版本号不同,deserialize 认两版;
 * serialize 恒写 v2(已含预训练的模型再落盘不得降级)。
 */
@Singleton
class AdaptiveSpamModel @Inject constructor(
    private val store: AdaptiveModelStore,
    private val pretrainedBytes: ByteArray? = null,
) : SpamFeedbackTrainer {

    /** 不可变模型状态(权重稀疏表 + 偏置 + 训练计数;@Volatile 发布)。 */
    @Volatile
    private var state: ModelState

    /** 初始状态来源(true = 资产预训练;供 D1 状态卡与测试断言)。 */
    internal val isPretrained: Boolean

    init {
        // 来源优先级:用户反馈 store > 预训练资产 > 空模型(失败安全:任一坏字节不炸)。
        val stored = runCatching { store.load() }.getOrNull()
        val resolved = decodeOrNull(stored)?.let { it to false }
            ?: decodeOrNull(pretrainedBytes)?.let { it to true }
            ?: (ModelState.empty() to false)
        state = resolved.first
        isPretrained = resolved.second
    }

    /** 当前模型观测快照(D1 状态卡:训练计数/偏置/非零权重/来源)。 */
    fun modelStatus(): ModelStatus {
        val current = state
        return ModelStatus(
            trainedCount = current.trainedCount,
            bias = current.bias,
            nonZeroWeights = current.weights.size,
            fromPretrain = isPretrained && current.trainedCount >= MIN_TRAINED_EVENTS,
        )
    }

    private fun decodeOrNull(bytes: ByteArray?): ModelState? =
        bytes?.let { runCatching { deserialize(it) }.getOrNull() }

    /**
     * 模型对 [body] 的垃圾分(0..1);**训练计数未达门槛返回 null**(冷启动挡板,
     * 消费侧以 null = 模型不参与)。
     */
    fun score(body: String): Float? {
        val current = state
        if (current.trainedCount < MIN_TRAINED_EVENTS) return null
        return sigmoid(logit(current, body))
    }

    /** u11:单步在线更新(SGD;异常由调用方兜底,本类不吞),返回更新后计数. */
    override fun train(body: String, isSpam: Boolean): Int {
        synchronized(this) {
            val current = state
            val p = sigmoid(logit(current, body))
            val y = if (isSpam) 1f else 0f
            val delta = LEARNING_RATE * (y - p)
            val weights = current.weights.toMutableMap()
            for (index in featureIndices(body)) {
                val updated = (weights[index] ?: 0f) + delta * FEATURE_VALUE
                weights[index] = updated.coerceIn(-WEIGHT_CAP, WEIGHT_CAP)
            }
            val newBias = (current.bias + delta).coerceIn(-WEIGHT_CAP, WEIGHT_CAP)
            val newState = ModelState(
                bias = newBias,
                weights = weights,
                trainedCount = current.trainedCount + 1,
            )
            state = newState
            runCatching { store.save(serialize(newState)) }
                .onFailure { /* 持久化失败不影响内存模型,只丢跨进程恢复 */ }
            return newState.trainedCount
        }
    }

    /** 线性判别值(权重和 + 偏置;score 与 train 的共享内积形态)。 */
    private fun logit(current: ModelState, body: String): Float {
        var z = current.bias
        for (index in featureIndices(body)) {
            z += (current.weights[index] ?: 0f) * FEATURE_VALUE
        }
        return z
    }

    /** 测试专用:第一个特征桶(避免测试手抄哈希与实现漂移;生产路径不走此面)。 */
    internal fun featureBucketsForTest(body: String): Int = featureIndices(body).first()

    /** 特征桶序(去重后的 2/3-gram 哈希;单条消息特征量级 < 数百,稀疏安全)。 */
    private fun featureIndices(body: String): List<Int> {
        val normalized = body.lowercase()
        val indices = LinkedHashSet<Int>()
        for (n in NGRAM_SIZES) {
            if (normalized.length < n) continue
            for (start in 0..normalized.length - n) {
                val gram = normalized.substring(start, start + n)
                indices.add(abs(gram.hashCode() % DIMENSIONS))
            }
        }
        return indices.toList()
    }

    /**
     * 稀疏文本序列化(u13 起恒写 v2;v1/v2 布局一致,仅版本号不同——存量 v1 文件仍可读,
     * 再落盘统一升 v2,防止含预训练权重的模型被降级回写)。
     */
    private fun serialize(state: ModelState): ByteArray {
        val bytes = ByteArrayOutputStream()
        DataOutputStream(bytes).use { out ->
            out.writeByte(FORMAT_VERSION_V2)
            out.writeInt(state.trainedCount)
            out.writeFloat(state.bias)
            out.writeInt(state.weights.size)
            state.weights.forEach { (index, weight) ->
                out.writeInt(index)
                out.writeFloat(weight)
            }
        }
        return bytes.toByteArray()
    }

    private fun deserialize(bytes: ByteArray): ModelState =
        DataInputStream(ByteArrayInputStream(bytes)).use { input ->
            val version = input.readByte().toInt()
            require(version == FORMAT_VERSION_V1 || version == FORMAT_VERSION_V2) {
                "未知模型格式版本 $version"
            }
            val trainedCount = input.readInt()
            val bias = input.readFloat()
            val size = input.readInt()
            val weights = mutableMapOf<Int, Float>()
            repeat(size) {
                weights[input.readInt()] = input.readFloat()
            }
            ModelState(bias = bias, weights = weights, trainedCount = trainedCount)
        }

    /** 模型观测快照(D1 状态卡消费;不进门禁分支、不进域契约)。 */
    data class ModelStatus(
        val trainedCount: Int,
        val bias: Float,
        val nonZeroWeights: Int,
        val fromPretrain: Boolean,
    )

    /** 不可变模型状态(权重稀疏表 + 偏置 + 训练计数)。 */
    private data class ModelState(
        val bias: Float,
        val weights: Map<Int, Float>,
        val trainedCount: Int,
    ) {
        companion object {
            fun empty() = ModelState(bias = 0f, weights = emptyMap(), trainedCount = 0)
        }
    }

    internal companion object {
        /** 特征桶数(2^12;4096 桶 × Float = 16KB 满载,稀疏实际远小)。 */
        const val DIMENSIONS = 4096

        /** n-gram 阶(字符 2/3-gram)。 */
        val NGRAM_SIZES = listOf(2, 3)

        /** 存在性特征值。 */
        const val FEATURE_VALUE = 1f

        const val LEARNING_RATE = 0.1f

        /** 权重幅值帽(防单特征爆权重)。 */
        const val WEIGHT_CAP = 8f

        /** 贡献门槛:训练事件 ≥ 10 才出分(冷启动噪声挡板)。 */
        internal const val MIN_TRAINED_EVENTS = 10

        /** v1(u11 反馈模型)/ v2(u13 离线预训练)布局一致,仅版本号增 1。 */
        const val FORMAT_VERSION_V1 = 1
        const val FORMAT_VERSION_V2 = 2
        /** 兼容别名(旧测试/外部引用);新代码用 V2。 */
        const val FORMAT_VERSION = FORMAT_VERSION_V2

        fun sigmoid(z: Float): Float = 1f / (1f + kotlin.math.exp(-z))
    }
}
