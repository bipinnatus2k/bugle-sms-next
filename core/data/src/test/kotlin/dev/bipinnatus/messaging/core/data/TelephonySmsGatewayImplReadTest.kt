package dev.bipinnatus.messaging.core.data

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.provider.Telephony.Sms
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.android.controller.ContentProviderController

/**
 * TelephonySmsGatewayImpl 读面测试(phase-2 X4;写面记录断言见 X3 的
 * TelephonySmsGatewayImplTest):以记录型 stub provider(X3 §5 同款
 * ContentProviderController 装配)捕获查询语句,锁定 SyncCursorPair 远端查询的移植契约:
 *
 *  - 选择子 = 类型过滤(REMOTE_SMS_SELECTION 展开)+ 窗口哨兵(from/to > 0 才拼,
 *    SyncCursorPair.java:584-589);
 *  - 排序 `date DESC`(SyncCursorPair.java:325);
 *  - 计数 = `count()` 投影(SyncCursorPair.java:596);
 *  - 行映射:uri = content://sms/<_id>,date_sent NULL → null(旧 SmsMessage.get)。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TelephonySmsGatewayImplReadTest {

    private class RecordingSmsProvider : ContentProvider() {
        data class QueryInfo(
            val uri: Uri?,
            val projection: Array<out String>?,
            val selection: String?,
            val sortOrder: String?,
        )

        var lastQuery: QueryInfo? = null
        val rows = mutableListOf<Map<String, Any?>>()

        fun seed(vararg pairs: Pair<String, Any?>) {
            rows.add(mapOf(*pairs))
        }

        override fun onCreate(): Boolean = true

        override fun query(
            uri: Uri,
            projection: Array<out String>?,
            selection: String?,
            selectionArgs: Array<out String>?,
            sortOrder: String?,
        ): Cursor? {
            lastQuery = QueryInfo(uri, projection, selection, sortOrder)
            val columns = projection ?: return null
            val cursor = MatrixCursor(columns)
            if (columns.size == 1 && columns[0] == "count()") {
                cursor.addRow(arrayOf(rows.size))
                return cursor
            }
            for (row in rows) {
                cursor.addRow(columns.map { column ->
                    if (row.containsKey(column)) row[column] else throw IllegalArgumentException(
                        "unexpected projection column: $column",
                    )
                })
            }
            return cursor
        }

        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0
        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
        override fun getType(uri: Uri): String? = null
    }

    private lateinit var gateway: TelephonySmsGatewayImpl
    private lateinit var provider: RecordingSmsProvider

    @Before
    fun setUp() {
        gateway = TelephonySmsGatewayImpl(RuntimeEnvironment.getApplication())
        provider = RecordingSmsProvider()
        ContentProviderController.of(provider).create("sms")
    }

    private fun seedSmsRow(id: Long, date: Long, dateSent: Any? = null) {
        provider.seed(
            Sms._ID to id,
            Sms.THREAD_ID to 1L,
            Sms.ADDRESS to "555-0100",
            Sms.BODY to "body-$id",
            Sms.DATE to date,
            Sms.DATE_SENT to dateSent,
            Sms.TYPE to 1,
            Sms.STATUS to -1,
            Sms.SUBSCRIPTION_ID to 2,
            Sms.READ to 0,
            Sms.SEEN to 1,
        )
    }

    @Test
    fun querySmsInWindow_buildsLegacySelectionAndMapsRows() = kotlinx.coroutines.runBlocking {
        seedSmsRow(7, date = 500L)

        val records = gateway.querySmsInWindow(-1L, -1L)

        val query = requireNotNull(provider.lastQuery)
        assertEquals(Sms.CONTENT_URI, query.uri)
        assertEquals("类型过滤照旧(REMOTE_SMS_SELECTION 展开);无窗口过滤", "(type IN (1, 4, 6, 5, 2))", query.selection)
        assertEquals("排序照旧 date DESC(SyncCursorPair.java:325)", "date DESC", query.sortOrder)
        // 投影 = 读面所需列(实现 companion SYNC_PROJECTION)。
        assertTrue(query.projection!!.contains(Sms._ID))
        assertTrue(query.projection!!.contains(Sms.DATE_SENT))

        val record = records.single()
        assertEquals("content://sms/7", record.uri)
        assertEquals(500L, record.dateMillis)
        assertNull("date_sent NULL → null(旧 mTimestampSentInMillis 探测)", record.dateSentMillis)
        assertEquals("555-0100", record.address)
        assertEquals("body-7", record.body)
        assertEquals(1, record.type)
        assertTrue(record.seen)
        assertEquals(false, record.read)
        assertEquals(2, record.subId)
    }

    @Test
    fun querySmsInWindow_windowBoundsFollowLegacySentinels() = kotlinx.coroutines.runBlocking {
        gateway.querySmsInWindow(100L, 200L)
        assertEquals(
            "from > 0 → date>=from;to > 0 → date<to(getTimeConstrainedQuery,SyncCursorPair.java:584-589)",
            "(type IN (1, 4, 6, 5, 2)) AND date>=100 AND date<200",
            provider.lastQuery!!.selection,
        )

        gateway.querySmsInWindow(0L, 0L)
        assertEquals(
            "哨兵照旧:0 与负数同为无界(旧判定是严格 > 0)",
            "(type IN (1, 4, 6, 5, 2))",
            provider.lastQuery!!.selection,
        )
    }

    @Test
    fun countSmsInWindow_usesCountProjectionWithSameSelection() = kotlinx.coroutines.runBlocking {
        seedSmsRow(1, date = 50L)
        seedSmsRow(2, date = 60L)

        val count = gateway.countSmsInWindow(-1L, -1L)

        assertEquals(2, count)
        val query = requireNotNull(provider.lastQuery)
        assertEquals("计数投影照旧 count()(SyncCursorPair.java:596)", arrayOf("count()"), query.projection)
        assertEquals("计数与读取共用同一选择子", "(type IN (1, 4, 6, 5, 2))", query.selection)
    }
}
