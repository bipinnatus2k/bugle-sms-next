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
import dev.bipinnatus.messaging.core.data.entity.AnalysisFeedbackEntity
import dev.bipinnatus.messaging.core.data.entity.MessageAnalysisEntity
import kotlinx.coroutines.flow.Flow

/**
 * 消息分析侧表 DAO(u9 T2):接收门禁链的写入面 + 翻案面。
 *
 * **排除谓词不在此**(它在消费查询的 LEFT JOIN 里内联,四处同串——
 * [NotificationDao.unreadMessages] 与 [ConversationDao] 消息流三读,谓词常量在本文件
 * 顶部;U7-b 全序契约:三处消息流读必须同一条谓词,漏一处即搜索锚错位)。门禁
 * 语义锚 = intercepted 位(verdict 纯观测),理由见 [MessageAnalysisEntity] KDoc。
 */
@Dao
interface AnalysisDao {

    /**
     * 落一条分析行([ReceiveSmsUseCase][dev.bipinnatus.messaging.core.data.receive
     * .ReceiveSmsUseCase] 事务内调用,与消息行原子)。REPLACE:同 message_id 重写
     * (翻案/复分析幂等)。
     */
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAnalysis(entity: MessageAnalysisEntity)

    /**
     * 「不是垃圾」翻案(u9 T4):verdict 修订 CLEAN + intercepted 清零(判定经人工
     * 否决,门禁面同步撤销);调用方负责补推会话元数据(该消息回到会话流/列表面)。
     */
    @Query(
        "UPDATE message_analysis SET spam_verdict = 'CLEAN', intercepted = 0 " +
            "WHERE message_id = :messageId",
    )
    suspend fun markNotSpam(messageId: Long)

    /** 翻案前的判定读(垃圾箱屏确认对话的语义源;无行 = 未分析)。 */
    @Query("SELECT spam_verdict FROM message_analysis WHERE message_id = :messageId")
    suspend fun spamVerdictOf(messageId: Long): String?

    /**
     * 垃圾箱读源(u9 T4):intercepted=1 的行(锚同排除谓词),新→旧。
     * Flow 由 Room 失效驱动(翻案/删除即时反映)。snippet = parts 的
     * quote('|') 聚合形态(仓库层解码,同 [NotificationDao.unreadMessages] 的 textParts)。
     */
    @Query(
        "SELECT m._id AS messageId, m.conversation_id AS conversationId, " +
            "p.display_destination AS senderDestination, texts.parts_texts AS snippet, " +
            "ma.tags AS tags, " +
            "m.received_timestamp AS receivedTimestamp " +
            "FROM message_analysis ma " +
            "JOIN messages m ON m._id = ma.message_id " +
            "LEFT JOIN participants p ON p._id = m.sender_id " +
            "LEFT JOIN ( " +
            "  SELECT message_id, group_concat(quote(ifnull(text, '')), '|') AS parts_texts " +
            "  FROM parts " +
            "  WHERE content_type IN ('text/plain', 'text/html', 'application/vnd.wap.xhtml+xml') " +
            "  GROUP BY message_id " +
            ") AS texts ON texts.message_id = m._id " +
            "WHERE ma.intercepted = 1 " +
            "ORDER BY m.received_timestamp DESC",
    )
    fun observeSpamRows(): Flow<List<SpamRow>>

    /**
     * 翻案输入行(会话/时间戳/发件人——补推会话元数据与白名单勾选的入参);仅
     * intercepted=1 的行可翻案(未拦截行/无行 = null → 上层 no-op)。
     */
    @Query(
        "SELECT m.conversation_id AS conversationId, m.received_timestamp AS receivedTimestamp, " +
            "p.display_destination AS senderDestination " +
            "FROM message_analysis ma JOIN messages m ON m._id = ma.message_id " +
            "LEFT JOIN participants p ON p._id = m.sender_id " +
            "WHERE ma.message_id = :messageId AND ma.intercepted = 1",
    )
    suspend fun interceptedRow(messageId: Long): InterceptedRow?

    /**
     * 消息行(u10 标垃圾:任意消息的会话/时间戳/发件人——**不筛 intercepted**,
     * 正常消息标垃圾也要能定位)。无行 = null → 上层 no-op。
     */
    @Query(
        "SELECT m.conversation_id AS conversationId, m.received_timestamp AS receivedTimestamp, " +
            "p.display_destination AS senderDestination " +
            "FROM messages m LEFT JOIN participants p ON p._id = m.sender_id " +
            "WHERE m._id = :messageId",
    )
    suspend fun messageRow(messageId: Long): InterceptedRow?

    /**
     * 单消息文本聚合(u11 训练取数:同 observeSpamRows 的 quote('|') 编码形态,
     * 仓库层 concatenatedPartsToText 解码;无文本部件 = null → 上层跳过训练)。
     */
    @Query(
        "SELECT group_concat(quote(ifnull(text, '')), '|') AS textParts " +
            "FROM parts WHERE message_id = :messageId AND content_type IN " +
            "('text/plain', 'text/html', 'application/vnd.wap.xhtml+xml')",
    )
    suspend fun messageBodyParts(messageId: Long): String?

    /** u11:反馈事件落表(与翻案/标垃圾同事务;审计 + T6 语料)。 */
    @Insert
    suspend fun insertFeedback(entity: AnalysisFeedbackEntity)

    /**
     * T5 异步打标(u15):分析行 tags 列补写(门禁不读;无行 = no-op)。
     * 接收链通知落定后 fire-and-forget 调用;tags 为 [dev.bipinnatus.messaging.core.domain.MessageTag]
     * 名 JSON 数组。
     */
    @Query("UPDATE message_analysis SET tags = :tags WHERE message_id = :messageId")
    suspend fun updateTags(messageId: Long, tags: String)
}

/** 垃圾箱行([AnalysisDao.observeSpamRows] 的载体;snippet 为聚合编码形态)。 */
data class SpamRow(
    val messageId: Long,
    val conversationId: Long,
    val senderDestination: String?,
    val snippet: String?,
    /** T5 异步打标 JSON(u15;null = 未打标/打标失败)。 */
    val tags: String? = null,
    val receivedTimestamp: Long,
)

/**
 * [AnalysisDao.interceptedRow]/[AnalysisDao.messageRow] 的载体(翻案补推 + 白/黑
 * 勾选入参;senderDestination 来自 participants.display_destination,可能 null)。
 */
data class InterceptedRow(
    val conversationId: Long,
    val receivedTimestamp: Long?,
    val senderDestination: String?,
)

/**
 * 消息流/通知读面的 **message_analysis LEFT JOIN**(u9):无行 = 未分析 = 不排除
 * (开关关闭/存量行天然不拦)。SQL 片段常量,@Query 字符串编译期拼接。
 */
const val MESSAGE_ANALYSIS_EXCLUSION_JOIN: String =
    "LEFT JOIN message_analysis ma ON ma.message_id = messages._id"

/**
 * **拦截排除谓词**(u9,与 [MESSAGE_ANALYSIS_EXCLUSION_JOIN] 配对):门禁语义锚 =
 * intercepted 位(SPAM 判定但未拦截的行不排除——开关关/翻案后的回流语义)。
 */
const val SPAM_EXCLUSION_PREDICATE: String =
    " AND (ma.intercepted IS NULL OR ma.intercepted = 0)"
