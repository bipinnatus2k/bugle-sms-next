package dev.bipinnatus.messaging.core.data

import android.content.Context
import androidx.paging.PagingSource
import androidx.paging.testing.asSnapshot
import androidx.room.withTransaction
import dev.bipinnatus.messaging.core.data.sync.SyncConversationOrchestrator
import dev.bipinnatus.messaging.core.domain.ArchiveMode
import dev.bipinnatus.messaging.core.domain.MessageStreamOrder
import dev.bipinnatus.messaging.core.domain.MessageWindowRequest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * ConversationDao / RoomConversationRepository 的 Flow 首发断言(phase-2 X3)。
 *
 * 直接在 X1 的 [BugleDatabase.create] 产物上以旧 DDL 语义 seed 行(execSQL,与
 * SchemaParityTest 同款操作路径),断言列表排序/归档过滤/空会话隐藏、消息流排序/剔除
 * 草稿/文本聚合、草稿视图投影——每条语义的旧码锚点见 ConversationDao KDoc。
 *
 * 本类是纯读路径测试,写面传入"任何调用即炸"的哨兵 fake(FailingConversationWriteFakes,
 * 读测试悄悄写库 = 测试 bug)。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ConversationDaoTest {

    private lateinit var db: BugleDatabase
    private lateinit var repository: RoomConversationRepository

    /** B1:活动订阅假源(observeActiveSelfSubscriptions 的过滤输入)。 */
    private var activeSubs: Set<Int> = emptySet()
    private val activeSubscriptions =
        object : dev.bipinnatus.messaging.core.data.subscription.ActiveSubscriptionsSource {
            override fun activeSubIds(): Set<Int> = activeSubs
        }

    @Before
    fun setUp() {
        // RuntimeEnvironment 而非 androidx.test:core(与 :app 测试同款依赖面)。
        val context = RuntimeEnvironment.getApplication() as Context
        // 每测试独立文件:走生产构造(onCreate 装触发器 + 默认 self 行,onOpen 开 FK)。
        db = BugleDatabase.create(context, "x3-dao-test-${System.nanoTime()}")
        repository = RoomConversationRepository(
            db,
            activeSubscriptions,
            // S9/T3.1 编排器(本测试不触达,惰性实例);S12 起写面 = gateway/notifier/
            // uiReads 三哨兵(读测试悄悄写库 = 测试 bug,原 FailingLegacy 纪律的接续)。
            SyncConversationOrchestrator(
                database = db,
                gateway = FailingWriteTelephonyGateway(),
                simCountryForSub = { null },
            ),
            FailingWriteTelephonyGateway(),
            FailingMessagingNotifier(),
            FailingUiWrites(),
            FailingUiWrites(),
        )
    }

    @After
    fun tearDown() {
        db.close()
    }

    private fun execSql(sql: String) {
        db.openHelper.writableDatabase.execSQL(sql)
    }

    private fun insertConversation(
        id: Long,
        sortTimestamp: Long,
        archiveStatus: Int,
        snippetText: String? = null,
        latestMessageId: Long? = null,
        selfId: String? = null,
    ) {
        execSql(
            "INSERT INTO conversations (_id, sort_timestamp, archive_status, snippet_text, " +
                "latest_message_id, current_self_id) VALUES ($id, $sortTimestamp, $archiveStatus, " +
                (snippetText?.let { "'$it'" } ?: "NULL") + ", " +
                (latestMessageId?.toString() ?: "NULL") + ", " +
                (selfId?.let { "'$it'" } ?: "NULL") + ")",
        )
    }

    private fun insertMessage(
        id: Long,
        conversationId: Long,
        status: Int,
        receivedTimestamp: Long,
        read: Int? = null,
    ) {
        execSql(
            "INSERT INTO messages (_id, conversation_id, message_status, received_timestamp, read) " +
                "VALUES ($id, $conversationId, $status, $receivedTimestamp, ${read ?: "NULL"})",
        )
    }

    private fun insertTextPart(id: Long, messageId: Long, conversationId: Long, text: String) {
        execSql(
            "INSERT INTO parts (_id, message_id, conversation_id, text, content_type) " +
                "VALUES ($id, $messageId, $conversationId, '${text.replace("'", "''")}', 'text/plain')",
        )
    }

    private fun insertAttachmentPart(
        id: Long,
        messageId: Long,
        conversationId: Long,
        contentType: String,
        uri: String,
    ) {
        execSql(
            "INSERT INTO parts (_id, message_id, conversation_id, content_type, uri) " +
                "VALUES ($id, $messageId, $conversationId, '$contentType', '$uri')",
        )
    }

    // ------------------------------------------------------------------
    // 会话列表:排序 / 归档过滤 / 空会话隐藏 / 视图投影映射
    // ------------------------------------------------------------------

    @Test
    fun conversationList_sortsBySortTimestampDescAndHidesEmpty() = runBlocking {
        insertConversation(1, sortTimestamp = 300, archiveStatus = 0, snippetText = "newest")
        insertConversation(2, sortTimestamp = 100, archiveStatus = 0, snippetText = "oldest")
        insertConversation(3, sortTimestamp = 200, archiveStatus = 0, snippetText = "middle")
        // sort_timestamp = 0 的空会话必须被隐藏(MessagingContentProvider.java:264-265)。
        insertConversation(4, sortTimestamp = 0, archiveStatus = 0, snippetText = "empty")

        val rows = repository.observeConversations(ArchiveMode.ACTIVE).first()

        assertEquals(listOf("1", "3", "2"), rows.map { it.id })
    }

    @Test
    fun conversationList_archiveModeFiltersByArchiveStatus() = runBlocking {
        insertConversation(1, sortTimestamp = 300, archiveStatus = 0)
        insertConversation(2, sortTimestamp = 200, archiveStatus = 1)
        insertConversation(3, sortTimestamp = 100, archiveStatus = 1)

        val active = repository.observeConversations(ArchiveMode.ACTIVE).first()
        val archived = repository.observeConversations(ArchiveMode.ARCHIVED).first()

        assertEquals(listOf("1"), active.map { it.id })
        // 归档桶同样按 sort_timestamp DESC(ConversationListData.java:48-54)。
        assertEquals(listOf("2", "3"), archived.map { it.id })
    }

    @Test
    fun conversationList_mapsViewProjectionToDomain() = runBlocking {
        // latest_message_id JOIN 出 messages.read(视图投影,ConversationListItemData.java:284-285)。
        insertConversation(1, sortTimestamp = 300, archiveStatus = 0, latestMessageId = 100, selfId = "self-1")
        insertMessage(100, conversationId = 1, status = 100, receivedTimestamp = 900, read = 1)
        // 无最新消息的会话:read 为 NULL → isRead false。
        insertConversation(2, sortTimestamp = 200, archiveStatus = 1, snippetText = "snippet")

        val active = repository.observeConversations(ArchiveMode.ACTIVE).first()
        val archived = repository.observeConversations(ArchiveMode.ARCHIVED).first()

        assertEquals(1, active.size)
        val withLatest = active.single()
        assertEquals("1", withLatest.id)
        assertTrue(withLatest.isRead)
        assertEquals("self-1", withLatest.selfId)
        assertTrue(withLatest.archived.not())
        // 视图不投影 sms_thread_id(ConversationListMapper KDoc)。
        assertNull(withLatest.threadId)

        assertEquals(1, archived.size)
        val noLatest = archived.single()
        assertTrue(noLatest.isRead.not())
        assertTrue(noLatest.archived)
        assertEquals("snippet", noLatest.snippetText)
    }

    // ------------------------------------------------------------------
    // U1:列表全投影行(ConversationListItem,27 列语义)
    // ------------------------------------------------------------------

    @Test
    fun conversationListItems_carryFullRowSemantics() = runBlocking {
        // 名字 + 草稿列(show_draft/draft_snippet_text)+ 参与者计数 + 企业位。
        execSql(
            "INSERT INTO conversations (_id, name, sort_timestamp, archive_status, show_draft, " +
                "draft_snippet_text, snippet_text, participant_count, is_enterprise) " +
                "VALUES (50, 'Alice', 900, 0, 1, 'draft text', 'sent text', 2, 1)",
        )
        // 最新消息 = 发送失败(message_status = 8,BUGLE_STATUS_OUTGOING_FAILED)→ 错误徽标。
        execSql(
            "INSERT INTO conversations (_id, name, sort_timestamp, archive_status, snippet_text, " +
                "latest_message_id) VALUES (51, 'Bob', 800, 0, 'boom', 300)",
        )
        insertMessage(300, conversationId = 51, status = 8, receivedTimestamp = 700, read = 0)

        val items = repository.observeConversationListItems(ArchiveMode.ACTIVE).first()

        assertEquals(listOf("50", "51"), items.map { it.id })
        val withDraft = items[0]
        assertEquals("Alice", withDraft.name)
        assertTrue(withDraft.showDraft)
        assertEquals("draft text", withDraft.draftSnippetText)
        assertEquals("draft text", withDraft.displaySnippet) // 草稿优先替换摘要(旧 :237-238)
        assertEquals(2, withDraft.participantCount)
        assertTrue(withDraft.isGroup) // participantCount > 1(旧 getIsGroup :188-191)
        assertTrue(withDraft.isEnterprise)
        assertTrue(withDraft.isRead.not())

        val failed = items[1]
        assertEquals("Bob", failed.name)
        assertEquals(8, failed.messageStatus)
        assertTrue(failed.isFailed) // OUTGOING_FAILED(旧 getIsFailedStatus :197-202)
        assertTrue(failed.displaySnippet == "boom")
        assertTrue(failed.isRead.not())
    }

    @Test
    fun conversationListItems_filtersFollowArchiveModeLikeLegacy() = runBlocking {
        execSql(
            "INSERT INTO conversations (_id, sort_timestamp, archive_status) VALUES (60, 500, 1)",
        )
        assertTrue(repository.observeConversationListItems(ArchiveMode.ACTIVE).first().isEmpty())
        assertEquals(1, repository.observeConversationListItems(ArchiveMode.ARCHIVED).first().size)
    }

    // ------------------------------------------------------------------
    // S10/T10.1: 列表分页读面(PagingSource 窗口化 / 失效翻转 / Pager 端到端)
    // ------------------------------------------------------------------

    @Test
    fun conversationListPaging_pagesFollowSortDescAndArchiveFilter() = runBlocking {
        insertConversation(1, 100, 0)
        insertConversation(2, 200, 0)
        insertConversation(3, 300, 0)
        insertConversation(4, 400, 0)
        insertConversation(5, 500, 0)
        insertConversation(6, 600, 1) // 已归档:ACTIVE 桶分页不含
        insertConversation(7, 0, 0) // sort_timestamp = 0 空会话:照旧隐藏

        val source = db.conversationDao().pagingConversationListRows(0)

        // 第 1 页:sort_timestamp DESC → [5, 4],数据未尽 → nextKey=2。
        val first = source.load(
            PagingSource.LoadParams.Refresh(key = null, loadSize = 2, placeholdersEnabled = false),
        ) as PagingSource.LoadResult.Page
        assertEquals(listOf(5L, 4L), first.data.map { it.id })
        assertEquals(2, first.nextKey)

        // 第 2 页:[3, 2],未尽 → nextKey=4。
        val second = source.load(
            PagingSource.LoadParams.Append(key = first.nextKey!!, loadSize = 2, placeholdersEnabled = false),
        ) as PagingSource.LoadResult.Page
        assertEquals(listOf(3L, 2L), second.data.map { it.id })
        assertEquals(4, second.nextKey)

        // 第 3 页:只剩 1 行;placeholders 关闭下 Room 知道总数 → nextKey=null。
        val third = source.load(
            PagingSource.LoadParams.Append(key = second.nextKey!!, loadSize = 2, placeholdersEnabled = false),
        ) as PagingSource.LoadResult.Page
        assertEquals(listOf(1L), third.data.map { it.id })
        assertNull(third.nextKey)
    }

    /**
     * 失效链:paging source 在构造时注册 tracker 监听(LimitOffsetPagingSource 契约),
     * 写事务提交后 `invalid` 翻转。注:PagingData 级的"失效 → 新一代发射"由 Pager 承担
     * (标准库行为),本测试在 source 层锁定 Room 侧的失效翻转;失效事件在无 presenter
     * 收集(initial load 未启动)时会被 CommonLimitOffsetImpl 丢弃——这正是不能用裸
     * turbine 收集 Pager flow 断言重放的原因,故先手工 load 一次再写。
     */
    @Test
    fun conversationListPaging_sourceInvalidatesOnConversationTableWrite() = runBlocking {
        insertConversation(1, 100, 0)
        val source = db.conversationDao().pagingConversationListRows(0)
        source.load(
            PagingSource.LoadParams.Refresh(key = null, loadSize = 2, placeholdersEnabled = false),
        )

        db.withTransaction {
            execSql(
                "INSERT INTO conversations (_id, sort_timestamp, archive_status) VALUES (2, 200, 0)",
            )
        }

        withTimeout(10_000) {
            while (!source.invalid) kotlinx.coroutines.delay(20)
        }
        assertTrue(source.invalid)
    }

    @Test
    fun conversationListPaging_pagerEmitsMappedDomainRows() = runBlocking {
        insertConversation(1, 100, 0, snippetText = "older")
        insertConversation(2, 200, 0, snippetText = "newer")

        val snapshot = repository.observeConversationListItemsPaged(ArchiveMode.ACTIVE).asSnapshot()

        assertEquals(listOf("2", "1"), snapshot.map { it.id })
        assertEquals("newer", snapshot[0].snippetText)
    }

    // ------------------------------------------------------------------
    // 消息流分页(S10/T10.2):窗口化 / 草稿剔除 / 页内文本+附件装配
    // ------------------------------------------------------------------

    /**
     * 直接驱动 PagingSource 的窗口化(同 conversationListPaging 版):received_timestamp
     * DESC 切页,草稿(status=3)在 SQL 层剔除。
     */
    @Test
    fun messageStreamPaging_pagesFollowSortDesc_andExcludesDrafts() = runBlocking {
        insertConversation(70, 2000L, 0)
        insertMessage(71, 70, 1, 500L)
        insertMessage(72, 70, 1, 400L)
        insertMessage(73, 70, 3, 300L) // 草稿:剔除
        insertMessage(74, 70, 1, 200L)
        insertMessage(75, 70, 1, 100L)

        val source = db.conversationDao().pagingMessageRows(70)

        // 第 1 页:received_timestamp DESC → [71, 72],数据未尽 → nextKey=2。
        val first = source.load(
            PagingSource.LoadParams.Refresh(key = null, loadSize = 2, placeholdersEnabled = false),
        ) as PagingSource.LoadResult.Page
        assertEquals(listOf(71L, 72L), first.data.map { it.message.id })
        assertEquals(2, first.nextKey)

        // 第 2 页:[74, 75](草稿 73 不在行集);placeholders 关闭下 Room 知道总数
        // → 数据耗尽 nextKey=null。
        val second = source.load(
            PagingSource.LoadParams.Append(key = first.nextKey!!, loadSize = 2, placeholdersEnabled = false),
        ) as PagingSource.LoadResult.Page
        assertEquals(listOf(74L, 75L), second.data.map { it.message.id })
        assertNull(second.nextKey)
    }

    /**
     * @Relation 页内装配(S10/T10.2):文本(多部件按行拼接)与附件(uri+类型)随行
     * 返回,语义与 Flow 版 messageStream_aggregatesNonTextParts_asAttachments_andExcludesDrafts
     * 完全一致;走仓库分页面(观察到 Pager → 映射全链)。
     */
    @Test
    fun messageStreamPaging_assemblesTextAndAttachments_perPage() = runBlocking {
        insertConversation(80, 3000L, 0)
        insertMessage(81, 80, 1, 500L)
        insertMessage(82, 80, 1, 400L)
        insertTextPart(800, 81, 80, "look")
        insertTextPart(801, 81, 80, "two") // 多文本部件 → 按行拼接
        insertAttachmentPart(802, 81, 80, "image/jpeg", "content://mms/part/802")
        // 纯附件消息(无文本部件)
        insertAttachmentPart(803, 82, 80, "video/mp4", "content://mms/part/803")

        val snapshot = repository.observeMessagesPaged("80").asSnapshot()

        assertEquals(listOf("81", "82"), snapshot.map { it.id })
        assertEquals("look" + System.lineSeparator() + "two", snapshot[0].text)
        assertEquals(
            listOf(
                dev.bipinnatus.messaging.core.domain.MessageAttachment(
                    uri = "content://mms/part/802",
                    contentType = "image/jpeg",
                    partId = "802",
                ),
            ),
            snapshot[0].attachments,
        )
        assertNull("无文本部件 → null(同 getMessageText 空串语义)", snapshot[1].text)
        assertEquals(
            listOf(
                dev.bipinnatus.messaging.core.domain.MessageAttachment(
                    uri = "content://mms/part/803",
                    contentType = "video/mp4",
                    partId = "803",
                ),
            ),
            snapshot[1].attachments,
        )
    }

    // ------------------------------------------------------------------
    // 消息流:新→旧排序 / 剔除草稿 / 文本聚合
    // ------------------------------------------------------------------

    @Test
    fun messageStream_aggregatesNonTextParts_asAttachments_andExcludesDrafts() = runBlocking {
        insertConversation(60, 1000L, 0)
        insertMessage(61, 60, 1, 100L) // 普通消息
        insertMessage(62, 60, 3, 200L) // 草稿(status=3):附件不进流
        insertTextPart(600, 61, 60, "look")
        insertAttachmentPart(601, 61, 60, "image/jpeg", "content://mms/part/601")
        insertAttachmentPart(602, 62, 60, "image/png", "content://mms/part/602")
        val messages = repository.observeMessages("60").first()
        assertEquals(1, messages.size)
        val message = messages.single()
        assertEquals("look", message.text)
        assertEquals(
            listOf(
                dev.bipinnatus.messaging.core.domain.MessageAttachment(
                    "content://mms/part/601",
                    "image/jpeg",
                ),
            ),
            message.attachments,
        )
    }

    @Test
    fun debugDao_readsTables_andForcesStatus() = runBlocking {
        insertConversation(99, 1000L, 0, snippetText = "dbg")
        insertMessage(100, 99, 4, 100L) // YET_TO_SEND → 在途队列
        val dao = db.debugDao()
        assertEquals(1, dao.pendingMessages().size)
        assertEquals(1, dao.conversations().count { it.id == 99L && it.snippetText == "dbg" })
        assertEquals(1, dao.recentMessages().count { it.id == 100L && it.status == 4 })
        dao.forceMessageStatus(100, 8) // FAILED
        assertEquals(0, dao.pendingMessages().size)
        assertEquals(8, dao.recentMessages().first { it.id == 100L }.status)
    }

    @Test
    fun notificationQueries_matchReadAnchoredSemantics() = runBlocking {
        // S11/T11.5 语义变更(用户规格):通知存活锚 = read(进会话/手动已读才清,
        // 列表进入只置 seen 不清通知)。71 未读(read=0,seen=1 也在列);72 已读
        // (read=1,不进);73 手动下载待取(101,read=0);81 发送失败(8)。
        // S11 复审补遗 ②:接收超 3 天不进通知行集——74 未读但 4 天前,被 cutoff 排除。
        val now = System.currentTimeMillis()
        insertConversation(70, 1000L, 0, latestMessageId = 71)
        insertConversation(80, 2000L, 0, latestMessageId = 81)
        insertMessage(71, 70, 100, now - 100_000L, read = 0)
        insertMessage(72, 70, 100, now - 200_000L, read = 1)
        insertMessage(73, 70, 101, now - 300_000L, read = 0)
        insertMessage(
            74,
            70,
            100,
            now - dev.bipinnatus.messaging.core.data.dao.NOTIFICATION_MAX_AGE_MS - 60_000L,
            read = 0,
        )
        insertMessage(81, 80, 8, now - 400_000L)
        db.openHelper.writableDatabase.execSQL(
            "UPDATE messages SET seen = 1 WHERE _id IN (71, 72)",
        )
        db.openHelper.writableDatabase.execSQL(
            "UPDATE messages SET seen = 0 WHERE _id IN (73)",
        )
        insertTextPart(700, 71, 70, "hello")
        val dao = db.notificationDao()
        val unread = dao.unreadMessages(
            cutoffMillis = now - dev.bipinnatus.messaging.core.data.dao.NOTIFICATION_MAX_AGE_MS,
        )
        assertEquals(
            "seen=1 不排除(read 锚)、超窗不进(cutoff),新→旧",
            listOf(71L, 73L),
            unread.map { it.messageId },
        )
        assertEquals(true, unread.first { it.messageId == 73L }.isManualDownloadNeeded)
        // seen 列投影(S11/T11.5 复审裁决 ①:提醒门输入——71 已示、73 未示)。
        assertEquals(true, unread.first { it.messageId == 71L }.seen)
        assertEquals(false, unread.first { it.messageId == 73L }.seen)
        val failed = dao.failedMessages()
        assertEquals(listOf(81L), failed.map { it.messageId })
        assertEquals(true, failed.single().isSendFailure)
        assertEquals(
            mapOf(70L to null, 80L to null).keys,
            dao.conversationNames(listOf(70L, 80L)).map { it.id }.toSet(),
        )
    }

    /**
     * u9 门禁读面(票面 §3.4):**intercepted=1** 的行被消息流三读(观察/分页/序
     * 事实)+ unreadMessages 四处排除——三处同谓词是 U7-b 锚定位换算的全序契约,
     * 漏一处即锚错位;intercepted=0(SPAM 判定但未拦:开关关/翻案回流)与无分析行
     * 不排除。verification_code 随通知行集带出(「复制验证码」动作数据源)。
     */
    @Test
    fun spamInterception_excludedAcrossAllStreamAndNotificationFaces() = runBlocking {
        insertConversation(90, 1000L, 0)
        insertMessage(91, 90, 100, 500L, read = 0) // 正常 + 验证码
        insertMessage(92, 90, 100, 400L, read = 0) // 拦截垃圾(intercepted=1)
        insertMessage(93, 90, 100, 300L, read = 0) // SPAM 判定未拦截(intercepted=0)
        insertMessage(94, 90, 100, 200L, read = 0) // 未分析(无行)
        insertTextPart(910, 91, 90, "验证码135790")
        insertTextPart(920, 92, 90, "促销回T退订")
        insertTextPart(930, 93, 90, "贷款免息")
        insertTextPart(940, 94, 90, "普通消息")
        insertAnalysis(91, "CLEAN", "'135790'", intercepted = 0)
        insertAnalysis(92, "SPAM", "NULL", intercepted = 1)
        insertAnalysis(93, "SPAM", "NULL", intercepted = 0)

        val dao = db.conversationDao()
        assertEquals(
            "观察流:拦截行 92 剔除,未拦截/未分析照常(新→旧 DESC)",
            listOf(91L, 93L, 94L),
            dao.observeMessageRows(90).first().map { it.message.id },
        )
        assertEquals(
            "序事实读(U7-b 锚面):同一谓词",
            listOf(91L, 93L, 94L),
            dao.readMessageStreamOrderRows(90).map { it.messageId },
        )
        val page = dao.pagingMessageRows(90).load(
            PagingSource.LoadParams.Refresh(
                key = null,
                loadSize = 10,
                placeholdersEnabled = false,
            ),
        ) as PagingSource.LoadResult.Page
        assertEquals(listOf(91L, 93L, 94L), page.data.map { it.message.id })

        val unread = db.notificationDao().unreadMessages(cutoffMillis = 0L)
        assertEquals(
            "通知行集:拦截行不进(持久排除,全量重建路径同此)",
            listOf(91L, 93L, 94L),
            unread.map { it.messageId },
        )
        assertEquals("135790", unread.first { it.messageId == 91L }.verificationCode)
        assertNull(unread.first { it.messageId == 93L }.verificationCode)
        assertNull(unread.first { it.messageId == 94L }.verificationCode)
    }

    /** u9:分析行 SQL helper(直插列值;判定/intercepted 语义由用例组合)。 */
    private fun insertAnalysis(messageId: Long, verdict: String, code: String, intercepted: Int) {
        execSql(
            "INSERT INTO message_analysis (message_id, spam_verdict, spam_score, spam_source, " +
                "verification_code, latency_us, analyzed_at, intercepted) " +
                "VALUES ($messageId, '$verdict', 0.5, 'RULES', $code, 0, 0, $intercepted)",
        )
    }

    @Test
    fun selfSubscriptions_globalSelfRows_filteredByActiveSet() = runBlocking {
        // B1:数据源是全局 self 参与者(不按会话过滤),活动性由 ActiveSubscriptionsSource 过滤。
        execSql("INSERT INTO participants(sub_id, subscription_name) VALUES(1, '卡一')")
        execSql("INSERT INTO participants(sub_id, subscription_name) VALUES(2, '卡二')")
        execSql("INSERT INTO participants(sub_id, subscription_name) VALUES(9, '已拔出的卡')")
        execSql("INSERT INTO participants(sub_id) VALUES(-1)") // 默认 self:不进选择器
        execSql("INSERT INTO participants(sub_id) VALUES(-2)") // other-than-self 哨兵:排除
        activeSubs = setOf(1, 2)
        val subs = repository.observeActiveSelfSubscriptions().first()
        assertEquals(
            listOf(
                dev.bipinnatus.messaging.core.domain.SelfSubscription(1, "卡一"),
                dev.bipinnatus.messaging.core.domain.SelfSubscription(2, "卡二"),
            ),
            subs,
        )
    }

    @Test
    fun messageStream_ordersNewestFirstAndExcludesDrafts() = runBlocking {
        insertConversation(20, sortTimestamp = 500, archiveStatus = 0)
        // 旧→新插入,断言流以新→旧输出(received_timestamp DESC,ConversationMessageData.java:794)。
        insertMessage(101, 20, status = 100, receivedTimestamp = 1000)
        insertMessage(102, 20, status = 1, receivedTimestamp = 2000)
        insertMessage(104, 20, status = 1, receivedTimestamp = 2500)
        // 草稿(status = 3)不进消息流(ConversationMessageData.java:770-772)。
        insertMessage(103, 20, status = 3, receivedTimestamp = 3000)
        // 他会话的消息不得串流。
        insertConversation(21, sortTimestamp = 400, archiveStatus = 0)
        insertMessage(105, 21, status = 100, receivedTimestamp = 9999)

        val messages = repository.observeMessages("20").first()

        assertEquals(listOf("104", "102", "101"), messages.map { it.id })
    }

    @Test
    fun messageStream_aggregatesTextPartsAndUnquotesLegacyEncoding() = runBlocking {
        insertConversation(20, sortTimestamp = 500, archiveStatus = 0)
        // 单文本部件。
        insertMessage(101, 20, status = 100, receivedTimestamp = 1000)
        insertTextPart(1001, 101, 20, "hello")
        // 多文本部件(含引号,验证 quote('|') 编码的解包)。
        insertMessage(102, 20, status = 1, receivedTimestamp = 2000)
        insertTextPart(1002, 102, 20, "a")
        insertTextPart(1003, 102, 20, "it's")
        // 纯附件消息:无文本部件 → text 为 null。
        insertMessage(105, 20, status = 1, receivedTimestamp = 4000)
        insertAttachmentPart(1004, 105, 20, "image/jpeg", "content://part/1004")

        val messages = repository.observeMessages("20").first()
        val byId = messages.associateBy { it.id }

        assertEquals("hello", byId.getValue("101").text)
        // 多部件按行拼接(旧 getMessageText,MessageData.java:662-673)。
        assertEquals("a" + System.lineSeparator() + "it's", byId.getValue("102").text)
        assertNull(byId.getValue("105").text)
    }

    @Test
    fun messageStream_unknownConversationEmitsEmptyList() = runBlocking {
        assertTrue(repository.observeMessages("404").first().isEmpty())
        // 不可解析的领域 id 同样发空列表(RoomConversationRepository 契约)。
        assertTrue(repository.observeMessages("not-a-number").first().isEmpty())
    }

    // ------------------------------------------------------------------
    // 草稿:draft_parts_view 投影
    // ------------------------------------------------------------------

    @Test
    fun draft_aggregatesTextAndAttachmentsFromDraftPartsView() = runBlocking {
        insertConversation(30, sortTimestamp = 600, archiveStatus = 0)
        // 草稿消息(status = 3)+ 一文本部件 + 一附件部件。
        insertMessage(200, 30, status = 3, receivedTimestamp = 100)
        insertTextPart(2001, 200, 30, "draft text")
        insertAttachmentPart(2002, 200, 30, "image/jpeg", "content://part/2002")

        val draft = repository.observeDraft("30").first()

        requireNotNull(draft)
        assertEquals("30", draft.conversationId)
        assertEquals("200", draft.messageId)
        assertEquals("draft text", draft.text)
        assertEquals(1, draft.attachments.size)
        assertEquals("content://part/2002", draft.attachments.single().uri)
        assertEquals("image/jpeg", draft.attachments.single().contentType)
    }

    @Test
    fun draft_noPartsRowYieldsEmptyDraftWithNullMessageId() = runBlocking {
        insertConversation(31, sortTimestamp = 700, archiveStatus = 0)
        // 零部件草稿:视图 LEFT JOIN 产出一行 parts 侧全 NULL(原样保留行为)。
        insertMessage(201, 31, status = 3, receivedTimestamp = 100)

        val draft = repository.observeDraft("31").first()

        requireNotNull(draft)
        assertNull(draft.messageId)
        assertNull(draft.text)
        assertTrue(draft.attachments.isEmpty())
    }

    @Test
    fun settingsSelfRows_projectsHubColumns() = runBlocking {
        // S12:设置 hub 的 self 行查询(旧 rawQuery 投影;`<> -2` 哨兵排除,
        // SettingsData.java:141-146)。默认 self 行(onCreate 预置)在列,-2 排除。
        execSql(
            "INSERT INTO participants(sub_id, subscription_name, display_destination) " +
                "VALUES(1, '卡一', '+86100')",
        )
        execSql("INSERT INTO participants(sub_id) VALUES(-2)")

        val rows = db.conversationDao().settingsSelfRows(otherThanSelfSubId = -2)

        val hub = rows.single { it.subId == 1 }
        assertEquals("卡一", hub.subscriptionName)
        assertEquals("+86100", hub.displayDestination)
    }

    @Test
    fun draft_absentDraftEmitsNull() = runBlocking {
        insertConversation(32, sortTimestamp = 800, archiveStatus = 0)

        assertNull(repository.observeDraft("32").first())
    }

    // ------------------------------------------------------------------
    // U7-b:序事实读(readMessageStreamOrder)+ 分页断序键(锚定位换算的全序前提)
    // ------------------------------------------------------------------

    @Test
    fun messageStreamOrder_descWithTieBreak_andExcludesDrafts() = runBlocking {
        insertConversation(40, sortTimestamp = 1000, archiveStatus = 0)
        // 同刻两行:_id DESC 断序(大 id 在前,与分页流同一条全序)。
        insertMessage(501, 40, status = 100, receivedTimestamp = 700)
        insertMessage(502, 40, status = 1, receivedTimestamp = 700)
        insertMessage(503, 40, status = 3, receivedTimestamp = 900) // 草稿:剔除
        insertMessage(504, 40, status = 100, receivedTimestamp = 300)
        // 他会话不进序。
        insertConversation(41, sortTimestamp = 900, archiveStatus = 0)
        insertMessage(505, 41, status = 100, receivedTimestamp = 5000)

        val order = repository.readMessageStreamOrder("40")

        assertEquals(listOf("502", "501", "504"), order.map { it.messageId })
        assertEquals(700L, order.first().receivedTimestamp)
    }

    @Test
    fun messageStreamOrder_unresolvableIdEmitsEmpty() = runBlocking {
        assertTrue(repository.readMessageStreamOrder("not-a-number").isEmpty())
    }

    @Test
    fun messageStreamPaging_tieBreakOrdersByIdDesc() = runBlocking {
        insertConversation(42, sortTimestamp = 1000, archiveStatus = 0)
        // 同刻两行:U7-b 给 pagingMessageRows 加的 `, _id DESC` 让 LIMIT/OFFSET 窗口
        // 不再依赖插入序(锚行位与列表两侧对齐的前提)。
        insertMessage(601, 42, status = 100, receivedTimestamp = 700)
        insertMessage(602, 42, status = 1, receivedTimestamp = 700)

        val source = db.conversationDao().pagingMessageRows(42)
        val first = source.load(
            PagingSource.LoadParams.Refresh(key = null, loadSize = 2, placeholdersEnabled = false),
        ) as PagingSource.LoadResult.Page
        assertEquals(listOf(602L, 601L), first.data.map { it.message.id })
    }

    /**
     * 会话页移植 14 票:窗口读(Newest/Around)的行集、旧→新方向、hasOlder/hasNewer
     * 证明与 latestMessage(区分“窗口移动”与“真来新消息”)。
     */
    @Test
    fun messageWindow_newestAndAround_proveEdges_andLatestMessage() = runBlocking {
        insertConversation(90, sortTimestamp = 4000, archiveStatus = 0)
        insertMessage(91, 90, status = 100, receivedTimestamp = 100)
        insertMessage(92, 90, status = 100, receivedTimestamp = 200)
        insertMessage(93, 90, status = 100, receivedTimestamp = 300)

        // Newest(2):多取一行证明 hasOlder;返回旧→新、丢弃多出的最旧行。
        val newest = repository.observeMessagesWindow(
            conversationId = "90",
            requests = flowOf(MessageWindowRequest.Newest(size = 2)),
        ).first()
        assertEquals(listOf("92", "93"), newest.messages.map { it.id })
        assertTrue(newest.hasOlder)
        assertFalse(newest.hasNewer)
        assertNull(newest.latestMessage)

        // Around(锚 92,older=2,newer=1):两侧都覆盖到底 → 两个证明位皆 false。
        val aroundCovered = repository.observeMessagesWindow(
            conversationId = "90",
            requests = flowOf(
                MessageWindowRequest.Around(
                    position = MessageStreamOrder(messageId = "92", receivedTimestamp = 200),
                    olderSize = 2,
                    newerSize = 1,
                ),
            ),
        ).first()
        assertEquals(listOf("91", "92", "93"), aroundCovered.messages.map { it.id })
        assertFalse(aroundCovered.hasOlder)
        assertFalse(aroundCovered.hasNewer)
        assertNull(aroundCovered.latestMessage)

        // Around(锚 92,older=1,newer=0):更早一侧多取一行证明 hasOlder;newer 为空
        // → hasNewer=true 且 latestMessage = 当前最新(93)。
        val aroundEdge = repository.observeMessagesWindow(
            conversationId = "90",
            requests = flowOf(
                MessageWindowRequest.Around(
                    position = MessageStreamOrder(messageId = "92", receivedTimestamp = 200),
                    olderSize = 1,
                    newerSize = 0,
                ),
            ),
        ).first()
        assertEquals(listOf("92"), aroundEdge.messages.map { it.id })
        assertTrue(aroundEdge.hasOlder)
        assertTrue(aroundEdge.hasNewer)
        assertEquals("93", aroundEdge.latestMessage?.id)

        // 13 票:行位点查(0 = 最新)——仓库 messageStreamIndex 的两条 DAO 原语。
        val dao = db.conversationDao()
        val position = dao.readMessageStreamOrderRow(conversationId = 90, messageId = 92)!!
        assertEquals(1, dao.countNewerMessageRows(90, position.receivedTimestamp ?: 0, position.messageId))
        val newestPosition = dao.readMessageStreamOrderRow(conversationId = 90, messageId = 93)!!
        assertEquals(0, dao.countNewerMessageRows(90, newestPosition.receivedTimestamp ?: 0, newestPosition.messageId))
        assertNull(dao.readMessageStreamOrderRow(conversationId = 90, messageId = 999))
    }
}
