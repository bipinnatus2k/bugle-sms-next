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
import androidx.room.PrimaryKey
import dev.bipinnatus.messaging.core.domain.SpamSource
import dev.bipinnatus.messaging.core.domain.SpamVerdict

/**
 * `message_analysis` 表(u9 T2):入站 SMS 的门禁分析结果侧表,1:1 挂 `messages._id`
 * (PK 即外键,ON DELETE CASCADE——删消息/删会话级联清分析行)。
 *
 * 设计要点(票面 §3.3 + 落地细化「intercepted 位」):
 *  - **侧表不动 messages 列面**——schema parity 纪律(messages 表 DDL 是 legacy 逐项
 *    对齐锁);排除谓词经 LEFT JOIN 承载(表不存在命中行 = 未分析 = 不排除);
 *  - verdict/source 存**枚举名字符串**(自描述、迁移友好;读回经 [verdictOf]/
 *    [sourceOf] 还原,未知串容错 UNKNOWN/NONE——门禁放行语义);
 *  - **[intercepted] 位是门禁语义锚**(`spam_verdict` 纯观测):排除谓词(通知/
 *    消息流)与垃圾箱读源都读 intercepted,不读 verdict——per-sub 开关关闭时
 *    分析照跑(**验证码提取不受连坐**,票面 §3.5)但 intercepted = 0(零拦截
 *    痕迹,消息行为与旧链一致,票面 §3.2),判定值照落供观测;
 *  - `tags` 为 JSON 字符串(异步打标腿 T5 补写,门禁不读);
 *  - 行由 [ReceiveSmsUseCase][dev.bipinnatus.messaging.core.data.receive.ReceiveSmsUseCase]
 *    与消息 insert 同一 Room 事务写入(原子,票面 §3.2);翻案(「不是垃圾」)经
 *    AnalysisDao 的 UPDATE 修订 verdict + 清 intercepted。
 */
@Entity(
    tableName = "message_analysis",
    foreignKeys = [
        ForeignKey(
            entity = MessageEntity::class,
            parentColumns = ["_id"],
            childColumns = ["message_id"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
)
data class MessageAnalysisEntity(
    @PrimaryKey
    @ColumnInfo(name = "message_id")
    val messageId: Long,
    /** [SpamVerdict] 名('UNKNOWN'/'CLEAN'/'SPAM');观测列——门禁语义锚在 intercepted。 */
    @ColumnInfo(name = "spam_verdict")
    val spamVerdict: String,
    /** 0..1 观测得分。 */
    @ColumnInfo(name = "spam_score")
    val spamScore: Float,
    /** [SpamSource] 名('NONE'/'RULES'/'MODEL')。 */
    @ColumnInfo(name = "spam_source")
    val spamSource: String,
    /** 提取到的验证码(null = 未检出);通知面「复制验证码」动作数据源。 */
    @ColumnInfo(name = "verification_code")
    val verificationCode: String?,
    /** 内容归类标签(JSON;异步腿 T5 补写,门禁不读)。 */
    @ColumnInfo(name = "tags")
    val tags: String? = null,
    /** 分析耗时(微秒;长期统计观测列)。 */
    @ColumnInfo(name = "latency_us")
    val latencyUs: Long = 0,
    /** 分析时刻(epoch ms)。 */
    @ColumnInfo(name = "analyzed_at")
    val analyzedAt: Long,
    /**
     * 门禁是否实际生效(1 = 拦截:该行不进通知/消息流,进垃圾箱读源;0 = 未拦截)。
     * 与 verdict 分离的理由见类 KDoc(intercepted 位落地细化)。
     */
    @ColumnInfo(name = "intercepted")
    val intercepted: Int = INTERCEPTED_NO,
) {
    companion object {
        /** intercepted 位取值(0/1;SQLite 无布尔亲和,整型承载)。 */
        const val INTERCEPTED_NO: Int = 0

        const val INTERCEPTED_YES: Int = 1
    }
}

/** verdict 列 → 域枚举(未知串容错为 UNKNOWN——门禁放行语义)。 */
fun MessageAnalysisEntity.verdictOf(): SpamVerdict =
    runCatching { SpamVerdict.valueOf(spamVerdict) }.getOrDefault(SpamVerdict.UNKNOWN)

/** source 列 → 域枚举(未知串容错 NONE)。 */
fun MessageAnalysisEntity.sourceOf(): SpamSource =
    runCatching { SpamSource.valueOf(spamSource) }.getOrDefault(SpamSource.NONE)
