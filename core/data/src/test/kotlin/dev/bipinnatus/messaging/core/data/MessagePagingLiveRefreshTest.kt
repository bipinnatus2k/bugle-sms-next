package dev.bipinnatus.messaging.core.data

import android.content.Context

import androidx.paging.PagingData
import androidx.paging.cachedIn
import androidx.paging.testing.asSnapshot
import androidx.room.withTransaction
import dev.bipinnatus.messaging.core.data.sync.SyncConversationOrchestrator
import dev.bipinnatus.messaging.core.domain.ConversationRepository
import dev.bipinnatus.messaging.core.domain.TelephonySmsGateway
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.runBlocking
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
 * 消息分页的**活失效**回路(2026-11-05 真机缺陷:发送/接收的新短信在会话页不出现,
 * 退出重进才可见——症状 = 同一 Pager 代际永不前进)。
 *
 * 语义:观察面 = 生产 [ConversationRepository.observeMessagesPaged] 的同一 `cachedIn`
 * 流(不重建 Pager、不重新收集上游)。基线经 presenter 真实装载一次(room-paging 纪律:
 * 无 presenter 装载时失效事件被丢弃,见 ConversationDaoTest 同注),随后写腿提交,断言
 * 同一流在限时内重放出含新行的代际。写腿两条:
 *  1. 发送 = 编排器全链 [SyncConversationOrchestrator.sendMessage](旧 insertNewMessage
 *     直连形态;withTransaction 落 messages 行);
 *  2. 接收形状 = Room 事务内的 messages 裸 INSERT(ReceiveSmsUseCase.insertSyncMessage
 *     的事务机械,与 RepositoryLifecycle 写族同款)。
 *
 * 失效传导链上的任何断点(包装器不转发 InvalidatedCallback、事务外裸写等)都会让本测试
 * 超时变红——这正是"退出重进才可见"的机器可判形式。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MessagePagingLiveRefreshTest {

    private lateinit var db: BugleDatabase
    private lateinit var ops: SyncConversationOrchestrator
    private lateinit var repository: ConversationRepository

    private val activeSubscriptions =
        object : dev.bipinnatus.messaging.core.data.subscription.ActiveSubscriptionsSource {
            override fun activeSubIds(): Set<Int> = emptySet()
        }

    @Before
    fun setUp() {
        val context = RuntimeEnvironment.getApplication() as Context
        db = BugleDatabase.create(context, "live-refresh-${System.nanoTime()}")
        val gateway = object : TelephonySmsGateway by FakeTelephonyGateway() {
            private val threadIds = HashMap<String, Long>()
            override suspend fun getOrCreateThreadId(recipients: List<String>): Long {
                val key = recipients.sorted().joinToString("|")
                return threadIds.getOrPut(key) { 500L + threadIds.size }
            }

            override suspend fun insertSentMessage(
                message: TelephonySmsGateway.SentSmsInsert,
            ): String = "content://sms/live-refresh"
        }
        ops = SyncConversationOrchestrator(
            database = db,
            gateway = gateway,
            simCountryForSub = { null },
        )
        repository = RoomConversationRepository(
            db,
            activeSubscriptions,
            ops,
            gateway,
            FailingMessagingNotifier(),
            FailingUiWrites(),
            FailingUiWrites(),
        )
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun messagesPaged_sendNewMessage_samePagedFlowEmitsRowWithoutRecollect() = runBlocking {
        val conversationId = ops.getOrCreateConversationFromRecipients(listOf("+8610001"))!!
        liveRefreshProbe(conversationId.toString()) { conversationRowId ->
            ops.sendMessage(
                conversationRowId, "hello-live", subject = null,
                attachments = emptyList(), requestedSubId = -1,
            )
        }
    }

    @Test
    fun messagesPaged_roomTransactionInsert_samePagedFlowEmitsRowWithoutRecollect() = runBlocking {
        val conversationId = ops.getOrCreateConversationFromRecipients(listOf("+8610002"))!!
        liveRefreshProbe(conversationId.toString()) { conversationRowId ->
            db.withTransaction {
                db.openHelper.writableDatabase.execSQL(
                    "INSERT INTO messages (_id, conversation_id, message_status, received_timestamp) " +
                        "VALUES (9101, $conversationRowId, 1, 9000)",
                )
                db.openHelper.writableDatabase.execSQL(
                    "INSERT INTO parts (_id, message_id, conversation_id, text, content_type) " +
                        "VALUES (9102, 9101, $conversationRowId, 'received-live', 'text/plain')",
                )
            }
        }
    }

    /**
     * 控制组:同形状探针打在**未包装**的裸 Room factory 上——证明 harness 与 Paging
     * 运行时本身是健全的(新代际会重放),把嫌疑钉死在仓库 factory 的包装层。
     */
    @Test
    fun control_unwrappedRoomFactory_samePagedFlowEmitsRowWithoutRecollect() = runBlocking {
        val conversationId = ops.getOrCreateConversationFromRecipients(listOf("+8610003"))!!
        val rowId = conversationId.toLong()
        val pagingScope = CoroutineScope(Dispatchers.Default + SupervisorJob())
        try {
            val cached = androidx.paging.Pager(
                config = androidx.paging.PagingConfig(
                    pageSize = 60, initialLoadSize = 60,
                    enablePlaceholders = true, jumpThreshold = 300,
                ),
                pagingSourceFactory = { db.conversationDao().pagingMessageRows(rowId) },
            ).flow.cachedIn(pagingScope)

            val baseline = cached.asSnapshot()
            assertTrue("控制基线应为空会话", baseline.isEmpty())

            db.withTransaction {
                db.openHelper.writableDatabase.execSQL(
                    "INSERT INTO messages (_id, conversation_id, message_status, received_timestamp) " +
                        "VALUES (9201, $rowId, 1, 9000)",
                )
            }

            val deadline = System.currentTimeMillis() + 5_000
            while (System.currentTimeMillis() < deadline) {
                if (cached.asSnapshot().any { it.message.id == 9201L }) return@runBlocking
                delay(50)
            }
            fail("控制组也未见新行——harness/运行时假设不成立,回路作废")
        } finally {
            pagingScope.cancel()
        }
    }

    /**
     * 回路主体:同一 cachedIn 流上,先 presenter 装载基线,再执行写腿,轮询快照直到
     * 新行现身(活失效成立)或超时(失效传导断裂,即真机症状的机器可判形式)。
     */
    private suspend fun liveRefreshProbe(
        conversationId: String,
        writeLeg: suspend (Long) -> Unit,
    ) {
        val conversationRowId = conversationId.toLong()
        val pagingScope = CoroutineScope(Dispatchers.Default + SupervisorJob())
        try {
            val cached: Flow<PagingData<dev.bipinnatus.messaging.core.domain.Message>> =
                repository.observeMessagesPaged(conversationId).cachedIn(pagingScope)

            // 基线:presenter 真实装载首代(同时注册 Room 失效观察)。
            val baseline = cached.asSnapshot().map { it.id }
            assertTrue("基线应为空会话", baseline.isEmpty())

            writeLeg(conversationRowId)

            val deadline = System.currentTimeMillis() + 5_000
            var lastSeen: List<String> = baseline
            while (System.currentTimeMillis() < deadline) {
                val snapshot = cached.asSnapshot()
                lastSeen = snapshot.map { it.id }
                if (snapshot.any { it.text == "hello-live" || it.text == "received-live" }) {
                    return // 活代际含新行:绿色
                }
                delay(50)
            }
            fail(
                "同一分页流在写入后 5s 内未重放出新行(代际未前进,即'退出重进才可见');" +
                    "基线=$baseline 最后快照=$lastSeen",
            )
        } finally {
            pagingScope.cancel()
        }
    }
}
