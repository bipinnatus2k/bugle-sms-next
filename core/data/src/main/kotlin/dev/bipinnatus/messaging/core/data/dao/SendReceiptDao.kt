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
import dev.bipinnatus.messaging.core.data.entity.SendReceiptEntity
import dev.bipinnatus.messaging.core.data.entity.SendReceiptExpectationEntity

/**
 * 发送回执台账 DAO(S11/T11.1):两表的幂等写入/聚合/清理。台账只服务一次发送尝试,
 * 生命周期见 [SendReceiptEntity] KDoc;清理面 = 结算后按 uri 清 + 自愈期死台账清扫
 * ([SendReceiptDao.sweepReceiptsNotInFlight] / [SendReceiptDao.sweepExpectationsNotInFlight])。
 */
@Dao
interface SendReceiptDao {

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertReceipt(receipt: SendReceiptEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun registerExpectation(expectation: SendReceiptExpectationEntity)

    @Query("SELECT parts_total FROM send_receipt_expectations WHERE message_uri = :uri")
    suspend fun partsTotal(uri: String): Int?

    @Query("SELECT result_code FROM send_receipts WHERE message_uri = :uri")
    suspend fun resultCodes(uri: String): List<Int>

    @Query("DELETE FROM send_receipts WHERE message_uri = :uri")
    suspend fun clearReceipts(uri: String)

    @Query("DELETE FROM send_receipt_expectations WHERE message_uri = :uri")
    suspend fun clearExpectation(uri: String)

    /**
     * 自愈期死台账清扫(S11/T11.1):挂账 uri 已不在任何在途行(5/6)——尝试已被引擎
     * 自愈路径裁决(FAILED/AWAITING_RETRY)或行已删除;台账失去结算意义,清。
     */
    @Query(
        "DELETE FROM send_receipts WHERE message_uri NOT IN " +
            "(SELECT sms_message_uri FROM messages WHERE message_status IN (5, 6) " +
            "AND sms_message_uri IS NOT NULL)",
    )
    suspend fun sweepReceiptsNotInFlight()

    @Query(
        "DELETE FROM send_receipt_expectations WHERE message_uri NOT IN " +
            "(SELECT sms_message_uri FROM messages WHERE message_status IN (5, 6) " +
            "AND sms_message_uri IS NOT NULL)",
    )
    suspend fun sweepExpectationsNotInFlight()
}
