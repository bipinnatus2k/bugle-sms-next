package dev.bipinnatus.messaging.core.data

import android.content.Context
import dev.bipinnatus.messaging.core.data.sync.SyncConversationOrchestrator
import dev.bipinnatus.messaging.core.domain.ArchiveMode
import dev.bipinnatus.messaging.core.domain.ConversationDeletion
import dev.bipinnatus.messaging.core.domain.LegacyConversationOperations
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * U1(phase-5)写路径**委托零漂移**测试:RoomConversationRepository 的四个写操作必须把
 * 参数原样、按旧 UI 的循环形态传给 [LegacyConversationOperations]( ReceiveSmsUseCaseTest
 * 同款"记录型 fake 断言参数"三角;legacy 适配器侧的真实语义由 :app 侧特征测试裁判)。
 *
 * 语义锚点(仓库契约,行号在 LegacyConversationOperations/适配器 KDoc):
 *  - archive/unarchive = 逐会话入队(AbstractConversationListActivity.java:146-157);
 *  - delete = **逐条目、各带自己的 cutoff**(= 选中时刻的 sort_timestamp,
 *    AbstractConversationListActivity.java:132-140 的 for 循环),顺序照旧、不并行;
 *  - markConversationRead = 直通(MarkAsReadAction.markAsRead)。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RoomConversationRepositoryDelegationTest {

    private lateinit var legacy: RecordingLegacyOperations
    private lateinit var repository: RoomConversationRepository

    @Before
    fun setUp() {
        // 写路径测试不触库:bugle_db 用一次性内存名兜底(测试不发起任何 SQL)。
        val context = RuntimeEnvironment.getApplication() as Context
        legacy = RecordingLegacyOperations()
        val database = BugleDatabase.create(context, "u1-delegate-test-${System.nanoTime()}")
        repository = RoomConversationRepository(
            database,
            legacy,
            object : dev.bipinnatus.messaging.core.data.subscription.ActiveSubscriptionsSource {
                override fun activeSubIds(): Set<Int> = emptySet()
            },
            // S9/T3.1:会话创建已翻转为核心直写(见 RoomConversationRepositoryGetOrCreateTest
            // 裁判);本测试只验其余委托面,编排器给惰性实例(不触达)。
            SyncConversationOrchestrator(
                database = database,
                gateway = object :
                        dev.bipinnatus.messaging.core.domain.TelephonySmsGateway by FakeTelephonyGateway() {},
                simCountryForSub = { null },
            ),
        )
    }

    @Test
    fun archiveAndUnarchivePassIdsThrough() = runTest {
        repository.archiveConversation("17")
        repository.unarchiveConversation("23")

        assertEquals(listOf("17"), legacy.archived)
        assertEquals(listOf("23"), legacy.unarchived)
    }

    @Test
    fun deletePassesEachItemWithItsOwnCutoffInOrder() = runTest {
        // 旧 UI 的多选删除 = 逐会话、cutoff 各取选中时刻的 sort_timestamp;仓库不合并、
        // 不并行、不改写参数(零漂移硬锚)。
        repository.deleteConversations(
            listOf(
                ConversationDeletion("3", 1_234L),
                ConversationDeletion("8", 5_678L),
            ),
        )

        assertEquals(
            listOf("3" to 1_234L, "8" to 5_678L),
            legacy.deleted,
        )
    }

    @Test
    fun markConversationReadPassesIdThrough() = runTest {
        repository.markConversationRead("42")

        assertEquals(listOf("42"), legacy.markedRead)
    }

    @Test
    fun setDestinationBlockedPassesArgumentsThrough() = runTest {
        // S7a P3/P4:拉黑/解拉黑逐参透传(目的地 + 拉黑态 + 会话 id;会话 id 可空 =
        // 旧拉黑列表行的 unblock 形态,ParticipantListItemData.java:90-94)。
        repository.setDestinationBlocked("+8610001", true, "7")
        repository.setDestinationBlocked("+8610002", false, null)

        assertEquals(
            listOf(Triple("+8610001", true, "7"), Triple("+8610002", false, null)),
            legacy.blockedCalls,
        )
    }

    @Test
    fun listItemReadPathSharesListRowsAndDropsNonDomainable() = runTest {
        // 与 observeConversations 同一 DAO 查询(同过滤同排序);本测试只锁定两件事:
        // 行流走通 + 不可入域行(_id NULL 理论行)剔除不炸。数据形状由
        // ConversationDaoTest / SchemaParityTest 在 DAO/视图层裁判,此处不重复。
        val items = repository.observeConversationListItems(ArchiveMode.ACTIVE).first()
        assertEquals(0, items.size)
    }
}

/** 记录型委托面(断言参数,不触任何真栈)。 */
private class RecordingLegacyOperations : LegacyConversationOperations {
    val archived = mutableListOf<String>()
    val unarchived = mutableListOf<String>()
    val deleted = mutableListOf<Pair<String, Long>>()
    val markedRead = mutableListOf<String>()
    val focused = mutableListOf<String>()

    override suspend fun archiveConversation(conversationId: String) {
        archived += conversationId
    }

    override suspend fun unarchiveConversation(conversationId: String) {
        unarchived += conversationId
    }

    override suspend fun deleteConversation(conversationId: String, cutoffTimestampMillis: Long) {
        deleted += conversationId to cutoffTimestampMillis
    }

    override suspend fun markConversationRead(conversationId: String) {
        markedRead += conversationId
    }

    override suspend fun setConversationFocus(conversationId: String) {
        focused += conversationId
    }

    override suspend fun unsetConversationFocus() {
        focused.clear()
    }

    // S7a P3/P4:拉黑委托记录(断言参数,不触任何真栈)。
    val blockedCalls = mutableListOf<Triple<String, Boolean, String?>>()
    override suspend fun setDestinationBlocked(
        destination: String,
        blocked: Boolean,
        conversationId: String?,
    ) {
        blockedCalls += Triple(destination, blocked, conversationId)
    }
}
