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

package dev.bipinnatus.messaging.core.data.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * `rcs_message_map`(u12/03,DB v8):Provider 侧消息 id ↔ 本地 `messages._id` 的映射。
 *
 * 两个用途:
 *  - **入向幂等**:Provider 在主应用 ack 之前死亡会重投同一条消息;`rcs_message_id`
 *    唯一约束让第二次投递命中同一映射行,不新增消息行(仍发 ack);
 *  - **出向状态路由**:`onMessageStatus(messageId, …)` 只带 Provider 侧 id,须回查本地
 *    行才能推进 `message_status`。
 *
 * 行与消息同事务写入;消息被删 → 映射行级联删除(外键 CASCADE)。
 */
@Entity(
    tableName = "rcs_message_map",
    foreignKeys = [
        ForeignKey(
            entity = MessageEntity::class,
            parentColumns = ["_id"],
            childColumns = ["message_id"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [
        Index(
            name = "index_rcs_message_map_rcs_message_id",
            value = ["rcs_message_id"],
            unique = true,
        ),
        Index(name = "index_rcs_message_map_message_id", value = ["message_id"]),
    ],
)
data class RcsMessageMapEntity(
    @PrimaryKey(autoGenerate = true)
    @ColumnInfo(name = "_id")
    val id: Long = 0,
    /** Provider 侧消息 id(入向 = 对端/网络 id,出向 = 主应用生成的幂等键)。唯一。 */
    @ColumnInfo(name = "rcs_message_id")
    val rcsMessageId: String,
    /** 本地 `messages._id`。 */
    @ColumnInfo(name = "message_id")
    val messageId: Long,
    /** 0 = 入向,1 = 出向(与 `messages` 方向无关的独立记录面)。 */
    @ColumnInfo(name = "direction", defaultValue = "0")
    val direction: Int,
    @ColumnInfo(name = "sub_id", defaultValue = "-1")
    val subId: Int,
    /** RCS 群 id(null = 1:1)。 */
    @ColumnInfo(name = "group_id")
    val groupId: String? = null,
) {
    companion object {
        const val DIRECTION_INCOMING: Int = 0

        const val DIRECTION_OUTGOING: Int = 1
    }
}
