package dev.bipinnatus.messaging.core.data

import android.content.ContentValues
import android.content.Context
import dev.bipinnatus.messaging.core.data.sync.SyncConversationOrchestrator
import dev.bipinnatus.messaging.core.data.sync.SyncParticipant
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * OR-13..16：会话/线程收件人缓存语义（旧 ThreadInfoCache，SyncManager.java:393-454）。
 *
 * - OR-13：同 thread 两次只查一次 recipients；clearCache 后重查；
 * - OR-14：unknown 兜底**不入缓存**（旧只缓存非空结果），每次仍查网关；
 * - OR-15：预置 sms_thread_id 的会话复用，不新建；
 * - OR-16：同 sms_thread_id 双行 = 坏库，`getExistingConversation` 的 check 抛 ISE。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SyncConversationCacheTest {

    private lateinit var context: Context
    private lateinit var db: BugleDatabase
    private val dbRaw get() = db.openHelper.writableDatabase

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication() as Context
        db = BugleDatabase.create(context, "s16-cache-${System.nanoTime()}")
    }

    @After
    fun tearDown() {
        db.close()
    }

    private class RecordingGateway : FakeTelephonyGateway() {
        val recipients = mutableMapOf<Long, List<String>>()
        var recipientCalls = 0

        override suspend fun getRecipientsByThread(threadId: Long): List<String> {
            recipientCalls++
            return recipients[threadId].orEmpty()
        }
    }

    private fun orchestrator(gateway: RecordingGateway): SyncConversationOrchestrator =
        SyncConversationOrchestrator(
            database = db,
            gateway = gateway,
            simCountryForSub = { null },
        )

    private fun conversationCount(threadId: Long): Int =
        dbRaw.query(
            "SELECT COUNT(*) FROM conversations WHERE sms_thread_id = ?",
            arrayOf(threadId.toString()),
        ).use { cursor ->
            cursor.moveToFirst()
            cursor.getInt(0)
        }

    private fun insertConversation(threadId: Long): Long =
        dbRaw.insert(
            "conversations",
            0,
            ContentValues().apply {
                put("sms_thread_id", threadId)
                put("sort_timestamp", 1L)
            },
        )

    @Test
    fun getOrCreateConversation_cachesThreadAndRecipients() = runTest {
        val gateway = RecordingGateway().apply { recipients[100L] = listOf("+8610001") }
        val ops = orchestrator(gateway)

        val first = ops.getOrCreateConversation(100L, 1, archived = false)
        val second = ops.getOrCreateConversation(100L, 1, archived = false)

        assertEquals(first, second)
        assertEquals("同 thread 命中缓存，recipients 只查一次", 1, gateway.recipientCalls)

        ops.clearCache()
        val third = ops.getOrCreateConversation(100L, 1, archived = false)

        assertEquals("clearCache 后仍复用既有会话", first, third)
        assertEquals("clearCache 后重查 recipients", 2, gateway.recipientCalls)
        assertEquals(1, conversationCount(100L))
    }

    @Test
    fun getThreadRecipients_unknownFallbackNotCached() = runTest {
        val gateway = RecordingGateway() // 网关空表 → unknown 兜底
        val ops = orchestrator(gateway)

        val first = ops.getThreadRecipients(200L)
        val second = ops.getThreadRecipients(200L)

        assertEquals(listOf(SyncParticipant.UNKNOWN_SENDER_DESTINATION), first)
        assertEquals(first, second)
        assertEquals("unknown 兜底不入缓存，每次仍查网关", 2, gateway.recipientCalls)
    }

    @Test
    fun existingConversationByThread_reused() = runTest {
        val existingId = insertConversation(threadId = 300L)
        val gateway = RecordingGateway().apply { recipients[300L] = listOf("+8610001") }
        val ops = orchestrator(gateway)

        val resolved = ops.getOrCreateConversation(300L, 1, archived = false)

        assertEquals(existingId, resolved)
        assertEquals("命中既有会话，不新建", 1, conversationCount(300L))
        assertEquals(0, participantRowsForThread("+8610001"))
    }

    @Test
    fun duplicateThreadConversations_throw() = runTest {
        insertConversation(threadId = 400L)
        insertConversation(threadId = 400L)
        val gateway = RecordingGateway().apply { recipients[400L] = listOf("+8610001") }
        val ops = orchestrator(gateway)

        try {
            ops.getOrCreateConversation(400L, 1, archived = false)
            fail("同 sms_thread_id 双行必须抛 ISE（getExistingConversation 的 check）")
        } catch (expected: IllegalStateException) {
            assertTrue(
                "异常应点名重复线程（实际：${expected.message}）",
                expected.message.orEmpty().contains("Multiple conversations"),
            )
        }
    }

    private fun participantRowsForThread(normalizedDestination: String): Int =
        dbRaw.query(
            "SELECT COUNT(*) FROM participants WHERE normalized_destination = ?",
            arrayOf(normalizedDestination),
        ).use { cursor ->
            cursor.moveToFirst()
            cursor.getInt(0)
        }
}
