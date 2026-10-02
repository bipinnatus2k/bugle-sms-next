package dev.bipinnatus.messaging.core.data.queue

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import dev.bipinnatus.messaging.core.data.BugleDatabase
import dev.bipinnatus.messaging.core.data.FakeTelephonyProvider
import dev.bipinnatus.messaging.core.data.MutableClock
import dev.bipinnatus.messaging.core.data.TelephonySmsGatewayImpl
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * S6/C6:DeliveryReportProcessor 的语义测试(旧链三段的收口,锚点见处理器 KDoc):
 *  - **归一化表逐行**(SendStatusReceiver.java:86-110 的 CDMA "3gpp2" 分支 + GSM 透传);
 *  - **双回写**(ProcessDeliveryReportAction.executeAction :57-105):真实
 *    [TelephonySmsGatewayImpl] 跑在 FakeTelephonyProvider 上(telephony STATUS/DATE_SENT),
 *    真 Room BugleDatabase(message_status/sent_timestamp;环境复刻 RoomSyncServiceLoopTest)。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DeliveryReportProcessorTest {

    companion object {
        /** 测试时刻(旧 :69 System.currentTimeMillis 的注入替身基准)。 */
        private const val NOW: Long = 1_700_000_000_000L

        private const val SUB_ID: Int = 3
        private const val TELEPHONY_ID: Long = 501L
        private const val URI: String = "content://sms/501"

        /** telephony STATUS 契约值(TelephonySmsGateway companion 同值,测试内自明)。 */
        private const val STATUS_COMPLETE: Int = 0
        private const val STATUS_PENDING: Int = 32
        private const val STATUS_FAILED: Int = 64
    }

    private lateinit var context: Context
    private lateinit var db: BugleDatabase
    private lateinit var smsProvider: FakeTelephonyProvider
    private lateinit var gateway: TelephonySmsGatewayImpl
    private lateinit var notifier: RecordingFailureNotifier

    /** 可拨动假时钟(EngineClock 形态;NOW 恒定,DATE_SENT/微秒断言据此锁定)。 */
    private val clock = object : dev.bipinnatus.messaging.core.domain.EngineClock {
        override fun nowMillis(): Long = NOW
    }

    /** 记录型失败通知(S4 终态失败扳机的对应物;断言 (messageId, conversationId, subId))。 */
    private class RecordingFailureNotifier : SendFailureNotifier {
        val calls = mutableListOf<Triple<Long, String?, Int>>()
        override fun onSendFailed(messageId: Long, conversationId: String?, subId: Int) {
            calls.add(Triple(messageId, conversationId, subId))
        }
    }

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        smsProvider = FakeTelephonyProvider.create("sms")
        db = BugleDatabase.create(context, "s6c6-dr-${System.nanoTime()}")
        gateway = TelephonySmsGatewayImpl(context)
        notifier = RecordingFailureNotifier()
    }

    @After
    fun tearDown() {
        db.close()
    }

    private fun newProcessor(): DeliveryReportProcessor = DeliveryReportProcessor(
        database = db,
        gateway = gateway,
        sendFailureNotifier = notifier,
        clock = clock,
    )

    // ------------------------------------------------------------------
    // 归一化表(逐行锚定 SendStatusReceiver.java:86-110)
    // ------------------------------------------------------------------

    @Test
    fun normalizationTable_gsmAndNonTelephonyFormatsPassThrough() {
        // !=3gpp2 一律原样(GSM TP-Status 已是 telephony STATUS 语义;旧码仅 3gpp2 改写)。
        assertEquals(STATUS_COMPLETE, DeliveryReportProcessor.normalizeTelephonyStatus(0, "3gpp"))
        assertEquals(STATUS_PENDING, DeliveryReportProcessor.normalizeTelephonyStatus(32, "3gpp"))
        assertEquals(STATUS_FAILED, DeliveryReportProcessor.normalizeTelephonyStatus(0x40, "3gpp"))
        assertEquals(0x47, DeliveryReportProcessor.normalizeTelephonyStatus(0x47, "3gpp"))
        assertEquals(STATUS_COMPLETE, DeliveryReportProcessor.normalizeTelephonyStatus(0, null))
        assertEquals(0x55, DeliveryReportProcessor.normalizeTelephonyStatus(0x55, "whatever"))
    }

    @Test
    fun normalizationTable_cdmaErrorClassNone() {
        // errorClass=0(bit24-25):statusCode(bit16-21)==0x02 → COMPLETE,否则 PENDING。
        val delivered = (0 shl 24) or (0x02 shl 16)
        assertEquals(STATUS_COMPLETE, DeliveryReportProcessor.normalizeTelephonyStatus(delivered, "3gpp2"))
        // statusCode 0 与非 0x02(如 0x3F)→ PENDING(旧 :97"else STATUS_PENDING")。
        assertEquals(STATUS_PENDING, DeliveryReportProcessor.normalizeTelephonyStatus(0, "3gpp2"))
        assertEquals(
            STATUS_PENDING,
            DeliveryReportProcessor.normalizeTelephonyStatus((0 shl 24) or (0x3F shl 16), "3gpp2"),
        )
    }

    @Test
    fun normalizationTable_cdmaErrorClassTemporaryPermanentAndDefault() {
        // errorClass=2(ERROR_TEMPORARY,任意 statusCode)→ PENDING(旧 :99-103)。
        assertEquals(
            STATUS_PENDING,
            DeliveryReportProcessor.normalizeTelephonyStatus(2 shl 24, "3gpp2"),
        )
        assertEquals(
            STATUS_PENDING,
            DeliveryReportProcessor.normalizeTelephonyStatus((2 shl 24) or (0x15 shl 16), "3gpp2"),
        )
        // errorClass=3(ERROR_PERMANENT,任意 statusCode)→ FAILED(旧 :104-106)。
        assertEquals(
            STATUS_FAILED,
            DeliveryReportProcessor.normalizeTelephonyStatus(3 shl 24, "3gpp2"),
        )
        assertEquals(
            STATUS_FAILED,
            DeliveryReportProcessor.normalizeTelephonyStatus((3 shl 24) or (0x2A shl 16), "3gpp2"),
        )
        // 其余 errorClass(default 分支,旧 :107-109;errorClass 只有低 2 位,1 ∈ 集)→ PENDING。
        assertEquals(
            STATUS_PENDING,
            DeliveryReportProcessor.normalizeTelephonyStatus((1 shl 24) or (0x02 shl 16), "3gpp2"),
        )
    }

    // ------------------------------------------------------------------
    // 双回写(telephony + bugle;真实网关 + 真 Room)
    // ------------------------------------------------------------------

    @Test
    fun deliveredReport_writesTelephonyAndPromotesBugleRowToDelivered() = kotlinx.coroutines.runBlocking {
        seedTelephonySent()
        seedBugleSentMessage(status = 1) // 已发出(COMPLETE)
        val processor = newProcessor()

        processor.process(URI, resultCode = STATUS_COMPLETE, subId = SUB_ID, format = "3gpp")

        // telephony:STATUS = COMPLETE,DATE_SENT = 处理时刻(MmsUtils.java:1122-1134)。
        assertEquals(STATUS_COMPLETE to NOW, telephonyStatusAndDateSent())
        // bugle:message_status = DELIVERED(2),sent_timestamp = **微秒**(旧 :85-86)。
        assertEquals(2 to NOW * 1000L, bugleStatusAndSentTimestamp())
        // 非 FAILED 不触发失败通知。
        assertEquals(emptyList<Triple<Long, String?, Int>>(), notifier.calls)
    }

    @Test
    fun failedReport_mapsToFailedAndFiresFailureNotifier() = kotlinx.coroutines.runBlocking {
        seedTelephonySent()
        val (messageId, conversationId) = seedBugleSentMessage(status = 1)
        val processor = newProcessor()

        // GSM TP-Status FAILED 族(0x40 段)原样透传为 telephony FAILED。
        processor.process(URI, resultCode = 0x47, subId = SUB_ID, format = "3gpp")

        assertEquals(0x47 to NOW, telephonyStatusAndDateSent())
        // bugleStatusForSms(true, SENT, >=64) → OUTGOING_FAILED(8);sent_timestamp 微秒照写。
        assertEquals(8 to NOW * 1000L, bugleStatusAndSentTimestamp())
        assertEquals(listOf(Triple(messageId, conversationId.toString(), SUB_ID)), notifier.calls)
    }

    @Test
    fun cdmaFailedReport_normalizesBeforeBothWrites() = kotlinx.coroutines.runBlocking {
        seedTelephonySent()
        val (messageId, conversationId) = seedBugleSentMessage(status = 1)
        val processor = newProcessor()

        // CDMA errorClass=3 → 归一化 STATUS_FAILED(64)→ 双回写按归一化值。
        processor.process(URI, resultCode = 3 shl 24, subId = SUB_ID, format = "3gpp2")

        assertEquals(STATUS_FAILED to NOW, telephonyStatusAndDateSent())
        assertEquals(8 to NOW * 1000L, bugleStatusAndSentTimestamp())
        assertEquals(listOf(Triple(messageId, conversationId.toString(), SUB_ID)), notifier.calls)
    }

    @Test
    fun cdmaDeliveredReport_normalizesToComplete() = kotlinx.coroutines.runBlocking {
        seedTelephonySent()
        seedBugleSentMessage(status = 1)
        val processor = newProcessor()

        // CDMA errorClass=0 + statusCode=0x02 → STATUS_COMPLETE。
        processor.process(URI, resultCode = (0 shl 24) or (0x02 shl 16), subId = SUB_ID, format = "3gpp2")

        assertEquals(STATUS_COMPLETE to NOW, telephonyStatusAndDateSent())
        assertEquals(2 to NOW * 1000L, bugleStatusAndSentTimestamp())
        assertEquals(emptyList<Triple<Long, String?, Int>>(), notifier.calls)
    }

    @Test
    fun pendingReport_landsTelephonyPendingAndBugleComplete() = kotlinx.coroutines.runBlocking {
        seedTelephonySent()
        seedBugleSentMessage(status = 2) // 已 DELIVERED
        val processor = newProcessor()

        // PENDING(32):telephony 落 PENDING;bugleStatusForSms(SENT, 32) → COMPLETE(1)——
        // 迟到 PENDING 报告把 DELIVERED 打回 COMPLETE 的旧 quirk 原样(无 from 态守卫)。
        processor.process(URI, resultCode = STATUS_PENDING, subId = SUB_ID, format = "3gpp")

        assertEquals(STATUS_PENDING to NOW, telephonyStatusAndDateSent())
        assertEquals(1 to NOW * 1000L, bugleStatusAndSentTimestamp())
        assertEquals(emptyList<Triple<Long, String?, Int>>(), notifier.calls)
    }

    @Test
    fun unknownUri_writesTelephonySideAndSkipsBugleQuietly() = kotlinx.coroutines.runBlocking {
        // bugle 行已删(消息先删、报告迟到)→ telephony 照写(旧 :70-73 先行),
        // bugle 侧判空早退(旧 :92),不崩、不通知。
        val processor = newProcessor()

        processor.process("content://sms/9999", resultCode = STATUS_FAILED, subId = SUB_ID, format = "3gpp")

        assertNull(bugleRow("content://sms/9999"))
        assertEquals(emptyList<Triple<Long, String?, Int>>(), notifier.calls)
    }

    @Test
    fun missingTelephonyRow_bugleSideStillSettles() = kotlinx.coroutines.runBlocking {
        // 只有 bugle 行(telephony 行已被系统清)→ telephony 更新 0 行 no-op,bugle 照常收口。
        seedBugleSentMessage(status = 1)
        val processor = newProcessor()

        processor.process(URI, resultCode = STATUS_COMPLETE, subId = SUB_ID, format = "3gpp")

        assertEquals(2 to NOW * 1000L, bugleStatusAndSentTimestamp())
        assertEquals(emptyList<Triple<Long, String?, Int>>(), notifier.calls)
    }

    // ------------------------------------------------------------------
    // fixtures
    // ------------------------------------------------------------------

    /** telephony 侧一条 SENT 行(type=2,status=-1 = 未定;旧引擎路径的落库形态)。 */
    private fun seedTelephonySent() {
        val values = ContentValues()
        values.put("_id", TELEPHONY_ID)
        values.put("thread_id", 1L)
        values.put("address", "555-0100")
        values.put("body", "hello")
        values.put("date", NOW - 60_000L)
        values.put("date_sent", null as Long?)
        values.put("read", 1)
        values.put("seen", 1)
        values.put("status", -1)
        values.put("type", 2)
        values.put("sub_id", SUB_ID)
        smsProvider.db().insertWithOnConflict(
            "sms", null, values, SQLiteDatabase.CONFLICT_REPLACE,
        )
    }

    /**
     * bugle 侧一条出向 SMS 消息行(会话 + self/target 参与者 + 关联 + 消息;形态照引擎测试)。
     * @return messageId to conversationId。
     */
    private fun seedBugleSentMessage(status: Int): Pair<Long, Long> {
        val writable = db.openHelper.writableDatabase
        val conversationId = writable.insert(
            "conversations", 0,
            ContentValues().apply { put("sort_timestamp", NOW - 60_000L) },
        )
        val selfId = writable.insert(
            "participants", 0,
            ContentValues().apply {
                put("sub_id", SUB_ID)
                put("sim_slot_id", -1)
                put("normalized_destination", "self-$SUB_ID")
                put("send_destination", "self-$SUB_ID")
            },
        )
        val targetId = writable.insert(
            "participants", 0,
            ContentValues().apply {
                put("sub_id", -2)
                put("sim_slot_id", -1)
                put("normalized_destination", "t-$URI")
                put("send_destination", "555-0100")
            },
        )
        writable.insert(
            "conversation_participants", 0,
            ContentValues().apply {
                put("conversation_id", conversationId)
                put("participant_id", targetId)
            },
        )
        return writable.insert(
            "messages", 0,
            ContentValues().apply {
                put("conversation_id", conversationId)
                put("sender_id", selfId) // 出向:self 即发件人
                put("self_id", selfId)
                put("sent_timestamp", NOW - 60_000L)
                put("received_timestamp", NOW - 60_000L)
                put("message_protocol", 0) // SMS
                put("message_status", status)
                put("seen", 1)
                put("read", 1)
                put("sms_message_uri", URI)
                put("retry_start_timestamp", NOW - 60_000L)
            },
        ) to conversationId
    }

    /** telephony 行的 (status, date_sent);行缺失返回 null。 */
    private fun telephonyStatusAndDateSent(): Pair<Int, Long>? {
        smsProvider.db().rawQuery(
            "SELECT status, date_sent FROM sms WHERE _id = $TELEPHONY_ID", null,
        ).use { c ->
            if (!c.moveToFirst()) return null
            return c.getInt(0) to (if (c.isNull(1)) -1L else c.getLong(1))
        }
    }

    /** bugle 行的 (message_status, sent_timestamp);行缺失返回 null。 */
    private fun bugleStatusAndSentTimestamp(): Pair<Int, Long>? = bugleRow(URI)

    private fun bugleRow(uri: String): Pair<Int, Long>? {
        db.openHelper.writableDatabase
            .query("SELECT message_status, sent_timestamp FROM messages WHERE sms_message_uri = '$uri'")
            .use { cursor ->
                if (!cursor.moveToFirst()) return null
                return cursor.getInt(0) to cursor.getLong(1)
            }
    }
}
