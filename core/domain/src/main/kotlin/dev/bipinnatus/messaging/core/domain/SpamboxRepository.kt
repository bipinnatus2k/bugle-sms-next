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
)

/**
 * 垃圾箱域契约(u9 T4):隔离消息的读面 + 翻案 + 删除。
 *
 * 实现纪律:
 *  - **读面锚 intercepted 位**(verdict 纯观测——开关关/未拦截的判定行不进垃圾箱,
 *    与通知/消息流排除同锚);
 *  - **翻案** = verdict 修订 CLEAN + intercepted 清零 + 会话元数据按该消息补推
 *    (消息回到会话流/列表面——回到「latest」取决于时间序,非无条件);
 *  - **删除** = 复用 [MessageRepository.deleteMessage] 的完整删除语义
 *    (本地事务删 + 空会话级联 + telephony 删),垃圾行不另立删除路径。
 */
interface SpamboxRepository {

    /** 拦截消息流(新→旧;Room 失效驱动,翻案/删除即时反映)。 */
    fun observeSpamMessages(): Flow<List<SpamMessage>>

    /**
     * 「不是垃圾」翻案:门禁面撤销 + 会话状态补推。无行/未拦截行 = no-op。
     */
    suspend fun markNotSpam(messageId: String)

    /** 删除一条垃圾消息(复用 [MessageRepository.deleteMessage] 语义)。 */
    suspend fun deleteSpamMessage(messageId: String)
}
