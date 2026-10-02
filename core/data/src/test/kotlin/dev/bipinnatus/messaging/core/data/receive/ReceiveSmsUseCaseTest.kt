package dev.bipinnatus.messaging.core.data.receive

import android.content.ContentValues
import android.provider.Telephony.Sms
import dev.bipinnatus.messaging.core.domain.TelephonySmsGateway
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
 * ReceiveSmsUseCase 的编排面单测(Y4):用例自身持有的纯逻辑(subId/地址缺省、read/seen 判定、
 * smsc 条件、ContentValues → IncomingSms 列映射、主/secondary 分支、通知触发顺序)以
 * 记录型 fake 委托面锁定;bugle 事务/通知的**语义**零漂移由 :app 特征测试
 * (ReceiveSmsMessageActionCharacterizationTest)在真实 legacy 适配器上裁判,本类不重复。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ReceiveSmsUseCaseTest {

    private lateinit var legacy: FakeLegacyOperations
    private lateinit var gateway: FakeGateway
    private lateinit var useCase: ReceiveSmsUseCase

    @Before
    fun setUp() {
        legacy = FakeLegacyOperations()
        gateway = FakeGateway()
        useCase = ReceiveSmsUseCase(legacy, gateway)
    }

    /** SmsReceiver.deliverSmsMessages 的组包形状(SmsReceiver.java:119-132)。 */
    private fun deliverStyleValues(subId: Int): ContentValues = ContentValues().apply {
        put(Sms.ADDRESS, "15557654321")
        put(Sms.BODY, "hello")
        put(Sms.DATE_SENT, 1_000L)
        put(Sms.PROTOCOL, 0)
        put(Sms.REPLY_PATH_PRESENT, 0)
        put(Sms.SERVICE_CENTER, "+15550001111")
        put(Sms.ERROR_CODE, 0)
        put(Sms.Inbox.DATE, 2_000L)
        put(Sms.Inbox.READ, 0)
        put(Sms.Inbox.SEEN, 0)
        put(Sms.SUBSCRIPTION_ID, subId)
    }

    @Test
    fun subIdAndAddressFallbacksMirrorLegacy() {
        val values = deliverStyleValues(7)
        values.remove(Sms.SUBSCRIPTION_ID)
        values.remove(Sms.ADDRESS)

        val result = useCase.receive(values)

        assertEquals(-1, result.subId) // 旧 DEFAULT_SELF_SUB_ID(ReceiveSmsMessageAction.java:68-69)
        // 空地址回退为 legacy 哨兵并回写 values(旧 :72-77)
        assertEquals("<<UNKNOWN>>", values.getAsString(Sms.ADDRESS))
        assertEquals("<<UNKNOWN>>", legacy.resolvedAddress)
        assertEquals(-1, legacy.resolvedSubId)
    }

    @Test
    fun telephonyInsertMapsFullLegacyColumnSet() {
        useCase.receive(deliverStyleValues(2))

        val insert = gateway.recorded.single()
        assertEquals(2, insert.subId)
        assertEquals("15557654321", insert.address)
        assertEquals("hello", insert.body)
        assertEquals(2_000L, insert.dateMillis)
        assertEquals(1_000L, insert.dateSentMillis) // values 含 DATE_SENT → 写列
        assertEquals(0, insert.protocol)
        assertNull(insert.subject) // values 无 SUBJECT 键 → 不写列
        assertEquals(false, insert.replyPathPresent) // 显式 0 → 写 0
        assertEquals("+15550001111", insert.serviceCenter)
        assertEquals(0, insert.errorCode)
        assertEquals(42L, insert.threadId) // resolve 产出的线程 id 随行落库(W1c 锁定)
        // telephony SEEN 恒 1、READ 用判定值(W1c 惊讶点 3)
        assertTrue(insert.seen)
        assertFalse(insert.read)
    }

    @Test
    fun readSeenFollowsFocusObservableBlocked() {
        legacy.inFocused = true
        useCase.receive(deliverStyleValues(2))
        // focused → read=true → seen=true(旧 :107-110)
        assertTrue(gateway.recorded.single().read)
        val write = legacy.writes.single()
        assertTrue(write.read)
        assertTrue(write.seen)

        setUp(); legacy.inObservable = true
        useCase.receive(deliverStyleValues(2))
        // observable → read=false、seen=true
        assertFalse(gateway.recorded.single().read)
        val write2 = legacy.writes.single()
        assertFalse(write2.read)
        assertTrue(write2.seen)

        setUp(); legacy.blocked = true
        useCase.receive(deliverStyleValues(2))
        // blocked → seen=true(bugle 行),telephony READ 仍 0
        assertFalse(gateway.recorded.single().read)
        assertTrue(legacy.writes.single().seen)
        assertTrue(legacy.writes.single().keepArchived) // blocked 传入 keepArchived(旧 :152-153)
    }

    @Test
    fun smsServiceCenterOnlyWhenReplyPathPresent() {
        useCase.receive(deliverStyleValues(2))
        assertNull(legacy.writes.single().smsServiceCenter) // REPLY_PATH_PRESENT=0 → null

        legacy.writes.clear()
        val values = deliverStyleValues(2)
        values.put(Sms.REPLY_PATH_PRESENT, 1)
        useCase.receive(values)
        assertEquals("+15550001111", legacy.writes.single().smsServiceCenter) // 旧 :135-139
    }

    @Test
    fun secondaryUserSkipsInsertButStillNotifies() {
        legacy.secondaryUser = true
        val values = deliverStyleValues(2)

        val result = useCase.receive(values)

        assertFalse(result.inserted)
        assertNull(result.messageId)
        assertTrue(gateway.recorded.isEmpty()) // 不插 telephony(旧 :168-173)
        assertTrue(legacy.writes.isEmpty())
        assertEquals(listOf("conv-1"), legacy.notified) // 通知仍走(旧 :174-178)
    }

    @Test
    fun notifyRunsAfterInsertForPrimaryUser() {
        val result = useCase.receive(deliverStyleValues(2))

        assertTrue(result.inserted)
        assertEquals("msg-1", result.messageId)
        assertEquals("conv-1", result.conversationId)
        // 顺序:先落库事务、后通知(旧 :140-161 → :174-178)
        assertEquals(1, legacy.writes.size)
        assertEquals(listOf("conv-1"), legacy.notified)
        assertTrue(legacy.notifiedAfterWrite)
    }

    private class FakeGateway : TelephonySmsGateway {
        val recorded = mutableListOf<TelephonySmsGateway.IncomingSms>()

        override suspend fun insertInbox(message: TelephonySmsGateway.IncomingSms): String? {
            recorded.add(message)
            return "content://sms/inbox/1"
        }

        override suspend fun insertSentMessage(message: TelephonySmsGateway.SentSmsInsert): String? =
            throw UnsupportedOperationException()

        override suspend fun updateSmsSendingStatus(
            smsMessageUri: String,
            state: dev.bipinnatus.messaging.core.domain.MessageState,
            dateSentMillis: Long,
        ): Boolean = throw UnsupportedOperationException()

        override suspend fun updateSmsDeliveryStatus(
            smsMessageUri: String?,
            telephonyStatus: Int,
            dateSentMillis: Long,
        ): Unit = throw UnsupportedOperationException()

        override suspend fun markThreadRead(
            threadId: Long,
            beforeTimestampMillis: Long,
        ): Int = throw UnsupportedOperationException()

        override suspend fun querySmsInWindow(
            fromMillis: Long,
            toMillis: Long,
        ): List<TelephonySmsGateway.TelephonySmsRecord> = throw UnsupportedOperationException()

        override suspend fun countSmsInWindow(fromMillis: Long, toMillis: Long): Int =
            throw UnsupportedOperationException()

        // ---- C2 MMS 读面(接收用例测试不触达)----
        override suspend fun queryMmsInWindow(
            fromMillis: Long,
            toMillis: Long,
        ): List<TelephonySmsGateway.MmsRecord> = throw UnsupportedOperationException()

        override suspend fun countMmsInWindow(fromMillis: Long, toMillis: Long): Int =
            throw UnsupportedOperationException()

        override suspend fun queryMmsParts(
            messageIds: List<Long>,
        ): List<TelephonySmsGateway.MmsPartRecord> = throw UnsupportedOperationException()

        override suspend fun queryMmsSenderAddress(mmsId: Long): String? =
            throw UnsupportedOperationException()

        override suspend fun getRecipientsByThread(threadId: Long): List<String> =
            throw UnsupportedOperationException()
    }

    private class FakeLegacyOperations : LegacySmsReceiveOperations {
        var secondaryUser = false
        var inFocused = false
        var inObservable = false
        var blocked = false
        var resolvedAddress: String? = null
        var resolvedSubId: Int? = null
        val writes = mutableListOf<IncomingSmsBugleWrite>()
        val notified = mutableListOf<String>()
        var notifiedAfterWrite = false

        override val unknownSenderDestination: String = "<<UNKNOWN>>"

        override fun isSecondaryUser(): Boolean = secondaryUser

        override fun resolveIncomingConversation(
            address: String,
            subId: Int,
            receivedTimestampMillis: Long,
        ): ResolvedIncomingConversation {
            resolvedAddress = address
            resolvedSubId = subId
            return ResolvedIncomingConversation(
                sender = LegacySenderHandle("sender"),
                threadId = 42L,
                blocked = blocked,
                conversationId = "conv-1",
                inFocusedConversation = inFocused,
                inObservableConversation = inObservable,
            )
        }

        override fun insertIncomingSmsInTransaction(write: IncomingSmsBugleWrite): String? {
            writes.add(write)
            return "msg-1"
        }

        override fun notifyReceiveHandled(conversationId: String) {
            notifiedAfterWrite = writes.isNotEmpty()
            notified.add(conversationId)
        }
    }
}
