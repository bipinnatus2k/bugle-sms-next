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
    private lateinit var gateway: FakeTelephonyGateway
    private lateinit var service: RoomSyncService

    @Before
    fun setUp() {
        val context = RuntimeEnvironment.getApplication() as Context
        db = BugleDatabase.create(context, "s16-mapping-${System.nanoTime()}")
        dataStore = MessagingDataStore.create(context)
        gateway = FakeTelephonyGateway()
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
    ): TelephonySmsGateway.MmsRecord = TelephonySmsGateway.MmsRecord(
        uri = "content://mms/$id",
        id = id,
        threadId = 1,
        subId = 1,
        type = type,
        mType = mType,
        dateMillis = dateMillis,
        sentMillis = dateMillis,
        subject = null,
        subjectCharset = 0,
        read = false,
        seen = false,
        contentLocation = "http://mmsc.example/$id",
        transactionId = "T$id",
        priority = 0,
        expirySeconds = 0,
        responseStatus = responseStatus,
        retrieveStatus = retrieveStatus,
        messageSize = 0,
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
}
