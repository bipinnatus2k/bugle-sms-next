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

package dev.bipinnatus.messaging.core.data.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import dev.bipinnatus.messaging.core.data.entity.RcsMessageMapEntity

/**
 * `rcs_message_map` 写入/路由面(u12/03)。
 *
 * 幂等锚 = 唯一 `rcs_message_id`:[insertIgnore] 返回 -1 表示该 Provider 消息已落过
 * (重复投递 / 重投),调用方据此回滚本次消息行写入并照常 ack。
 */
@Dao
interface RcsMessageMapDao {

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIgnore(entry: RcsMessageMapEntity): Long

    @Query("SELECT * FROM rcs_message_map WHERE rcs_message_id = :rcsMessageId LIMIT 1")
    suspend fun find(rcsMessageId: String): RcsMessageMapEntity?

    /** 状态回执路由:Provider 侧 id → 本地消息行(出向状态推进用)。 */
    @Query("SELECT * FROM rcs_message_map WHERE message_id = :messageId LIMIT 1")
    suspend fun findByMessageId(messageId: Long): RcsMessageMapEntity?

    /**
     * 群消息归并:某 groupId 的首条消息所在会话(无 = null)。契约的入向消息暂不带成员
     * 列表,因此群归并的可用锚是 groupId 本身(13 拿到成员面后改为参与者集合归并)。
     */
    @Query(
        "SELECT m.conversation_id FROM rcs_message_map r " +
            "INNER JOIN messages m ON m._id = r.message_id " +
            "WHERE r.group_id = :groupId AND r.direction = 0 " +
            "ORDER BY r._id LIMIT 1",
    )
    suspend fun conversationForGroup(groupId: String): Long?

    // ---- u12/04:出向 ----

    /** 出向投递需要会话 id(取收件人/正文)。 */
    @Query("SELECT conversation_id FROM messages WHERE _id = :messageId LIMIT 1")
    suspend fun conversationForMessage(messageId: Long): Long?

    /**
     * 状态回执落库:只更新仍是 RCS 协议的行(回落后的行由 SMS 车道管理,迟到的 RCS
     * 回执不得覆盖)。
     */
    @Query(
        "UPDATE messages SET message_status = :status " +
            "WHERE _id = :messageId AND message_protocol = 3",
    )
    suspend fun updateStatusForRcsMessage(messageId: Long, status: Int): Int

    /**
     * **唯一一次**回落的落库步:消息行改回 SMS 协议并挂上 telephony 行地址、状态回到
     * YET_TO_SEND,下一轮排水由既有 SMS 车道接力。`message_protocol = 3` 条件保证重复
     * 调用返回 0(不再回落第二次)。
     */
    @Query(
        "UPDATE messages SET message_protocol = 0, sms_message_uri = :smsMessageUri, " +
            "message_status = 4, retry_start_timestamp = :timestamp " +
            "WHERE _id = :messageId AND message_protocol = 3",
    )
    suspend fun markFallbackToSms(messageId: Long, smsMessageUri: String, timestamp: Long): Int

    /** 回落前置检查:调用方必须在插 telephony 行**之前**确认行仍是 RCS 协议。 */
    @Query("SELECT message_protocol FROM messages WHERE _id = :messageId")
    suspend fun messageProtocol(messageId: Long): Int?

    /**
     * 会话当前 self 参与者的订阅 id(u12/04):出向请求的 `subId = -1` 表示"系统默认",
     * RCS 资格判定/落行需要真实 subId,从会话 `current_self_id` 解析。
     */
    @Query(
        "SELECT p.sub_id FROM conversations c " +
            "INNER JOIN participants p ON p._id = CAST(c.current_self_id AS INTEGER) " +
            "WHERE c._id = :conversationId",
    )
    suspend fun selfSubscriptionId(conversationId: Long): Int?
}
