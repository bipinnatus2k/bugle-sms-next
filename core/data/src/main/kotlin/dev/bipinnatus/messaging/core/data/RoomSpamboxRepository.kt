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
package dev.bipinnatus.messaging.core.data

import androidx.room.withTransaction
import dev.bipinnatus.messaging.core.data.dao.AnalysisDao
import dev.bipinnatus.messaging.core.data.dao.InterceptRuleDao
import dev.bipinnatus.messaging.core.data.debug.RingLog
import dev.bipinnatus.messaging.core.data.entity.AnalysisFeedbackEntity
import dev.bipinnatus.messaging.core.data.entity.InterceptSenderRuleEntity
import dev.bipinnatus.messaging.core.data.entity.MessageAnalysisEntity
import dev.bipinnatus.messaging.core.data.intercept.normalizeSenderDestination
import dev.bipinnatus.messaging.core.data.mapping.concatenatedPartsToText
import dev.bipinnatus.messaging.core.data.sync.SyncConversationOrchestrator
import dev.bipinnatus.messaging.core.domain.MessageRepository
import dev.bipinnatus.messaging.core.domain.MessagingNotifier
import dev.bipinnatus.messaging.core.domain.SpamFeedbackTrainer
import dev.bipinnatus.messaging.core.domain.SpamMessage
import dev.bipinnatus.messaging.core.domain.SpamSource
import dev.bipinnatus.messaging.core.domain.SpamVerdict
import dev.bipinnatus.messaging.core.domain.SpamboxRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

/**
 * [SpamboxRepository] 实现(u9 T4):AnalysisDao 读源 + orchestrator 翻案补推 +
 * [MessageRepository] 删除复用。装配 = DataModule @Provides(orchestrator 经
 * receiveOrchestratorFactory 造——低频用户操作,翻案路径不吃 get-or-create 缓存,
 * 单例持有无跨条危害)。
 *
 * 翻案事务(与接收链的「跳过整块」对称):
 * ```
 * withTransaction {
 *     analysisDao.markNotSpam(messageId)                 // 门禁面撤销
 *     orchestrator.updateConversationMetadataInTransaction(
 *         conversationId, messageId, received,           // 元数据按该消息补推
 *         keepArchived = false, shouldAutoSwitchSelfId = true,
 *     )
 * }
 * ```
 * 补推语义:消息回到会话流/列表排序(是否成为 latest 由时间序决定——比既有最新
 * 消息旧则不顶替,与正常接收同一比较路径);auto-switch 与正常接收同参(true)。
 * smsServiceCenter 缺省 null(该字段仅 SMS 回复路径相关,翻案非接收路径无 smsc 事实)。
 */
class RoomSpamboxRepository(
    private val database: BugleDatabase,
    private val analysisDao: AnalysisDao,
    /** 删除腿的完整语义(本地事务删 + 空会话级联 + telephony 删;S9/T3.2)。 */
    private val messageRepository: MessageRepository,
    private val orchestrator: SyncConversationOrchestrator,
    /** u10:发件人白/黑名单落点(翻案勾选白 / 标垃圾勾选黑)。 */
    private val interceptRuleDao: InterceptRuleDao,
    /** u10:翻案/标垃圾后的通知面刷新(silent 重建——行集变化,shade 同步)。 */
    private val notifier: MessagingNotifier,
    /** u11:误报/漏报修正回流训练缝(在线自适应模型)。 */
    private val feedbackTrainer: SpamFeedbackTrainer,
) : SpamboxRepository {

    override fun observeSpamMessages(): Flow<List<SpamMessage>> =
        analysisDao.observeSpamRows().map { rows ->
            rows.map { row ->
                SpamMessage(
                    messageId = row.messageId.toString(),
                    conversationId = row.conversationId.toString(),
                    senderDestination = row.senderDestination,
                    snippet = row.snippet?.let { concatenatedPartsToText(it) },
                    receivedTimestamp = row.receivedTimestamp ?: 0L,
                    verdict = runCatching { SpamVerdict.valueOf(row.verdict ?: "") }
                        .getOrDefault(SpamVerdict.UNKNOWN),
                    score = row.score.coerceIn(0f, 1f),
                    source = runCatching { SpamSource.valueOf(row.source ?: "") }
                        .getOrDefault(SpamSource.NONE),
                )
            }
        }

    override suspend fun markNotSpam(messageId: String, allowSender: Boolean) =
        withContext(Dispatchers.IO) {
            val id = messageId.toLongOrNull() ?: return@withContext
            val row = analysisDao.interceptedRow(id) ?: return@withContext
            val previousVerdict = analysisDao.spamVerdictOf(id)
            val body = analysisDao.messageBodyParts(id)
                ?.let { concatenatedPartsToText(it) }
            database.withTransaction {
                analysisDao.markNotSpam(id)
                orchestrator.updateConversationMetadataInTransaction(
                    conversationId = row.conversationId,
                    messageId = id,
                    latestTimestamp = row.receivedTimestamp ?: 0L,
                    keepArchived = false,
                    shouldAutoSwitchSelfId = true,
                )
                // u10:翻案确认框勾选「同时放行该发件人」→ 白名单(senderDestination
                // 为 null 的行无法定位发件人,勾选静默跳过)。键归一化(u10 收尾):
                // 与门禁读路径同法,格式变体不失效。
                if (allowSender && row.senderDestination != null) {
                    interceptRuleDao.insertSenderRule(
                        InterceptSenderRuleEntity(
                            destination = normalizeSenderDestination(row.senderDestination),
                            allow = true,
                        ),
                    )
                }
                // u11:翻案(误报修正)落反馈流水——仅此前 verdict=SPAM(修正
                // 「文本判垃圾」)时才产生误报样本;训练在事务外(域契约,见
                // SpamFeedbackTrainer KDoc——事务成功才训练,回滚不产生幽灵样本)。
                if (previousVerdict == "SPAM") {
                    analysisDao.insertFeedback(
                        AnalysisFeedbackEntity(
                            messageId = id,
                            event = AnalysisFeedbackEntity.EVENT_FLIP_TO_CLEAN,
                            previousVerdict = previousVerdict,
                            createdAt = System.currentTimeMillis(),
                        ),
                    )
                }
            }
            // u11:回流训练(事务外)+ RingLog MODEL 行(票面 §3:训练事件带
            // trainedCount/标签;异常兜底 = 训练永不影响翻案结果)。
            if (previousVerdict == "SPAM" && body != null) {
                runCatching { feedbackTrainer.train(body, isSpam = false) }
                    .onSuccess { trained ->
                        RingLog.log(
                            "MODEL",
                            "train event=FLIP_TO_CLEAN label=clean trainedCount=$trained",
                        )
                    }
            }
            // 翻案后消息回未读行集 → 通知面 silent 重建(shade 同步;同 redownloadMms
            // 尾腿先例)。
            notifier.updateMessages(silent = true)
        }

    override suspend fun deleteSpamMessage(messageId: String) {
        messageRepository.deleteMessage(messageId)
    }

    override suspend fun markAsSpam(messageId: String, blockSender: Boolean) =
        withContext(Dispatchers.IO) {
            val id = messageId.toLongOrNull() ?: return@withContext
            val row = analysisDao.messageRow(id) ?: return@withContext
            val previousVerdict = analysisDao.spamVerdictOf(id)
            // u11 幂等守卫:已 intercepted(重复标)不重复训练/流水(票面 §1.2)。
            val alreadyIntercepted = analysisDao.interceptedRow(id) != null
            val body = analysisDao.messageBodyParts(id)
                ?.let { concatenatedPartsToText(it) }
            database.withTransaction {
                // 手动拦截语义:verdict=SPAM + intercepted=1(REPLACE 幂等;无
                // analysis 行的消息落新行)。latency=0/analyzedAt=接收时间(非分析
                // 产物,观测列如实标 0 时长)。
                analysisDao.insertAnalysis(
                    MessageAnalysisEntity(
                        messageId = id,
                        spamVerdict = SpamVerdict.SPAM.name,
                        spamScore = 1f,
                        spamSource = SpamSource.NONE.name,
                        verificationCode = null,
                        latencyUs = 0,
                        analyzedAt = row.receivedTimestamp ?: 0L,
                        intercepted = MessageAnalysisEntity.INTERCEPTED_YES,
                    ),
                )
                // u10:确认框勾选「同时拉黑该发件人」→ 黑名单(默认不勾,防误伤);
                // 键归一化(u10 收尾),与门禁读路径同法。
                if (blockSender && row.senderDestination != null) {
                    interceptRuleDao.insertSenderRule(
                        InterceptSenderRuleEntity(
                            destination = normalizeSenderDestination(row.senderDestination),
                            allow = false,
                        ),
                    )
                }
                // u11:标垃圾(漏报修正)落反馈流水;已 intercepted 的重复标记跳过
                // (票面 §1.2 幂等守卫)。训练在事务外(域契约,同 markNotSpam)。
                if (!alreadyIntercepted) {
                    analysisDao.insertFeedback(
                        AnalysisFeedbackEntity(
                            messageId = id,
                            event = AnalysisFeedbackEntity.EVENT_MARK_SPAM,
                            previousVerdict = previousVerdict,
                            createdAt = System.currentTimeMillis(),
                        ),
                    )
                }
            }
            // u11:回流训练(事务外)+ RingLog MODEL 行(票面 §3)。
            if (!alreadyIntercepted && body != null) {
                runCatching { feedbackTrainer.train(body, isSpam = true) }
                    .onSuccess { trained ->
                        RingLog.log(
                            "MODEL",
                            "train event=MARK_SPAM label=spam trainedCount=$trained",
                        )
                    }
            }
            // 标垃圾后消息出通知行集 → silent 重建(shade 同步)。
            notifier.updateMessages(silent = true)
        }
}
