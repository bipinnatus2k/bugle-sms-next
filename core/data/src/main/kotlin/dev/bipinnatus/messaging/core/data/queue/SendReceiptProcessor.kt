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

import androidx.room.withTransaction
import dev.bipinnatus.messaging.core.data.BugleDatabase
import dev.bipinnatus.messaging.core.data.dao.QueueMessageRow
import dev.bipinnatus.messaging.core.data.debug.RingLog
import dev.bipinnatus.messaging.core.data.entity.SendReceiptEntity
import dev.bipinnatus.messaging.core.data.entity.SendReceiptExpectationEntity
import dev.bipinnatus.messaging.core.domain.SendOutcome
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 发送回执结算处理器(S11/T11.1):sent 回执的**持久化聚合 + 完整性判定 + 委托结算**。
 * 两个入口写同一台账:
 *  - transport 的运行期 receiver(进程内,快路径——deferred 唤醒引擎);
 *  - [SendReceiptReceiver](manifest 声明,进程死亡后系统拉活进程投递——缺陷修复的主体:
 *    旧实现运行期 receiver 随进程消失,armed 回执永久丢失,行卡 SENDING 假"在途")。
 *
 * 结算权威在 [SendSettler](状态守卫幂等):本类只判"这一尝试的回执收齐了没有",
 * 不直接写消息状态。结算(或落回退态)后清台账——台账生命周期 = 单次尝试。
 */
@Singleton
class SendReceiptProcessor @Inject constructor(
    private val database: BugleDatabase,
    private val settler: SendSettler,
) {

    /**
     * 武装(transport 每次 dispatch 前):重置该 uri 台账并登记 part 总数。重置保证
     * 重发尝试(AWAITING_RETRY → 再 dispatch)不继承上一尝试的残账。
     */
    suspend fun registerExpectation(uri: String, partsTotal: Int) {
        database.withTransaction {
            val dao = database.sendReceiptDao()
            dao.clearReceipts(uri)
            dao.registerExpectation(
                SendReceiptExpectationEntity(
                    messageUri = uri,
                    partsTotal = partsTotal,
                    armedAt = System.currentTimeMillis(),
                ),
            )
        }
        RingLog.log("RECEIPT", "armed uri=$uri parts=$partsTotal")
    }

    /**
     * 一条 sent 回执落账;收齐即委托结算。幂等:重复回执(同 uri+part)IGNORE;
     * 无武装登记(异常时序)落账不结算;行不在 5/6(他路已结算/已自愈)只清台账。
     *
     * @return 结算委托是否发生(诊断;true = 本路触发了 settle,无论结局)。
     */
    suspend fun onSentReceipt(uri: String, partId: Int, resultCode: Int): Boolean {
        RingLog.log("RECEIPT", "onSent uri=$uri part=$partId code=$resultCode")
        val dao = database.sendReceiptDao()
        val now = System.currentTimeMillis()

        data class Aggregated(val codes: List<Int>)
        val aggregated = database.withTransaction {
            dao.insertReceipt(SendReceiptEntity(uri, partId, resultCode, now))
            val total = dao.partsTotal(uri)
            when {
                // 无武装登记(老行/异常时序):落账不结算——台账等武装或被清扫。
                total == null || total <= 0 -> null
                else ->
                    dao.resultCodes(uri)
                        .takeIf { it.size >= total }
                        ?.let { Aggregated(it) }
            }
        } ?: return false

        RingLog.log("RECEIPT", "complete uri=$uri codes=${aggregated.codes}")
        val row = database.queueDao().findBySmsMessageUri(uri)
        if (row == null) {
            RingLog.log("RECEIPT", "no bugle row for uri=$uri → cleanup(stale)")
            cleanup(uri)
            return false
        }
        if (!database.queueDao().isSendingLike(row.id)) {
            // 行已不在途:他路已结算(引擎快路径)或自愈裁决——迟到回执幂等忽略。
            RingLog.log("RECEIPT", "row=${row.id} status=${row.status} → settled elsewhere, idempotent skip")
            cleanup(uri)
            return false
        }
        val outcome = PlatformSmsTransport.outcomeOf(aggregated.codes)
        val subId = database.queueDao().findSubIdForMessage(row.id) ?: -1
        when (outcome) {
            SendOutcome.SENT -> settler.settleSent(row, subId, now)
            else ->
                settler.settleFailure(
                    row = row,
                    subId = subId,
                    outcome = outcome,
                    windowBase = row.retryStartTimestamp ?: 0L,
                    now = now,
                )
        }
        // 尝试已消费(终态或退回重试——重发会重新武装),清台账。
        cleanup(uri)
        return true
    }

    /** 尝试收尾:清该 uri 的回执与武装登记。 */
    suspend fun cleanup(uri: String) {
        database.sendReceiptDao().let {
            database.withTransaction {
                it.clearReceipts(uri)
                it.clearExpectation(uri)
            }
        }
    }

    /**
     * 死台账清扫(引擎自愈期调用):挂账 uri 已无在途行(自愈裁决/行删除)——清,
     * 防滞留台账跨自愈周期累积。
     */
    suspend fun sweepDead() {
        database.sendReceiptDao().let {
            it.sweepReceiptsNotInFlight()
            it.sweepExpectationsNotInFlight()
        }
    }
}
