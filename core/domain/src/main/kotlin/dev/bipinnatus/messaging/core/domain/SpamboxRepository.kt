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

import kotlinx.coroutines.flow.Flow

/**
 * 垃圾箱一行(u9 T4):被拦截的入站消息摘要(发送者/时间/正文摘要)。
 * blocked 是会话黑名单,垃圾箱是**按条消息**的隔离区(用户裁定 ①)——同一发送者的
 * 正常消息不受影响。
 */
data class SpamMessage(
    val messageId: String,
    val conversationId: String,
    /** 发送者地址显示值(无参与者行 = null)。 */
    val senderDestination: String?,
    /** 文本摘要(parts 聚合解码;无文本部件 = null)。 */
    val snippet: String?,
    /** 接收时间(epoch ms)。 */
    val receivedTimestamp: Long,
    /** 拦截判定(纯观测;UI 呈现「已确认/疑似」分档的依据)。 */
    val verdict: SpamVerdict = SpamVerdict.UNKNOWN,
    /** 拦截置信度 0..1(观测);UI 进度条/百分比的来源。 */
    val score: Float = 0f,
    /** 判定来源(规则/模型/手动);UI 依据文案的来源。 */
    val source: SpamSource = SpamSource.NONE,
)

/**
 * 垃圾箱域契约(u9 T4):隔离消息的读面 + 翻案 + 删除 + 手动标垃圾(u10)。
 *
 * 实现纪律:
 *  - **读面锚 intercepted 位**(verdict 纯观测——开关关/未拦截的判定行不进垃圾箱,
 *    与通知/消息流排除同锚);
 *  - **翻案** = verdict 修订 CLEAN + intercepted 清零 + 会话元数据按该消息补推
 *    (消息回到会话流/列表面——回到「latest」取决于时间序,非无条件);
 *  - **删除** = 复用 [MessageRepository.deleteMessage] 的完整删除语义
 *    (本地事务删 + 空会话级联 + telephony 删),垃圾行不另立删除路径;
 *  - **发件人白/黑**(u10 烤问裁定):均为用户**手动勾选**(白 = 翻案确认框
 *    「同时放行该发件人」;黑 = 标垃圾确认框「同时拉黑该发件人」,默认不勾防误伤);
 *    白命中门禁恒不拦,黑命中恒拦(白 > 黑),见 [InterceptRulesSource.senderVerdict]。
 */
interface SpamboxRepository {

    /** 拦截消息流(新→旧;Room 失效驱动,翻案/删除即时反映)。 */
    fun observeSpamMessages(): Flow<List<SpamMessage>>

    /**
     * 「不是垃圾」翻案:门禁面撤销 + 会话状态补推。无行/未拦截行 = no-op。
     * [allowSender] = true 时同步设置该消息发件人的白名单(翻案确认框勾选)。
     */
    suspend fun markNotSpam(messageId: String, allowSender: Boolean = false)

    /** 删除一条垃圾消息(复用 [MessageRepository.deleteMessage] 语义)。 */
    suspend fun deleteSpamMessage(messageId: String)

    /**
     * 「标为垃圾」(u10;会话浮层动作,手动拦截):per-message 隔离
     * (analysis 行 verdict=SPAM + intercepted=1——无 analysis 行的消息落新行,
     * 有则覆写)+ 可选发件人黑名单([blockSender] 勾选)。标垃圾后消息经排除谓词
     * 从会话流/通知消失(= 移入垃圾箱语义);messageId 无对应消息行 = no-op。
     */
    suspend fun markAsSpam(messageId: String, blockSender: Boolean)
}
