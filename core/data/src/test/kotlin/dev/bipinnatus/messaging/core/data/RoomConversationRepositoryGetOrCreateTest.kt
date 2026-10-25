package dev.bipinnatus.messaging.core.data

import android.content.Context
import dev.bipinnatus.messaging.core.data.sync.SyncConversationOrchestrator
import dev.bipinnatus.messaging.core.domain.TelephonySmsGateway
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * S9/T3.0 特征裁判:会话创建写路径(Room 事务直写)的语义锁定,翻转前后必须同绿。
 *
 * 语义锚 = 旧 GetOrCreateConversationAction.executeAction + ConversationOpsDirect
 * .getOrCreateConversationByRecipients(sanitize 去重 → telephony 线程 id → 幂等取旧)+
 * BugleDatabaseOperations.createConversationInTransaction(sort_timestamp = 0 起手隐藏 /
 * participant_count = 他人数 / current_self_id 指默认 self 行 / 他人挂
 * conversation_participants,self 只落 current_self_id 不进链接表)。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RoomConversationRepositoryGetOrCreateTest {

    private lateinit var repository: RoomConversationRepository
    private lateinit var database: BugleDatabase
    private var nextThreadId = 100L

    /** 线程 id 合成器:同收件人集合恒同 id(真 Telephony.Threads 的幂等语义),不触提供者。 */
    private val gateway = object : TelephonySmsGateway by FakeTelephonyGateway() {
        private val ids = HashMap<String, Long>()
        override suspend fun getOrCreateThreadId(recipients: List<String>): Long {
            val key = recipients.sorted().joinToString("|")
            return ids.getOrPut(key) { ++nextThreadId }
        }
    }

    @Before
    fun setUp() {
        val context = RuntimeEnvironment.getApplication() as Context
        database = BugleDatabase.create(context, "s9-get-or-create-${System.nanoTime()}")
        repository = RoomConversationRepository(
            database,
            object : dev.bipinnatus.messaging.core.data.subscription.ActiveSubscriptionsSource {
                override fun activeSubIds(): Set<Int> = emptySet()
            },
            SyncConversationOrchestrator(
                database = database,
                gateway = gateway,
                simCountryForSub = { null },
            ),
            FailingWriteTelephonyGateway(),
            FailingMessagingNotifier(),
            FailingUiWrites(),
            FailingUiWrites(),
        )
    }

    private fun conversationRow(conversationId: String) =
        database.openHelper.writableDatabase.query(
            "SELECT sms_thread_id, sort_timestamp, participant_count, current_self_id " +
                "FROM conversations WHERE _id=?",
            arrayOf(conversationId),
        ).use { cursor ->
            assertTrue("conversation row missing", cursor.moveToFirst())
            Triple(cursor.getLong(0), cursor.getLong(1), cursor.getInt(2)) to cursor.getString(3)
        }

    @Test
    fun firstCallCreatesConversationRowWithLegacyShape() = runTest {
        val conversationId = repository.getOrCreateConversation(listOf("+8610001"))
        val (shape, selfId) = conversationRow(conversationId)

        assertEquals(101L, shape.first) // 合成线程 id 绑定
        assertEquals(0L, shape.second) // 起手隐藏(sort_timestamp = 0)
        assertEquals(1, shape.third) // participant_count = 他人数(self 不计)
        assertTrue(selfId != null) // current_self_id 指默认 self 行

        // 他人挂链接表;self 不进 conversation_participants(旧 createConversationInTransaction
        // 的参与者循环只遍历他人,self 由 current_self_id 承载)。
        database.openHelper.writableDatabase.query(
            "SELECT COUNT(*) FROM conversation_participants WHERE conversation_id=?",
            arrayOf(conversationId),
        ).use { cursor ->
            cursor.moveToFirst()
            assertEquals(1, cursor.getInt(0))
        }
    }

    @Test
    fun secondCallSameRecipientsIsIdempotent() = runTest {
        val first = repository.getOrCreateConversation(listOf("+8610001", "+8610002"))
        val second = repository.getOrCreateConversation(listOf(" +8610001 ", "+8610002"))

        assertEquals(first, second)
    }

    @Test
    fun duplicateRecipientsSanitizedBeforeThreadId() = runTest {
        // sanitize 在 threadId 之前(旧序):重复收件人去重后单参与者建会话。
        val conversationId = repository.getOrCreateConversation(listOf("+8610001", "+8610001"))
        val (shape, _) = conversationRow(conversationId)
        assertEquals(1, shape.third) // participant_count = 1(去重后)
    }

    @Test
    fun differentRecipientsGetDifferentConversations() = runTest {
        val a = repository.getOrCreateConversation(listOf("+8610001"))
        val b = repository.getOrCreateConversation(listOf("+8610002"))

        assertNotEquals(a, b)
    }
}
