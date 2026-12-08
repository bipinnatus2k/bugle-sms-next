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
}
