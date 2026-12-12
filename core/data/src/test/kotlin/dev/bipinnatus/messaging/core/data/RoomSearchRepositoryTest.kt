package dev.bipinnatus.messaging.core.data

import android.content.Context
import androidx.paging.PagingSource
import androidx.paging.testing.asSnapshot
import androidx.room.withTransaction
import dev.bipinnatus.messaging.core.domain.MessageContentKind
import dev.bipinnatus.messaging.core.domain.MessageReadState
import dev.bipinnatus.messaging.core.domain.MessageSearchDirection
import dev.bipinnatus.messaging.core.domain.MessageSearchQuery
import dev.bipinnatus.messaging.core.domain.MessageSearchSort
import dev.bipinnatus.messaging.core.domain.MessageSearchTimeRange
import dev.bipinnatus.messaging.core.domain.MessageSenderKind
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * RoomSearchRepository / SearchDao 的复合搜索断言(U7)。
 *
 * 既有场次同款操作路径(BugleDatabase.create 独立文件走生产 onCreate,execSQL 直插
 * seed,ConversationDaoTest 同款);本类为纯读测试(不触任何写编排面)。覆盖:关键词
 * 子串命中(中文正文/ASCII 大小写折叠)、通配与字面、主题语料 + 展示回退、多文本部件
 * 拼接、草稿/纯附件剔除、卡号维(含未解析 self 剔除)、维间 AND 复合、标题三级回退、
 * 全序分页窗口、失效重放链。
 *
 * seed 纪律(外键已逐连接开启):参与者 → 会话(+ 参与者名册)→ 消息 → 部件。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RoomSearchRepositoryTest {

    private lateinit var db: BugleDatabase
    private lateinit var repository: RoomSearchRepository

    /** 参与者 id 命名空间(self 100x / other 200x;避开 onCreate 预置的默认 self 行 _id=1)。 */
    private val selfSub0 = 1001L
    private val selfSub1 = 1002L

    @Before
    fun setUp() {
        val context = RuntimeEnvironment.getApplication() as Context
        db = BugleDatabase.create(context, "u7-search-test-${System.nanoTime()}")
        repository = RoomSearchRepository(db.searchDao())
    }

    @After
    fun tearDown() {
        db.close()
    }

    private fun execSql(sql: String) {
        db.openHelper.writableDatabase.execSQL(sql)
    }

    private fun sqlLiteral(raw: String): String = "'" + raw.replace("'", "''") + "'"

    private fun insertSelfParticipant(id: Long, subId: Int, name: String?) {
        execSql(
            "INSERT INTO participants (_id, sub_id, subscription_name) " +
                "VALUES ($id, $subId, ${name?.let(::sqlLiteral) ?: "NULL"})",
        )
    }

    private fun insertOtherParticipant(
        id: Long,
        fullName: String? = null,
        displayDestination: String? = null,
        normalizedDestination: String? = null,
    ) {
        execSql(
            "INSERT INTO participants (_id, full_name, display_destination, normalized_destination) " +
                "VALUES ($id, ${fullName?.let(::sqlLiteral) ?: "NULL"}, " +
                "${displayDestination?.let(::sqlLiteral) ?: "NULL"}, " +
                "${normalizedDestination?.let(::sqlLiteral) ?: "NULL"})",
        )
    }

    private fun insertConversation(id: Long) {
        execSql("INSERT INTO conversations (_id, sort_timestamp, archive_status) VALUES ($id, 0, 0)")
    }

    private fun linkParticipant(conversationId: Long, participantId: Long) {
        execSql(
            "INSERT INTO conversation_participants (conversation_id, participant_id) " +
                "VALUES ($conversationId, $participantId)",
        )
    }

    private fun insertMessage(
        id: Long,
        conversationId: Long,
        status: Int,
        receivedTimestamp: Long,
        selfId: Long? = null,
        subject: String? = null,
        read: Int? = null,
        senderParticipantId: Long? = null,
    ) {
        execSql(
            "INSERT INTO messages (_id, conversation_id, message_status, received_timestamp, " +
                "self_id, mms_subject, read, sender_id) " +
                "VALUES ($id, $conversationId, $status, $receivedTimestamp, " +
                "${selfId?.toString() ?: "NULL"}, ${subject?.let(::sqlLiteral) ?: "NULL"}, " +
                "${read?.toString() ?: "NULL"}, ${senderParticipantId?.toString() ?: "NULL"})",
        )
    }

    private fun insertTextPart(id: Long, messageId: Long, conversationId: Long, text: String) {
        execSql(
            "INSERT INTO parts (_id, message_id, conversation_id, text, content_type) " +
                "VALUES ($id, $messageId, $conversationId, ${sqlLiteral(text)}, 'text/plain')",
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
                "VALUES ($id, $messageId, $conversationId, '$contentType', ${sqlLiteral(uri)})",
        )
    }

    /**
     * 两卡 self 参与者 + 两条同关键词命中的卡上消息(11=卡一 ts100 / 12=卡二 ts200)+
     * 一条 self 未解析的同词消息(13 ts300,标题可解析)。返回三行消息 id
     * (新→旧的 expected 排序)。
     */
    private fun seedTwoCards(): Triple<Long, Long, Long> {
        insertSelfParticipant(selfSub0, subId = 0, name = "卡一")
        insertSelfParticipant(selfSub1, subId = 1, name = "卡二")
        insertOtherParticipant(2001, fullName = "Alice")

        insertConversation(1)
        linkParticipant(1, 2001)
        insertMessage(11, 1, status = 100, receivedTimestamp = 100, selfId = selfSub0)
        insertTextPart(1, 11, 1, "甲卡的工作简报 z")

        insertConversation(2)
        linkParticipant(2, 2001)
        insertMessage(12, 2, status = 100, receivedTimestamp = 200, selfId = selfSub1)
        insertTextPart(2, 12, 2, "乙卡的工作简报 z")

        insertConversation(3)
        insertMessage(13, 3, status = 100, receivedTimestamp = 300)
        insertTextPart(3, 13, 3, "无归属的工作简报 z")
        return Triple(11L, 12L, 13L)
    }

    // ------------------------------------------------------------------
    // 关键词维:子串命中 / 字面与大小写 / 主题语料 / 多部件拼接
    // ------------------------------------------------------------------

    @Test
    fun keyword_matchesBySubstring_acrossScriptsAndAsciiFold() = runBlocking {
        seedTwoCards()
        // 全语料按关键词检索(卡号维不设):全部命中按新→旧。
        val hits = repository.searchMessagesPaged(MessageSearchQuery(keywords = "简报"))
            .asSnapshot()
        assertEquals(listOf("13", "12", "11"), hits.map { it.messageId })
        // 中文关键词命中中文正文。
        val chinese = repository.searchMessagesPaged(MessageSearchQuery(keywords = "工作简报"))
            .asSnapshot()
        assertEquals(listOf("13", "12", "11"), chinese.map { it.messageId })
        // ASCII 大小写折叠(SQLite LIKE 原生规则;非 ASCII 无大小写、按字面)。
        insertTextPart(4, 13, 3, "PLEASE CLICK VERIFY")
        val ascii = repository.searchMessagesPaged(MessageSearchQuery(keywords = "verify"))
            .asSnapshot()
        assertEquals(listOf("13"), ascii.map { it.messageId })
    }

    @Test
    fun keyword_isLiteral_notSqlWildcard() = runBlocking {
        insertConversation(1)
        insertMessage(11, 1, status = 100, receivedTimestamp = 100)
        // "abd" 判别 _:字面 "a_c" 不命中(未转义的 _ 会按单字符通配命中 abd);
        // "x50%y_z" 判别 %:字面 "50%" 命中,"%_" 不命中(未转义时 %+ _ = 任意二字)。
        insertTextPart(1, 11, 1, "abd")
        insertMessage(12, 1, status = 100, receivedTimestamp = 200)
        insertTextPart(2, 12, 1, "x50%y_z")

        assertTrue(
            repository.searchMessagesPaged(MessageSearchQuery(keywords = "a_c"))
                .asSnapshot().isEmpty(),
        )
        assertEquals(
            listOf("11"),
            repository.searchMessagesPaged(MessageSearchQuery(keywords = "abd"))
                .asSnapshot().map { it.messageId },
        )
        assertEquals(
            listOf("12"),
            repository.searchMessagesPaged(MessageSearchQuery(keywords = "50%"))
                .asSnapshot().map { it.messageId },
        )
        assertTrue(
            repository.searchMessagesPaged(MessageSearchQuery(keywords = "%_"))
                .asSnapshot().isEmpty(),
        )
    }

    @Test
    fun subject_isSearchable_andBackfillsDisplayText() = runBlocking {
        insertSelfParticipant(selfSub0, subId = 0, name = "卡一")
        insertConversation(1)
        // 图片附件 + 主题、无文本部件:附件本体不进语料,主题进。
        insertMessage(11, 1, status = 100, receivedTimestamp = 100, selfId = selfSub0, subject = "会议纪要")
        insertAttachmentPart(1, 11, 1, "image/jpeg", "content://mms/part/1")

        val hits = repository.searchMessagesPaged(MessageSearchQuery(keywords = "纪要"))
            .asSnapshot()
        assertEquals(listOf("11"), hits.map { it.messageId })
        // 无文本部件 → 展示文本回退主题。
        assertEquals("会议纪要", hits.single().text)
        // 附件名等非语料不命中。
        assertTrue(
            repository.searchMessagesPaged(MessageSearchQuery(keywords = "jpeg"))
                .asSnapshot().isEmpty(),
        )
    }

    @Test
    fun text_aggregatesMultiPartsPerLine() = runBlocking {
        insertConversation(1)
        insertMessage(11, 1, status = 100, receivedTimestamp = 100)
        insertTextPart(1, 11, 1, "带引号的 it's")
        insertTextPart(2, 11, 1, "第二部件")

        val hits = repository.searchMessagesPaged(MessageSearchQuery(keywords = "引号"))
            .asSnapshot()
        assertEquals(listOf("11"), hits.map { it.messageId })
        // 多文本部件按行拼接(与 MessageStreamMapper 同解码;含引号部件验证 quote 解包)。
        assertEquals("带引号的 it's" + System.lineSeparator() + "第二部件", hits.single().text)
    }

    // ------------------------------------------------------------------
    // 过滤维:草稿/纯附件剔除、卡号维、维间 AND、空维契约
    // ------------------------------------------------------------------

    @Test
    fun exclusions_draftAndPureAttachmentStayOut() = runBlocking {
        insertSelfParticipant(selfSub0, subId = 0, name = "卡一")
        insertConversation(1)
        insertMessage(11, 1, status = 3, receivedTimestamp = 100, selfId = selfSub0) // 草稿
        insertTextPart(1, 11, 1, "草稿里的简报 z")
        insertMessage(12, 1, status = 100, receivedTimestamp = 200, selfId = selfSub0)
        insertAttachmentPart(2, 12, 1, "image/jpeg", "content://mms/part/2") // 纯附件

        // 关键词打中草稿正文,但草稿被剔除(message_status <> 3 谓词)。
        assertTrue(
            repository.searchMessagesPaged(MessageSearchQuery(keywords = "草稿"))
                .asSnapshot().isEmpty(),
        )
        // 卡号维单独生效(关键词空 + 卡号集):纯附件不进语料亦不进结果。
        assertTrue(
            repository.searchMessagesPaged(MessageSearchQuery(subIds = setOf(0)))
                .asSnapshot().isEmpty(),
        )
    }

    @Test
    fun subFilter_restrictsBySelfSubId_andExcludesUnresolved() = runBlocking {
        val (idSub0, idSub1, idUnresolved) = seedTwoCards()

        val all = repository.searchMessagesPaged(MessageSearchQuery(keywords = "简报"))
            .asSnapshot()
        assertEquals(listOf(idUnresolved, idSub1, idSub0), all.map { it.messageId.toLong() })
        // 卡号维:{1} → 仅卡二行;{0} → 仅卡一;{0, 1} → 双卡;未解析 self 的行被剔除。
        val sim1 = repository.searchMessagesPaged(MessageSearchQuery(keywords = "简报", subIds = setOf(1)))
            .asSnapshot()
        assertEquals(listOf(idSub1), sim1.map { it.messageId.toLong() })
        assertEquals(1, sim1.single().subId)
        val sim0 = repository.searchMessagesPaged(MessageSearchQuery(keywords = "简报", subIds = setOf(0)))
            .asSnapshot()
        assertEquals(listOf(idSub0), sim0.map { it.messageId.toLong() })
        assertEquals(0, sim0.single().subId)
        val both = repository.searchMessagesPaged(
            MessageSearchQuery(keywords = "简报", subIds = setOf(0, 1)),
        ).asSnapshot()
        assertEquals(listOf(idSub1, idSub0), both.map { it.messageId.toLong() })
        // 卡号维单独生效(关键词空):该卡的全部语料行。
        val browse = repository.searchMessagesPaged(MessageSearchQuery(subIds = setOf(1)))
            .asSnapshot()
        assertEquals(listOf(idSub1), browse.map { it.messageId.toLong() })
    }

    @Test
    fun compound_queryIntersectsAcrossFacets() = runBlocking {
        seedTwoCards()
        // 关键词 ∩ 卡号维:同词行存在于两卡,取交集只余指定卡。
        assertEquals(
            listOf("11"),
            repository.searchMessagesPaged(MessageSearchQuery(keywords = "简报", subIds = setOf(0)))
                .asSnapshot().map { it.messageId },
        )
        assertEquals(
            listOf("12"),
            repository.searchMessagesPaged(MessageSearchQuery(keywords = "简报", subIds = setOf(1)))
                .asSnapshot().map { it.messageId },
        )
        // 维间 AND 不成立的组合 = 空集。
        assertTrue(
            repository.searchMessagesPaged(MessageSearchQuery(keywords = "甲卡", subIds = setOf(1)))
                .asSnapshot().isEmpty(),
        )
    }

    // ------------------------------------------------------------------
    // 标题 / 排序 / 失效重放 / 分页窗口
    // ------------------------------------------------------------------

    @Test
    fun title_resolvesFallbackChain_andJoinsGroupByComma() = runBlocking {
        insertSelfParticipant(selfSub0, subId = 0, name = "卡一")
        // 单回退位(full_name 缺,display_destination 在)。
        insertOtherParticipant(2001, displayDestination = "+86 138 0000")
        insertConversation(1)
        linkParticipant(1, 2001)
        insertMessage(11, 1, status = 100, receivedTimestamp = 100, selfId = selfSub0)
        insertTextPart(1, 11, 1, "one z")
        val single = repository.searchMessagesPaged(MessageSearchQuery(keywords = "one"))
            .asSnapshot().single()
        assertEquals("+86 138 0000", single.conversationTitle)

        // 群:两个全名参与者逗号连接(group_concat 无序,断言以集合承载)。
        insertOtherParticipant(2002, fullName = "Alice")
        insertOtherParticipant(2003, fullName = "Bob")
        insertConversation(2)
        linkParticipant(2, 2002)
        linkParticipant(2, 2003)
        insertMessage(12, 2, status = 100, receivedTimestamp = 200, selfId = selfSub0)
        insertTextPart(3, 12, 2, "two z")
        val group = repository.searchMessagesPaged(MessageSearchQuery(keywords = "two"))
            .asSnapshot()
        assertTrue(group.single().conversationTitle in setOf("Alice, Bob", "Bob, Alice"))
    }

    @Test
    fun paging_followsFullOrder_andSplitsWindows() = runBlocking {
        insertSelfParticipant(selfSub0, subId = 0, name = "卡一")
        insertConversation(1)
        insertMessage(11, 1, status = 100, receivedTimestamp = 100)
        insertTextPart(1, 11, 1, "z")
        // 同刻两行:received_timestamp 出并列,二级键 _id DESC 定全序。
        insertMessage(12, 1, status = 100, receivedTimestamp = 110)
        insertTextPart(2, 12, 1, "z")
        insertMessage(13, 1, status = 100, receivedTimestamp = 110)
        insertTextPart(3, 13, 1, "z")

        val source = db.searchDao().pagingSearchMessageRows(
            pattern = "%z%", filterBySubs = 0, subIds = listOf(-1),
        )
        val first = source.load(
            PagingSource.LoadParams.Refresh(key = null, loadSize = 2, placeholdersEnabled = false),
        ) as PagingSource.LoadResult.Page
        // 110 并列两行按 _id DESC;100 行垫后(下页)。
        assertEquals(listOf(13L, 12L), first.data.map { it.messageId })
        assertEquals(2, first.nextKey)
        val second = source.load(
            PagingSource.LoadParams.Append(key = first.nextKey!!, loadSize = 2, placeholdersEnabled = false),
        ) as PagingSource.LoadResult.Page
        assertEquals(listOf(11L), second.data.map { it.messageId })
        assertEquals(null, second.nextKey)
    }

    // ------------------------------------------------------------------
    // 六维过滤 + 来源投影 + 排序(方向 B 重设计票)
    // ------------------------------------------------------------------

    /**
     * 六维 seed:六条同词「验证码」消息,每维各有一条与众不同者:
     *  - 21 收件·已读·纯文本·联系人(ts 1000)
     *  - 22 发件·未读·含附件·服务号(ts 2000)
     *  - 23 收件·未读·纯文本·服务号(ts 3000)
     *  - 24 收件·已读·纯文本·联系人(ts 4000,自家卡二)
     *  - 其余行在各子断言里按维剔除验证。
     * sender_id 指向对话方参与者(2001 联系人 / 2002 服务号)。
     */
    private fun seedSixFacets() {
        insertSelfParticipant(selfSub0, subId = 0, name = "卡一")
        insertSelfParticipant(selfSub1, subId = 1, name = "卡二")
        insertOtherParticipant(2001, fullName = "Alice")
        insertOtherParticipant(2002, displayDestination = "10655000")

        insertConversation(1)
        linkParticipant(1, 2001)
        insertMessage(21, 1, status = 100, receivedTimestamp = 1000, selfId = selfSub0, read = 1, senderParticipantId = 2001)
        insertTextPart(21, 21, 1, "验证码 1111")
        insertMessage(22, 1, status = 1, receivedTimestamp = 2000, selfId = selfSub0, read = 0, senderParticipantId = 2002)
        insertTextPart(22, 22, 1, "验证码截图")
        insertAttachmentPart(23, 22, 1, "image/jpeg", "content://mms/part/23")

        insertConversation(2)
        linkParticipant(2, 2002)
        insertMessage(23, 2, status = 100, receivedTimestamp = 3000, selfId = selfSub0, read = 0, senderParticipantId = 2002)
        insertTextPart(24, 23, 2, "您的验证码 2222")

        insertConversation(3)
        linkParticipant(3, 2001)
        insertMessage(24, 3, status = 100, receivedTimestamp = 4000, selfId = selfSub1, read = 1, senderParticipantId = 2001)
        insertTextPart(25, 24, 3, "验证码 3333")
    }

    @Test
    fun projection_carriesDirectionReadAttachmentAndSenderKind() = runBlocking {
        seedSixFacets()

        val hits = repository.searchMessagesPaged(MessageSearchQuery(keywords = "验证码"))
            .asSnapshot()
        assertEquals(listOf("24", "23", "22", "21"), hits.map { it.messageId })
        val byId = hits.associateBy { it.messageId }

        assertFalse(byId.getValue("21").isOutgoing)
        assertTrue(byId.getValue("21").isRead)
        assertFalse(byId.getValue("21").hasAttachment)
        assertEquals(MessageSenderKind.CONTACT, byId.getValue("21").senderKind)

        assertTrue(byId.getValue("22").isOutgoing)
        assertFalse(byId.getValue("22").isRead)
        assertTrue(byId.getValue("22").hasAttachment)
        assertEquals(MessageSenderKind.SERVICE, byId.getValue("22").senderKind)

        assertEquals(MessageSenderKind.SERVICE, byId.getValue("23").senderKind)
        assertEquals(MessageSenderKind.CONTACT, byId.getValue("24").senderKind)
    }

    @Test
    fun facet_direction_filtersByStatus() = runBlocking {
        seedSixFacets()

        val incoming = repository.searchMessagesPaged(
            MessageSearchQuery(keywords = "验证码", direction = MessageSearchDirection.INCOMING),
        ).asSnapshot().map { it.messageId }
        assertEquals(listOf("24", "23", "21"), incoming)

        val outgoing = repository.searchMessagesPaged(
            MessageSearchQuery(keywords = "验证码", direction = MessageSearchDirection.OUTGOING),
        ).asSnapshot().map { it.messageId }
        assertEquals(listOf("22"), outgoing)

        val all = repository.searchMessagesPaged(
            MessageSearchQuery(keywords = "验证码", direction = MessageSearchDirection.ALL),
        ).asSnapshot().map { it.messageId }
        assertEquals(listOf("24", "23", "22", "21"), all)
    }

    @Test
    fun facet_types_filtersByAttachmentPresence() = runBlocking {
        seedSixFacets()

        val textOnly = repository.searchMessagesPaged(
            MessageSearchQuery(keywords = "验证码", types = setOf(MessageContentKind.TEXT)),
        ).asSnapshot().map { it.messageId }
        assertEquals(listOf("24", "23", "21"), textOnly)

        val withAttachment = repository.searchMessagesPaged(
            MessageSearchQuery(keywords = "验证码", types = setOf(MessageContentKind.HAS_ATTACHMENT)),
        ).asSnapshot().map { it.messageId }
        assertEquals(listOf("22"), withAttachment)

        val both = repository.searchMessagesPaged(
            MessageSearchQuery(
                keywords = "验证码",
                types = setOf(MessageContentKind.TEXT, MessageContentKind.HAS_ATTACHMENT),
            ),
        ).asSnapshot().map { it.messageId }
        assertEquals(listOf("24", "23", "22", "21"), both)
    }

    @Test
    fun facet_readStates_filtersByReadColumn() = runBlocking {
        seedSixFacets()

        val unread = repository.searchMessagesPaged(
            MessageSearchQuery(keywords = "验证码", readStates = setOf(MessageReadState.UNREAD)),
        ).asSnapshot().map { it.messageId }
        assertEquals(listOf("23", "22"), unread)

        val read = repository.searchMessagesPaged(
            MessageSearchQuery(keywords = "验证码", readStates = setOf(MessageReadState.READ)),
        ).asSnapshot().map { it.messageId }
        assertEquals(listOf("24", "21"), read)
    }

    @Test
    fun facet_senderKinds_filtersByContactPresence() = runBlocking {
        seedSixFacets()

        val contact = repository.searchMessagesPaged(
            MessageSearchQuery(keywords = "验证码", senderKinds = setOf(MessageSenderKind.CONTACT)),
        ).asSnapshot().map { it.messageId }
        assertEquals(listOf("24", "21"), contact)

        val service = repository.searchMessagesPaged(
            MessageSearchQuery(keywords = "验证码", senderKinds = setOf(MessageSenderKind.SERVICE)),
        ).asSnapshot().map { it.messageId }
        assertEquals(listOf("23", "22"), service)
    }

    @Test
    fun facet_timeRange_invertedWindowIsEmptyAndAllTimeUnfiltered() = runBlocking {
        seedSixFacets()

        // 起 > 止的交叉区间恒空(契约面不抛错、零行)。
        val inverted = repository.searchMessagesPaged(
            MessageSearchQuery(
                keywords = "验证码",
                timeRange = MessageSearchTimeRange.Custom(
                    startDateEpochDay = 20_798L,
                    endDateEpochDay = 20_788L,
                ),
            ),
        ).asSnapshot()
        assertTrue(inverted.isEmpty())

        // 全时间不过滤:四行全量(半开窗的整日界包含语义在下一用例验证)。
        val all = repository.searchMessagesPaged(MessageSearchQuery(keywords = "验证码"))
            .asSnapshot()
        assertEquals(4, all.size)
    }

    @Test
    fun facet_customDayWindow_includesWholeEndDay() = runBlocking {
        insertSelfParticipant(selfSub0, subId = 0, name = "卡一")
        insertConversation(1)
        // 2026-12-01 本地零点前后各一条(以系统时区计算锚点,避免写死时区)。
        val startMillis = java.time.LocalDate.of(2026, 12, 1)
            .atStartOfDay(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
        val dayMillis = 86_400_000L
        insertMessage(31, 1, status = 100, receivedTimestamp = startMillis - 1, selfId = selfSub0)
        insertTextPart(31, 31, 1, "验证码 前")
        insertMessage(32, 1, status = 100, receivedTimestamp = startMillis, selfId = selfSub0)
        insertTextPart(32, 32, 1, "验证码 中")
        insertMessage(33, 1, status = 100, receivedTimestamp = startMillis + dayMillis - 1, selfId = selfSub0)
        insertTextPart(33, 33, 1, "验证码 后")
        insertMessage(34, 1, status = 100, receivedTimestamp = startMillis + dayMillis, selfId = selfSub0)
        insertTextPart(34, 34, 1, "验证码 隔")

        val hits = repository.searchMessagesPaged(
            MessageSearchQuery(
                keywords = "验证码",
                timeRange = MessageSearchTimeRange.Custom(
                    startDateEpochDay = 20_788L,
                    endDateEpochDay = 20_788L,
                ),
            ),
        ).asSnapshot().map { it.messageId }
        assertEquals(listOf("33", "32"), hits)
    }

    @Test
    fun sort_ascReversesFullOrder() = runBlocking {
        seedSixFacets()

        val desc = repository.searchMessagesPaged(MessageSearchQuery(keywords = "验证码"))
            .asSnapshot().map { it.messageId }
        assertEquals(listOf("24", "23", "22", "21"), desc)

        val asc = repository.searchMessagesPaged(
            MessageSearchQuery(keywords = "验证码", sort = MessageSearchSort.OLDEST_FIRST),
        ).asSnapshot().map { it.messageId }
        assertEquals(listOf("21", "22", "23", "24"), asc)
    }

    @Test
    fun paging_sourceInvalidatesOnPartsWrite() = runBlocking {
        seedTwoCards()
        val source = db.searchDao().pagingSearchMessageRows(
            pattern = "%简报%", filterBySubs = 0, subIds = listOf(-1),
        )
        source.load(
            PagingSource.LoadParams.Refresh(key = null, loadSize = 5, placeholdersEnabled = false),
        )

        db.withTransaction {
            execSql(
                "INSERT INTO messages (_id, conversation_id, message_status, received_timestamp) " +
                    "VALUES (21, 1, 100, 900)",
            )
            execSql(
                "INSERT INTO parts (_id, message_id, conversation_id, text, content_type) " +
                    "VALUES (9, 21, 1, ${sqlLiteral("新简报 z")}, 'text/plain')",
            )
        }

        withTimeout(10_000) {
            while (!source.invalid) delay(20)
        }
        assertTrue(source.invalid)
    }
}
