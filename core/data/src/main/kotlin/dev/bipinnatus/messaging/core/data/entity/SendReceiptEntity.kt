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

/**
 * 单 part 发送回执台账(S11/T11.1):sent PendingIntent 的 resultCode 落库——运行期
 * receiver 与 manifest receiver(SendReceiptReceiver,进程死亡后的投递路径)双路写入,
 * INSERT OR IGNORE 幂等;收齐 expectation 的 parts_total 即触发结算。
 *
 * 生命周期:transport 武装(arm)时重置该 uri 的台账([SendReceiptDao.clearReceipts]);
 * 结算完成(终态或退回重试)即清——台账只描述**一次发送尝试**,不跨尝试累积。
 */
@Entity(tableName = "send_receipts", primaryKeys = ["message_uri", "part_id"])
data class SendReceiptEntity(
    /** 消息的 telephony 行地址(sent PendingIntent 的 data uri,回执闭环锚)。 */
    @ColumnInfo(name = "message_uri")
    val messageUri: String,
    /** part 序号(单 part = 0;多 part 独立发送 = 1..n,同 SmsSender.java:257)。 */
    @ColumnInfo(name = "part_id")
    val partId: Int,
    /** 平台回填的 resultCode(Activity.RESULT_OK / RESULT_ERROR_*)。 */
    @ColumnInfo(name = "result_code")
    val resultCode: Int,
    /** 回执落地时刻(诊断;不参与结算)。 */
    @ColumnInfo(name = "received_at")
    val receivedAt: Long,
)

/**
 * 武装登记(S11/T11.1):一次发送尝试的 part 总数——结算方(回执处理器)以"收齐
 * parts_total 个不同 part"判定完整。transport 每次 dispatch 前重置(REPLACE)。
 */
@Entity(tableName = "send_receipt_expectations", primaryKeys = ["message_uri"])
data class SendReceiptExpectationEntity(
    @ColumnInfo(name = "message_uri")
    val messageUri: String,
    @ColumnInfo(name = "parts_total")
    val partsTotal: Int,
    @ColumnInfo(name = "armed_at")
    val armedAt: Long,
)
