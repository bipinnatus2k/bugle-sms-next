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
package dev.bipinnatus.messaging.core.domain

/**
 * 短信内容垃圾判定(u9):**UNKNOWN** = 分析不可用(超时/异常)——接收链按"照常落库、
 * 照常通知"处理,门禁永不因分析层故障丢短信/丢通知;**CLEAN** = 已分析,不拦;**SPAM** =
 * 已分析,按垃圾隔离(接收链跳过会话元数据推进与通知,行面进垃圾箱读源)。
 */
enum class SpamVerdict { UNKNOWN, CLEAN, SPAM }

/**
 * 垃圾判定来源(u9):**NONE** = 未判定(无规则命中或 UNKNOWN);**RULES** = 规则包
 * (关键词/正则计分);**MODEL** = ML 适配器(T6 预留,接口面先行)。
 */
enum class SpamSource { NONE, RULES, MODEL }

/**
 * [SmsContentAnalyzer.analyze] 的结果(u9)。verdict 是唯一门禁输入;score/source
 * 供观测(RingLog 读数、垃圾箱排序参考),不参与门禁分支。
 *
 * @property spamVerdict       垃圾判定(门禁唯一输入)。
 * @property spamScore         0..1 归一化得分,观测用;UNKNOWN 恒 0。
 * @property spamSource        判定来源;NONE 时 score 无意义。
 * @property verificationCode  提取到的验证码(null = 未检出);非空时 verdict 恒 CLEAN
 *                             ——用户在等的码永不拦(impl 侧守卫,票面 §3.2)。
 */
data class MessageAnalysis(
    val spamVerdict: SpamVerdict,
    val spamScore: Float,
    val spamSource: SpamSource,
    val verificationCode: String?,
) {
    companion object {
        /** 超时/异常时的兜底值:门禁放行、无码、零分。 */
        fun unknown(): MessageAnalysis =
            MessageAnalysis(SpamVerdict.UNKNOWN, 0f, SpamSource.NONE, null)
    }
}

/**
 * 短信内容分析契约(u9):接收链的门禁层深缝——垃圾判定 + 验证码提取,一个方法。
 *
 * 实现纪律(票面 §3.1,延迟预算倒推的硬约束):
 *  - **门禁不查库**:只看文本 + 发件人地址(发送方历史垃圾率等特征进不了 <20ms 预算);
 *  - **同趟产出**:垃圾判定与验证码提取共享一趟扫描,无串行第二腿;
 *  - **永不丢消息**:任何异常/超时 → [MessageAnalysis.unknown()],调用方按未分析处理;
 *  - **subId 透传**:per-sub 差异化(T6 模型特征/按卡规则)的接口面预留,T1 规则包
 *    未消费——签名稳定优先,消费与否是实现自由。
 *
 * 实现位置::core:analysis(规则包起步;ML 适配器 = T6 第二实现,spamSource = MODEL)。
 * 测试面:receive 链特征测试/通知排除/垃圾箱/复制动作全部经本缝喂 fake。
 */
interface SmsContentAnalyzer {
    /**
     * 分析一条入站短信。
     *
     * @param sender 发件人地址(原始形态,未归一;T6 模型可作特征)。
     * @param body   消息正文。
     * @param subId  接收订阅 id(缺省回填后;-1 哨兵照传)。
     */
    suspend fun analyze(sender: String, body: String, subId: Int): MessageAnalysis
}
