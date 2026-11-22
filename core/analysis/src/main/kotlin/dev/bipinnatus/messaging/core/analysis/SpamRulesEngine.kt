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

/**
 * 垃圾规则计分结果(u9 T1)。points = 命中规则权重和;isSpam = 计分过阈值;
 * normalizedScore = 0..1 观测值(门禁只读 isSpam,score 供 RingLog/垃圾箱排序)。
 */
data class SpamEvaluation(
    val points: Int,
    val isSpam: Boolean,
    val normalizedScore: Float,
)

/**
 * 垃圾规则包(u9 T1;clean-room 自写——FBS 数据集无许可证不可借词表,票面 §2):
 * 中文垃圾短信关键词计分,阈值裁决。
 *
 * 设计:
 *  - 每条规则 = (短语, 权重);命中即累加,权重和 ≥ [SPAM_THRESHOLD_POINTS] 判 SPAM;
 *  - 强信号短语(权重 2)单发即拦:营销退订尾(正规群发模板的身份证)、发票代开、
 *    套现/下款、中奖/博彩、刷单;
 *  - 弱信号短语(权重 1)需双发:贷款/免息/放款、优惠券/满减/秒杀、兼职/返现、
 *    税点/发票、兑奖/幸运、移民/包过——单发弱信号常见于正常通知,不拦;
 *  - **词表是起点不是终点**:误报/漏报调优走真机 RingLog 读数(票面 §6.4),
 *    规则阈值恒 2(改阈值 = 改常量,词表增删不动结构)。
 *
 * 刻意不做(票面 §3.1 范围裁定):发送方地址特征(银行/运营商通知同为 106/95 短号,
 *  地址维度误伤不可控);URL 特征(正规短信普遍带链)。模型特征位留给 T6。
 */
class SpamRulesEngine {

    /**
     * 对 [body] 计分。纯函数:无 IO、无异常出口、大小写敏感(中文词表无大小写面)。
     */
    fun evaluate(body: String): SpamEvaluation {
        var points = 0
        for ((phrase, weight) in RULES) {
            if (phrase in body) points += weight
        }
        val isSpam = points >= SPAM_THRESHOLD_POINTS
        val normalized = (points.toFloat() / SPAM_THRESHOLD_POINTS).coerceAtMost(FULL_SCORE)
        return SpamEvaluation(points = points, isSpam = isSpam, normalizedScore = normalized)
    }

    private companion object {
        /** 判定阈值:权重和 ≥ 2 → SPAM(强信号单发/弱信号双发)。 */
        private const val SPAM_THRESHOLD_POINTS = 2

        private const val FULL_SCORE = 1f

        /** 规则表(短语 → 权重);详见类 KDoc 的强弱分档。 */
        private val RULES: List<Pair<String, Int>> = listOf(
            // 营销退订尾(群发模板强信号;变体按常见形态列举)
            "回T退订" to 2,
            "退订回T" to 2,
            "回TD退订" to 2,
            "回复TD退订" to 2,
            "退订回N" to 2,
            // 发票/代开
            "代开" to 2,
            "税点" to 1,
            "发票" to 1,
            // 贷款/套现
            "套现" to 2,
            "下款" to 2,
            "贷款" to 1,
            "免息" to 1,
            "放款" to 1,
            "额度" to 1,
            // 中奖/博彩
            "中奖" to 2,
            "六合彩" to 2,
            "时时彩" to 2,
            "博彩" to 2,
            "兑奖" to 1,
            "幸运" to 1,
            // 刷单/兼职
            "刷单" to 2,
            "兼职" to 1,
            "返现" to 1,
            "高薪" to 1,
            // 促销营销
            "优惠券" to 1,
            "满减" to 1,
            "秒杀" to 1,
            "清仓" to 1,
            "促销" to 1,
            "折扣" to 1,
            // 出国/学历
            "移民" to 1,
            "包过" to 1,
        )
    }
}
