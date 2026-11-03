package dev.bipinnatus.messaging.core.data

import android.content.Context
import dev.bipinnatus.messaging.core.data.sync.SyncConversationOrchestrator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/**
 * S16/D9：会话 get-or-create 的并发双行回归。
 *
 * 修复前 `getOrCreateConversationFromRecipient` 是事务外的 check-then-insert：两个并发
 * 接收/发送调用都能在 `getExistingConversation` 看到 0 行，然后各自插入同
 * `sms_thread_id` 的会话。后续 `getExistingConversation` 的
 * `check(cursor.count == 1)` 抛 ISE，接收侧 executor 无 catch。
 *
 * 用 `participantInitializer` 作确定性栅栏：两个调用都必须在“已查过会话、尚未插入”
 * 之后到达栅栏。修复后第一个事务持有写锁，第二个在 `withTransaction` 前阻塞，第一个
 * 超时后继续提交；第二个进入时已能看到会话，不再插入。未修复时两个都到达栅栏并各自
 * 插入，断言行数 = 2。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SyncConversationConcurrencyTest {

    private lateinit var context: Context
    private lateinit var db: BugleDatabase

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication() as Context
        db = BugleDatabase.create(context, "s16-conv-race-${System.nanoTime()}")
    }

    @After
    fun tearDown() {
        db.close()
    }

    private fun orchestrator(barrier: CyclicBarrier): SyncConversationOrchestrator =
        SyncConversationOrchestrator(
            database = db,
            gateway = FakeTelephonyGateway(),
            simCountryForSub = { null },
            participantInitializer = { participant ->
                // 默认 self 已由 onCreate 种下，这里只会被“他人参与者”命中；
                // 超时返回而不是抛 TimeoutException：修复后第二个事务根本到不了栅栏。
                try {
                    barrier.await(500, TimeUnit.MILLISECONDS)
                } catch (_: TimeoutException) {
                    // expected under the fixed serialized-transaction path
                }
                participant
            },
        )

    private fun conversationCount(threadId: Long): Int =
        db.openHelper.writableDatabase.query(
            "SELECT COUNT(*) FROM conversations WHERE sms_thread_id = ?",
            arrayOf(threadId.toString()),
        ).use { c ->
            c.moveToFirst()
            c.getInt(0)
        }

    private fun participantCount(normalizedDestination: String): Int =
        db.openHelper.writableDatabase.query(
            "SELECT COUNT(*) FROM participants " +
                "WHERE normalized_destination = ? AND sub_id = -2",
            arrayOf(normalizedDestination),
        ).use { c ->
            c.moveToFirst()
            c.getInt(0)
        }

    @Test
    fun concurrentGetOrCreate_sameThread_createsOneConversation() = runBlocking {
        val barrier = CyclicBarrier(2)
        val first = orchestrator(barrier)
        val second = orchestrator(barrier)

        val ids = listOf(
            async(Dispatchers.IO) {
                first.getOrCreateConversationFromRecipient(
                    threadId = 42L,
                    refSubId = 1,
                    archived = false,
                    recipient = "+15550001111",
                )
            },
            async(Dispatchers.IO) {
                second.getOrCreateConversationFromRecipient(
                    threadId = 42L,
                    refSubId = 1,
                    archived = false,
                    recipient = "+15550001111",
                )
            },
        ).awaitAll()

        assertEquals("并发 get-or-create 必须收敛到同一会话", 1, ids.distinct().size)
        assertEquals("同 sms_thread_id 不得出现双行", 1, conversationCount(42L))
        assertEquals("他人参与者也不得重复", 1, participantCount("+15550001111"))
    }
}
