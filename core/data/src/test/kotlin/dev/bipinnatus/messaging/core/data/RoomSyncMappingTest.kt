package dev.bipinnatus.messaging.core.data

import android.content.Context
import dev.bipinnatus.messaging.core.data.datastore.MessagingDataStore
import dev.bipinnatus.messaging.core.domain.TelephonySmsGateway
import kotlinx.coroutines.runBlocking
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
 * S16 Phase 1:Sync 落库映射的 P0 分支——MMS 通知/出向、SMS 缺正文/缺地址兜底。
 * 状态值用 legacy 字面量。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RoomSyncMappingTest {

    private lateinit var db: BugleDatabase
    private lateinit var dataStore: MessagingDataStore
    private lateinit var gateway: MappingGateway
    private lateinit var service: RoomSyncService

    @Before
    fun setUp() {
        val context = RuntimeEnvironment.getApplication() as Context
        db = BugleDatabase.create(context, "s16-mapping-${System.nanoTime()}")
        dataStore = MessagingDataStore.create(context)
        gateway = MappingGateway()
        service = RoomSyncService(gateway, db, dataStore, MutableClock(10_000L))
        runBlocking {
            dataStore.setLastSyncTimestamp(-1L)
            dataStore.setLastFullSyncTimestamp(-1L)
        }
    }

    @After
    fun tearDown() {
        db.close()
    }

    private fun mmsRecord(
        id: Long,
        type: Int,
        mType: Int = 132,
        dateMillis: Long = 100L,
        retrieveStatus: Int = 129,
        responseStatus: Int = 0,
        subject: String? = null,
        subjectCharset: Int = 0,
        messageSize: Long = 0,
    ): TelephonySmsGateway.MmsRecord = TelephonySmsGateway.MmsRecord(
        uri = "content://mms/$id",
        id = id,
        threadId = 1,
        subId = 1,
        type = type,
        mType = mType,
        dateMillis = dateMillis,
        sentMillis = dateMillis,
        subject = subject,
        subjectCharset = subjectCharset,
        read = false,
        seen = false,
        contentLocation = "http://mmsc.example/$id",
        transactionId = "T$id",
        priority = 0,
        expirySeconds = 0,
        responseStatus = responseStatus,
        retrieveStatus = retrieveStatus,
        messageSize = messageSize,
    )

    private fun queryOne(sql: String): Map<String, String?>? =
        db.openHelper.writableDatabase.query(sql).use { c ->
            if (!c.moveToFirst()) return null
            buildMap {
                for (i in 0 until c.columnCount) {
                    put(c.getColumnName(i), if (c.isNull(i)) null else c.getString(i))
                }
            }
        }

    @Test
    fun mmsNotification_importsAs101Protocol2() = runTest {
        gateway.mms += mmsRecord(id = 7, type = 1, mType = 130, retrieveStatus = 129)

        val result = service.sync(full = true, startTimestamp = 10_000L)

        assertEquals(1, result.mmsAdded)
        val row = queryOne(
            "SELECT message_protocol, message_status, raw_status FROM messages " +
                "WHERE sms_message_uri = 'content://mms/7'",
        )!!
        assertEquals("通知 → PROTOCOL_MMS_PUSH_NOTIFICATION", "2", row["message_protocol"])
        assertEquals("通知 → INCOMING_YET_TO_MANUAL_DOWNLOAD", "101", row["message_status"])
        assertEquals("入向 raw = responseStatus（旧实现原样）", "0", row["raw_status"])
    }

    @Test
    fun mmsOutgoing_mapsBoxToStatus() = runTest {
        gateway.mms += mmsRecord(id = 8, type = 4, dateMillis = 200L, retrieveStatus = 129) // OUTBOX
        gateway.mms += mmsRecord(id = 9, type = 2, dateMillis = 300L, retrieveStatus = 129) // SENT

        val result = service.sync(full = true, startTimestamp = 10_000L)

        assertEquals(2, result.mmsAdded)
        val outbox = queryOne(
            "SELECT message_status, raw_status FROM messages WHERE sms_message_uri = 'content://mms/8'",
        )!!
        val sent = queryOne(
            "SELECT message_status, raw_status FROM messages WHERE sms_message_uri = 'content://mms/9'",
        )!!
        assertEquals("OUTBOX → OUTGOING_FAILED", "8", outbox["message_status"])
        assertEquals("SENT → OUTGOING_COMPLETE", "1", sent["message_status"])
        assertEquals("出向 raw = retrieveStatus（bugleStatus < 100 分支）", "129", outbox["raw_status"])
        assertEquals("129", sent["raw_status"])
    }

    @Test
    fun smsMissingBodyAndAddress_fallbacks() = runTest {
        gateway.sms += TelephonySmsGateway.TelephonySmsRecord(
            uri = "content://sms/fallback",
            threadId = 1,
            address = null,
            body = null,
            dateMillis = 100L,
            dateSentMillis = null,
            type = 1, // inbox
            status = -1,
            subId = 1,
            read = false,
            seen = false,
        )

        val result = service.sync(full = true, startTimestamp = 10_000L)

        assertEquals(1, result.smsAdded)
        val message = queryOne(
            "SELECT _id, message_status, sender_id FROM messages " +
                "WHERE sms_message_uri = 'content://sms/fallback'",
        )!!
        assertEquals("INCOMING_COMPLETE", "100", message["message_status"])
        val part = queryOne(
            "SELECT text FROM parts WHERE message_id = ${message["_id"]} " +
                "AND content_type = 'text/plain'",
        )!!
        assertEquals("缺正文补空串", "", part["text"])
        val sender = queryOne(
            "SELECT send_destination FROM participants WHERE _id = ${message["sender_id"]}",
        )!!
        assertEquals(
            "缺地址 → unknown sender 兜底（legacy 字面量）",
            "\u02BCUNKNOWN_SENDER!\u02BC",
            sender["send_destination"],
        )
    }

    @Test
    fun smsOutgoing_usesSelfAsSender_andSentTimestamp() = runTest {
        gateway.sms += TelephonySmsGateway.TelephonySmsRecord(
            uri = "content://sms/sent",
            threadId = 1,
            address = "+15550001111",
            body = "hello-out",
            dateMillis = 200L,
            dateSentMillis = 190L,
            type = 2, // SENT
            status = -1,
            subId = 1,
            read = true,
            seen = true,
        )

        val result = service.sync(full = true, startTimestamp = 10_000L)

        assertEquals(1, result.smsAdded)
        val row = queryOne(
            "SELECT m.sent_timestamp, p.sub_id AS sender_sub " +
                "FROM messages m JOIN participants p ON m.sender_id = p._id " +
                "WHERE m.sms_message_uri = 'content://sms/sent'",
        )!!
        assertEquals("sent_timestamp = date_sent（缺省 0 的对应分支）", "190", row["sent_timestamp"])
        assertEquals("出向 sender = self(sub_id=1)", "1", row["sender_sub"])
    }

    @Test
    fun mmsGroupNoAddr_usesUnknownSender() = runTest {
        gateway.recipients[1] = listOf("+15550001", "+15550002")
        gateway.mms += mmsRecord(id = 7, type = 1, mType = 132)

        service.sync(full = true, startTimestamp = 10_000L)

        val sender = queryOne(
            "SELECT p.send_destination FROM messages m JOIN participants p ON m.sender_id = p._id " +
                "WHERE m.sms_message_uri = 'content://mms/7'",
        )!!
        assertEquals(
            "群发且 addr 空 → UNKNOWN_SENDER",
            "\u02BCUNKNOWN_SENDER!\u02BC",
            sender["send_destination"],
        )
    }

    @Test
    fun mmsOneToOne_senderIsThreadRecipient_notAddr() = runTest {
        gateway.recipients[1] = listOf("+15550001111")
        gateway.senderAddresses[7] = "+19998887777"
        gateway.mms += mmsRecord(id = 7, type = 1, mType = 132)

        service.sync(full = true, startTimestamp = 10_000L)

        val sender = queryOne(
            "SELECT p.send_destination FROM messages m JOIN participants p ON m.sender_id = p._id " +
                "WHERE m.sms_message_uri = 'content://mms/7'",
        )!!
        assertEquals("1:1 用线程收件人", "+15550001111", sender["send_destination"])
        assertEquals("addr 表未查询", 0, gateway.senderAddressQueries)
    }

    @Test
    fun mmsParts_filterTypes_truncateText() = runTest {
        gateway.parts[7] = listOf(
            TelephonySmsGateway.MmsPartRecord(
                partId = 1,
                messageId = 7,
                contentType = "text/plain",
                text = "x".repeat(2_500),
                charset = 106,
                dataUri = "",
            ),
            TelephonySmsGateway.MmsPartRecord(
                partId = 2,
                messageId = 7,
                contentType = "image/jpeg",
                text = null,
                charset = 0,
                dataUri = "content://mms/part/2",
            ),
            TelephonySmsGateway.MmsPartRecord(
                partId = 3,
                messageId = 7,
                contentType = "application/smil",
                text = null,
                charset = 0,
                dataUri = "content://mms/part/3",
            ),
        )
        gateway.mms += mmsRecord(id = 7, type = 1, mType = 132)

        service.sync(full = true, startTimestamp = 10_000L)

        val messageId = queryOne(
            "SELECT _id FROM messages WHERE sms_message_uri = 'content://mms/7'",
        )!!["_id"]!!
        val text = queryOne(
            "SELECT text FROM parts WHERE message_id = $messageId AND content_type = 'text/plain'",
        )!!
        assertEquals("文本截断到 2000 字", 2_000, text["text"]!!.length)
        val media = queryOne(
            "SELECT uri FROM parts WHERE message_id = $messageId AND content_type = 'image/jpeg'",
        )!!
        assertEquals("媒体 part uri 原样", "content://mms/part/2", media["uri"])
        val count = queryOne("SELECT COUNT(*) AS n FROM parts WHERE message_id = $messageId")!!
        assertEquals("smil 被过滤", "2", count["n"])
    }

    @Test
    fun mmsSize_prefersMessageSize_elseContentLength() = runTest {
        gateway.parts[7] = listOf(
            TelephonySmsGateway.MmsPartRecord(
                partId = 1,
                messageId = 7,
                contentType = "text/plain",
                text = "hello",
                charset = 106,
                dataUri = "",
            ),
        )
        gateway.mms += mmsRecord(id = 7, type = 1, mType = 132, messageSize = 1_234L)
        gateway.parts[8] = listOf(
            TelephonySmsGateway.MmsPartRecord(
                partId = 2,
                messageId = 8,
                contentType = "text/plain",
                text = "hello",
                charset = 106,
                dataUri = "",
            ),
        )
        gateway.mms += mmsRecord(
            id = 8,
            type = 1,
            mType = 132,
            subject = "ab",
            subjectCharset = 106,
            messageSize = 0L,
        )

        service.sync(full = true, startTimestamp = 10_000L)

        val preferred = queryOne(
            "SELECT sms_message_size FROM messages WHERE sms_message_uri = 'content://mms/7'",
        )!!["sms_message_size"]
        assertEquals("m_size > 0 时取原值", "1234", preferred)
        val computed = queryOne(
            "SELECT sms_message_size FROM messages WHERE sms_message_uri = 'content://mms/8'",
        )!!["sms_message_size"]
        assertEquals("m_size = 0 → 主题字节 + 文本字节", "7", computed)
    }

    @Test
    fun mmsSubject_decodesByCharset() = runTest {
        gateway.mms += mmsRecord(
            id = 7,
            type = 1,
            mType = 132,
            subject = "â\u0099\u00A5",
            subjectCharset = 106,
        )

        service.sync(full = true, startTimestamp = 10_000L)

        val subject = queryOne(
            "SELECT mms_subject FROM messages WHERE sms_message_uri = 'content://mms/7'",
        )!!["mms_subject"]
        assertEquals("ISO-8859-1 存储 + sub_cs=106 → UTF-8 还原", "♥", subject)
    }
}

/**
 * 映射测试的可脚本网关:线程收件人 / addr 表 / MMS 部件(其余面沿用
 * [FakeTelephonyGateway] 的只读替身语义)。
 */
private class MappingGateway : FakeTelephonyGateway() {
    val recipients = mutableMapOf<Long, List<String>>()
    val senderAddresses = mutableMapOf<Long, String?>()
    var senderAddressQueries = 0
    val parts = mutableMapOf<Long, List<TelephonySmsGateway.MmsPartRecord>>()

    override suspend fun getRecipientsByThread(threadId: Long): List<String> =
        recipients[threadId].orEmpty()

    override suspend fun queryMmsSenderAddress(mmsId: Long): String? {
        senderAddressQueries++
        return senderAddresses[mmsId]
    }

    override suspend fun queryMmsParts(
        messageIds: List<Long>,
    ): List<TelephonySmsGateway.MmsPartRecord> = messageIds.flatMap { parts[it].orEmpty() }
}
