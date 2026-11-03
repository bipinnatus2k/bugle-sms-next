package dev.bipinnatus.messaging.core.data

import android.content.Context
import dev.bipinnatus.messaging.core.data.sync.SyncConversationOrchestrator
import dev.bipinnatus.messaging.core.domain.TelephonySmsGateway
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * S16/D3:外部 `ACTION_RESPOND_VIA_MESSAGE` 的“仅收件人”路径必须尊重显式 subId。
 *
 * 修复前 `sendMessageToRecipients` 末尾传 `requestedSubId = DEFAULT_SELF_SUB_ID`，新建
 * 会话的 `current_self_id` 是默认 self(-1)，发送链回落到系统默认订阅；双卡下会从错误
 * SIM 发出。修复后显式 subId 透传为 `requestedSubId`，消息行 `self_id` 的 sub = 2。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SyncConversationOrchestratorSendTest {

    private lateinit var db: BugleDatabase
    private lateinit var ops: SyncConversationOrchestrator

    @Before
    fun setUp() {
        val context = RuntimeEnvironment.getApplication() as Context
        db = BugleDatabase.create(context, "s16-send-sub-${System.nanoTime()}")
        val gateway = object : TelephonySmsGateway by FakeTelephonyGateway() {
            override suspend fun getOrCreateThreadId(recipients: List<String>): Long = 42L

            override suspend fun insertSentMessage(
                message: TelephonySmsGateway.SentSmsInsert,
            ): String = "content://sms/tele-${message.subId}"
        }
        ops = SyncConversationOrchestrator(
            database = db,
            gateway = gateway,
            simCountryForSub = { null },
            defaultSmsSubscriptionId = { 1 }, // 系统默认 = 1；请求 = 2
        )
    }

    @After
    fun tearDown() {
        db.close()
    }

    private fun sendingSelfSubId(): Int =
        db.openHelper.writableDatabase.query(
            "SELECT p.sub_id FROM messages m JOIN participants p ON m.self_id = p._id " +
                "WHERE m.message_status = 4",
        ).use { c ->
            assertEquals("应恰好一条 YET_TO_SEND 行", 1, c.count)
            c.moveToFirst()
            c.getInt(0)
        }

    @Test
    fun sendMessageToRecipients_explicitSubId_sendsOnThatSubscription() = runTest {
        val returned = ops.sendMessageToRecipients(
            recipientsJoined = "+15550001111",
            body = "quick reply",
            subject = null,
            subId = 2,
        )

        assertEquals("返回 dispatch 所需的 subId", 2, returned)
        assertEquals("消息行的 self 必须绑定请求订阅，而非系统默认 1", 2, sendingSelfSubId())
    }
}
