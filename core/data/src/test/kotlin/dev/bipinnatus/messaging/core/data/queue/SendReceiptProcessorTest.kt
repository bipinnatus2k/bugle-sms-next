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

import android.app.Activity
import android.content.Context
import android.telephony.SmsManager
import org.robolectric.RuntimeEnvironment
import dev.bipinnatus.messaging.core.data.BugleDatabase
import dev.bipinnatus.messaging.core.domain.MessageState
import dev.bipinnatus.messaging.core.domain.QueueRetryCounter
import dev.bipinnatus.messaging.core.domain.QueueTrigger
import dev.bipinnatus.messaging.core.domain.SendOutcome
import dev.bipinnatus.messaging.core.domain.TelephonySmsGateway
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * S11/T11.1:发送回执台账的聚合结算语义(真实 Room;缺陷场景 = 进程死亡后 manifest
 * 接收器独立收齐回执并结算——引擎不在环,行为全部经 [SendReceiptProcessor])。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SendReceiptProcessorTest {

    private lateinit var db: BugleDatabase
    private lateinit var gateway: RecordingGateway
    private lateinit var trigger: FakeTrigger
    private lateinit var retry: MemRetryCounter
    private lateinit var settler: SendSettler
    private lateinit var processor: SendReceiptProcessor

    private companion object {
        const val URI = "content://sms/101"
    }

    @Before
    fun setUp() {
        val context = RuntimeEnvironment.getApplication() as Context
        db = BugleDatabase.create(context, "t11-receipt-${System.nanoTime()}")
        gateway = RecordingGateway()
        trigger = FakeTrigger()
        retry = MemRetryCounter()
        settler = SendSettler(
            database = db,
            gateway = gateway,
            retryCounter = retry,
            trigger = trigger,
            sendFailureNotifier = SendFailureNotifier { _, _, _ -> },
            resendWindowMs = 60_000L,
            maxSendRetries = 3,
        )
        processor = SendReceiptProcessor(db, settler)
        seedMessageInFlight()
    }

    @After
    fun tearDown() {
        db.close()
    }

    /** 记录型网关(只断言 telephony 回写;其余面空实现)。 */
    private class RecordingGateway :
        TelephonySmsGateway by dev.bipinnatus.messaging.core.data.FakeTelephonyGateway() {
        val sendingUpdates = mutableListOf<Pair<String, MessageState>>()
        override suspend fun updateSmsSendingStatus(
            smsMessageUri: String,
            state: MessageState,
            dateSentMillis: Long,
        ): Boolean {
            sendingUpdates += smsMessageUri to state
            return true
        }
    }

    private class FakeTrigger : QueueTrigger {
        val delayed = mutableListOf<Pair<Long, Int>>()
        override fun pokeNow(subId: Int) = Unit
        override fun pokeAfter(delayMillis: Long, subId: Int) { delayed += delayMillis to subId }
    }

    private class MemRetryCounter : QueueRetryCounter {
        val counts = mutableMapOf<Int, Int>()
        override suspend fun get(subId: Int): Int = counts.getOrDefault(subId, 0)
        override suspend fun increment(subId: Int): Int { val v = get(subId) + 1; counts[subId] = v; return v }
        override suspend fun reset(subId: Int) { counts[subId] = 0 }
    }

    /** 在途行(conversation 1 + message 11, status=5 SENDING, protocol=0, uri 绑定)。 */
    private fun seedMessageInFlight(id: Long = 11L, status: Int = 5, uri: String? = URI) {
        db.openHelper.writableDatabase.execSQL(
            "INSERT INTO conversations (_id, sort_timestamp, archive_status) VALUES (1, 100, 0)",
        )
        db.openHelper.writableDatabase.execSQL(
            "INSERT INTO messages (_id, conversation_id, message_status, received_timestamp, " +
                "retry_start_timestamp, message_protocol, sms_message_uri) " +
                "VALUES ($id, 1, $status, 100, ${System.currentTimeMillis()}, 0, " +
                (uri?.let { "'$it'" } ?: "NULL") + ")",
        )
    }

    private suspend fun statusOf(id: Long = 11L): Int =
        db.queueDao().findBySmsMessageUri(URI)?.status
            ?: db.openHelper.writableDatabase
                .query("SELECT message_status FROM messages WHERE _id = $id").use {
                    it.moveToFirst(); it.getInt(0)
                }

    // ---------------------------------------------------------------- complete → SENT

    @Test
    fun completeReceipts_settleSent_andClearLedger() = runTest {
        processor.registerExpectation(URI, partsTotal = 2)
        assertFalse("未收齐不结算", processor.onSentReceipt(URI, partId = 1, Activity.RESULT_OK))
        assertEquals("重复回执幂等", false, processor.onSentReceipt(URI, partId = 1, Activity.RESULT_OK))
        assertTrue("收齐即结算", processor.onSentReceipt(URI, partId = 2, Activity.RESULT_OK))

        assertEquals(MessageState.OUTGOING_COMPLETE.toLegacyValue(), statusOf())
        assertEquals(
            listOf(URI to MessageState.OUTGOING_COMPLETE),
            gateway.sendingUpdates,
        )
        assertEquals("成功清零重试计数", 0, retry.get(7))
        assertNull("台账清空", db.sendReceiptDao().partsTotal(URI))
        assertTrue(db.sendReceiptDao().resultCodes(URI).isEmpty())
    }

    // ---------------------------------------------------------------- RADIO_OFF → FAILED

    @Test
    fun radioOffReceipts_settlePermanentFailed() = runTest {
        retry.counts[7] = 1
        processor.registerExpectation(URI, partsTotal = 1)
        assertTrue(processor.onSentReceipt(URI, partId = 0, SmsManager.RESULT_ERROR_RADIO_OFF))

        assertEquals(MessageState.OUTGOING_FAILED.toLegacyValue(), statusOf())
        assertEquals(
            listOf(URI to MessageState.OUTGOING_FAILED),
            gateway.sendingUpdates,
        )
        assertTrue("终态失败不触发退避", trigger.delayed.isEmpty())
    }

    // ---------------------------------------------------------------- NO_SERVICE → retry

    @Test
    fun temporaryFailure_backToAwaitingRetry_withBackoffPoke() = runTest {
        processor.registerExpectation(URI, partsTotal = 1)
        // 返回值 = 是否委托结算(委托但退回重试也=true);行终态 = AWAITING_RETRY。
        assertTrue(processor.onSentReceipt(URI, partId = 0, SmsManager.RESULT_ERROR_NO_SERVICE))

        assertEquals(MessageState.OUTGOING_AWAITING_RETRY.toLegacyValue(), statusOf())
        assertEquals(1, trigger.delayed.size)
        assertTrue("退避延迟 > 0", trigger.delayed.single().first > 0)
    }

    // ---------------------------------------------------------------- 迟到回执幂等

    @Test
    fun lateReceipt_afterRowSettled_isIdempotentSkip() = runTest {
        // 第一尝试收齐 → SENT(行到 1,台账清)。
        processor.registerExpectation(URI, partsTotal = 1)
        processor.onSentReceipt(URI, partId = 0, Activity.RESULT_OK)
        // 重发会重新武装;此处模拟"迟到旧回执到达且行已终态":行仍在 1 → 幂等跳过。
        processor.registerExpectation(URI, partsTotal = 1)
        db.openHelper.writableDatabase.execSQL(
            "UPDATE messages SET message_status = 8 WHERE _id = 11",
        )
        assertFalse(processor.onSentReceipt(URI, partId = 0, Activity.RESULT_OK))
        assertEquals("终态不被改写", MessageState.OUTGOING_FAILED.toLegacyValue(), statusOf())
        assertTrue("迟到回执清台账", db.sendReceiptDao().resultCodes(URI).isEmpty())
    }

    @Test
    fun outcome_timeoutAggregation_matchesEngineMapping() {
        // 与引擎共享同一 outcomeOf(回归锁:manifest 路径与前台路径同裁决)。
        assertEquals(
            SendOutcome.SENT,
            PlatformSmsTransport.outcomeOf(listOf(Activity.RESULT_OK, Activity.RESULT_OK)),
        )
        assertEquals(
            SendOutcome.FAILED_RETRY,
            PlatformSmsTransport.outcomeOf(listOf(Activity.RESULT_OK, SmsManager.RESULT_ERROR_NO_SERVICE)),
        )
        assertEquals(
            SendOutcome.FAILED_PERMANENT,
            PlatformSmsTransport.outcomeOf(listOf(SmsManager.RESULT_ERROR_GENERIC_FAILURE)),
        )
    }

    // ---------------------------------------------------------------- 死台账清扫

    @Test
    fun sweepDead_removesLedger_forRowsNoLongerInFlight() = runTest {
        processor.registerExpectation(URI, partsTotal = 2)
        processor.onSentReceipt(URI, partId = 1, Activity.RESULT_OK) // 部分,留台账
        db.openHelper.writableDatabase.execSQL(
            "UPDATE messages SET message_status = 8 WHERE _id = 11",
        )
        processor.sweepDead()
        assertTrue(db.sendReceiptDao().resultCodes(URI).isEmpty())
        assertNull(db.sendReceiptDao().partsTotal(URI))
    }
}
