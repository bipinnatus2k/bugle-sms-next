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
package dev.bipinnatus.messaging.core.data.queue

import dev.bipinnatus.messaging.core.data.BugleDatabase
import dev.bipinnatus.messaging.core.data.dao.QueueMessageRow
import dev.bipinnatus.messaging.core.data.debug.RingLog
import dev.bipinnatus.messaging.core.domain.MessageState
import dev.bipinnatus.messaging.core.domain.QueueEngineLimits
import dev.bipinnatus.messaging.core.domain.QueueRetryCounter
import dev.bipinnatus.messaging.core.domain.QueueTrigger
import dev.bipinnatus.messaging.core.domain.SendOutcome
import dev.bipinnatus.messaging.core.domain.TelephonySmsGateway

/**
 * 发送结局结算器(S11/T11.1 从 [SendQueueEngine] 抽出):SMS 发送尝试的成功/失败落库
 * 裁决。**两个调用方共用同一实现**——引擎前台快路径(transport deferred)与
 * [SendReceiptReceiver](进程死亡后的 manifest 回执路径)——单一写入面 + 状态守卫防
 * 双写/重复结算。
 *
 * 幂等契约:
 *  - 仅 SENDING/RESENDING(5/6)可结算(`QueueDao.isSendingLike` 读判 + mark* 的
 *    条件 UPDATE 双保险);迟到回执(行已 COMPLETE/FAILED/退回 7)一律 no-op;
 *  - telephony 先行不变式保持(W1b §6.4:先 telephony 后本地);两路竞态时 telephony
 *    可能被写同值两次(无害),本地条件 UPDATE 只有一路生效。
 *
 * 失败裁决语义与引擎原实现逐字一致(窗口/预算/紧急号码/退避扳机),参数化
 * [resendWindowMs]/[maxSendRetries](生产 = QueueEngineLimits 默认;引擎内部实例取
 * 其注入 config,两者在生产装配下同值)。
 */
class SendSettler(
    private val database: BugleDatabase,
    private val gateway: TelephonySmsGateway,
    private val retryCounter: QueueRetryCounter,
    private val trigger: QueueTrigger,
    private val sendFailureNotifier: SendFailureNotifier,
    private val resendWindowMs: Long,
    private val maxSendRetries: Int,
    private val isEmergencyNumber: (String) -> Boolean = { false },
) {

    private val dao get() = database.queueDao()

    /**
     * 成功终态:telephony → TYPE_SENT 确认(COMPLETE),本地 5/6 → 1(旧 markMessageSent,
     * MessageData.java:770-773;seen 不动)+ 计数清零(旧 setRetry(0))。
     * @return true = 本调用完成了结算;false = 他路已结算/行不可结算(no-op)。
     */
    suspend fun settleSent(row: QueueMessageRow, subId: Int, now: Long): Boolean {
        if (!dao.isSendingLike(row.id)) {
            RingLog.log("SEND", "settle SENT skipped msg=${row.id} (not settleable)")
            return false
        }
        RingLog.log("SEND", "settle SENT msg=${row.id} sub=$subId")
        gateway.updateSmsSendingStatus(row.smsMessageUri!!, MessageState.OUTGOING_COMPLETE, now)
        val changed = dao.markComplete(row.id, now)
        if (changed == 0) return false // 他路抢先(本地);telephony 已写同值,无害
        retryCounter.reset(subId)
        return true
    }

    /**
     * 失败裁决(锚 = W1b §3.7/§6.1 + ProcessSentMessageAction.java:254-268):
     *  - 可自动重试(FAILED_RETRY/TIMEOUT)∧ 窗口内 ∧ 预算内 ∧ 非紧急 → telephony
 *        AWAITING_RETRY + 本地 7(retry_start 不动)+ 退避扳机,返回 false;
     *  - 其余 → 终态 FAILED/FAILED_EMERGENCY_NUMBER(seen=0)+ 失败通知,返回 true。
     * @return true = 终态;false = 落回退态(等退避扳机)或他路已结算。
     */
    suspend fun settleFailure(
        row: QueueMessageRow,
        subId: Int,
        outcome: SendOutcome,
        windowBase: Long,
        now: Long,
    ): Boolean {
        if (!dao.isSendingLike(row.id)) {
            RingLog.log("SEND", "settle $outcome skipped msg=${row.id} (not settleable)")
            return true
        }
        RingLog.log("SEND", "settle $outcome msg=${row.id} sub=$subId windowBase=$windowBase")
        val inWindow = now - windowBase < resendWindowMs
        val attempt = retryCounter.get(subId)
        val autoRetryable = outcome == SendOutcome.FAILED_RETRY || outcome == SendOutcome.TIMEOUT
        val recipients = dao.findRecipientsForConversation(row.conversationId)
        val emergency = recipients.any { it != null && isEmergencyNumber(it) }

        if (autoRetryable && inWindow && attempt <= maxSendRetries && !emergency) {
            // telephony 先行:AWAITING_RETRY → TYPE_SENT(SendMessageAction.java:339-342 映射)。
            gateway.updateSmsSendingStatus(row.smsMessageUri!!, MessageState.OUTGOING_AWAITING_RETRY, now)
            dao.markAwaitingRetry(row.id, now)
            // 分钟级重试 = WM 一次性延迟任务(ADR-0002 决定 2;旧 AlarmManager 路径退役)。
            trigger.pokeAfter(QueueEngineLimits.backoffDelayMs(attempt), subId)
            return false
        }
        val state = if (emergency) {
            MessageState.OUTGOING_FAILED_EMERGENCY_NUMBER
        } else {
            MessageState.OUTGOING_FAILED
        }
        gateway.updateSmsSendingStatus(row.smsMessageUri!!, state, now) // → TYPE_FAILED
        dao.markFailed(row.id, state.toLegacyValue(), now)
        sendFailureNotifier.onSendFailed(row.id, row.conversationId?.toString(), subId)
        return true
    }
}
