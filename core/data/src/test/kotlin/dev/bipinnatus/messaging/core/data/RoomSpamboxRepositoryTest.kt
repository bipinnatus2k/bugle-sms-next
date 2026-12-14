package dev.bipinnatus.messaging.core.data

import android.content.Context
import dev.bipinnatus.messaging.core.data.dao.AnalysisDao
import dev.bipinnatus.messaging.core.data.sync.SyncConversationOrchestrator
import dev.bipinnatus.messaging.core.domain.MessageRepository
import dev.bipinnatus.messaging.core.domain.MessageTag
import dev.bipinnatus.messaging.core.domain.MessagingNotifier
import dev.bipinnatus.messaging.core.domain.SpamboxRepository
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.Locale

/**
 * [RoomSpamboxRepository] 语义测试(u9 T4):读源锚 intercepted 位、翻案
 * (verdict/intercepted 修订 + 会话元数据补推)、删除(复用 MessageRepository
 * 语义 = 行消失)、未拦截行不可翻案。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RoomSpamboxRepositoryTest {

    private lateinit var db: BugleDatabase
    private lateinit var analysisDao: AnalysisDao
    private lateinit var repository: SpamboxRepository
    private lateinit var trainer: RecordingTrainer

    @Before
    fun setUp() {
        val context = RuntimeEnvironment.getApplication() as Context
        db = BugleDatabase.create(context, "u9-spambox-test-${System.nanoTime()}")
        analysisDao = db.analysisDao()
        val trainer = RecordingTrainer()
        this.trainer = trainer
        repository = RoomSpamboxRepository(
            database = db,
            analysisDao = analysisDao,
            interceptRuleDao = db.interceptRuleDao(),
            // 删除腿跑真实 RoomMessageRepository 语义太重(telephony/通知面);测试
            // 断言 = 行消失与 analysis 级联,委托面用等价直删(数据库 DELETE +
            // CASCADE)锁定"行消失"语义,完整删除链归 :app/引擎测试面。
            messageRepository = object : MessageRepository {
                override suspend fun sendMessage(
                    message: dev.bipinnatus.messaging.core.domain.OutgoingMessage,
                ) = throw UnsupportedOperationException()

                override suspend fun sendMessageToRecipients(
                    recipientsJoined: String,
                    body: String,
                    subject: String?,
                    subId: Int,
                ) = throw UnsupportedOperationException()

                override suspend fun saveDraft(conversationId: String, text: String) =
                    throw UnsupportedOperationException()

                override suspend fun deleteMessage(messageId: String) {
                    db.openHelper.writableDatabase.execSQL(
                        "DELETE FROM messages WHERE _id = ${messageId.toLongOrNull() ?: -1}",
                    )
                }

                override suspend fun resendMessage(messageId: String) =
                    throw UnsupportedOperationException()

                override suspend fun redownloadMms(messageId: String) =
                    throw UnsupportedOperationException()
            },
            notifier = RecordingNotifier(),
            feedbackTrainer = trainer,
            orchestrator = SyncConversationOrchestrator(
                database = db,
                gateway = NoopGateway(),
                simCountryForSub = { null },
                defaultSmsSubscriptionId = { -1 },
            ),
        )
    }

    @After
    fun tearDown() {
        db.close()
    }

    private fun exec(sql: String) = db.openHelper.writableDatabase.execSQL(sql)

    /** 种子:会话 50 + 两条消息(51 拦截垃圾 / 52 正常)+ parts + analysis 行。 */
    private fun seed() {
        exec("INSERT INTO conversations (_id, sort_timestamp, archive_status) VALUES (50, 0, 0)")
        exec(
            "INSERT INTO messages (_id, conversation_id, message_status, received_timestamp, " +
                "read, seen) VALUES (51, 50, 100, 500, 0, 1)",
        )
        exec(
            "INSERT INTO messages (_id, conversation_id, message_status, received_timestamp, " +
                "read, seen) VALUES (52, 50, 100, 400, 0, 0)",
        )
        exec(
            "INSERT INTO parts (_id, message_id, conversation_id, text, content_type) " +
                "VALUES (510, 51, 50, '促销回T退订', 'text/plain')",
        )
        exec("INSERT INTO participants (_id, sub_id, display_destination) VALUES (5, -2, '1555')")
        exec("UPDATE messages SET sender_id = 5 WHERE _id = 51")
        exec(
            "INSERT INTO message_analysis (message_id, spam_verdict, spam_score, spam_source, " +
                "verification_code, latency_us, analyzed_at, intercepted) " +
                "VALUES (51, 'SPAM', 1.0, 'RULES', NULL, 0, 0, 1)",
        )
        // 未拦截的 SPAM 判定行(开关关形态):不进垃圾箱。
        exec(
            "INSERT INTO message_analysis (message_id, spam_verdict, spam_score, spam_source, " +
                "verification_code, latency_us, analyzed_at, intercepted) " +
                "VALUES (52, 'SPAM', 1.0, 'RULES', NULL, 0, 0, 0)",
        )
    }

    @Test
    fun observeSpamMessages_anchorsOnInterceptedOnly() = runTest {
        seed()

        val rows = repository.observeSpamMessages().first()

        assertEquals(1, rows.size)
        assertEquals("51", rows.single().messageId)
        assertEquals("50", rows.single().conversationId)
        assertEquals("1555", rows.single().senderDestination)
        assertEquals("促销回T退订", rows.single().snippet)
        assertEquals(500L, rows.single().receivedTimestamp)
        // 存量未打标行:tags 空(种子行 tags=null)。
        assertEquals(emptyList<MessageTag>(), rows.single().tags)
    }

    @Test
    fun observeSpamMessages_decodesStoredTags() = runTest {
        seed()
        analysisDao.updateTags(51, "[\"AD_LOAN\",\"IL_GAMBLING\"]")

        val rows = repository.observeSpamMessages().first()

        assertEquals(
            listOf(MessageTag.AD_LOAN, MessageTag.IL_GAMBLING),
            rows.single().tags,
        )
    }

    @Test
    fun markNotSpam_revisesVerdictAndRepushesConversationMetadata() = runTest {
        seed()

        repository.markNotSpam("51")

        // 门禁面撤销:verdict=CLEAN + intercepted=0(行出垃圾箱、回通知/消息流)。
        assertEquals("CLEAN", analysisDao.spamVerdictOf(51))
        assertEquals(
            0,
            db.openHelper.writableDatabase
                .query("SELECT intercepted FROM message_analysis WHERE message_id = 51").use { c ->
                    c.moveToFirst()
                    c.getInt(0)
                },
        )
        // 会话元数据补推:垃圾首条会话从 sort_timestamp=0(不可见)推进到该消息的
        // 接收时间(回列表面)。
        assertEquals(
            500L,
            db.openHelper.writableDatabase
                .query("SELECT sort_timestamp, latest_message_id FROM conversations WHERE _id = 50").use { c ->
                    c.moveToFirst()
                    c.getLong(0)
                },
        )
        // 垃圾箱流即时反映(Room 失效):空。
        assertTrue(repository.observeSpamMessages().first().isEmpty())
    }

    @Test
    fun markNotSpam_onUninterceptedRowIsNoop() = runTest {
        seed()

        // 52 是 SPAM 判定但未拦截(intercepted=0):不可翻案。
        repository.markNotSpam("52")

        assertEquals("SPAM", analysisDao.spamVerdictOf(52))
        assertEquals(
            0L,
            db.openHelper.writableDatabase
                .query("SELECT sort_timestamp FROM conversations WHERE _id = 50").use { c ->
                    c.moveToFirst()
                    c.getLong(0)
                },
        )
    }

    @Test
    fun deleteSpamMessage_removesRowAndCascadesAnalysis() = runTest {
        seed()

        repository.deleteSpamMessage("51")

        assertNull(analysisDao.spamVerdictOf(51))
        assertEquals(
            0,
            db.openHelper.writableDatabase
                .query("SELECT COUNT(*) FROM messages WHERE _id = 51").use { c ->
                    c.moveToFirst()
                    c.getInt(0)
                },
        )
        assertTrue(repository.observeSpamMessages().first().isEmpty())
    }

    // ---- u10:标为垃圾(手动拦截)+ 发件人白/黑落点 -----------------------------

    @Test
    fun markAsSpam_landsInterceptedAnalysisRow_andAppearsInSpambox() = runTest {
        seed()

        // 52 = 无 analysis 行的正常消息(u10 前提:正常消息也可被手动标垃圾)。
        repository.markAsSpam("52", blockSender = false)

        val row = db.openHelper.writableDatabase
            .query("SELECT spam_verdict, intercepted FROM message_analysis WHERE message_id = 52")
            .use { c ->
                c.moveToFirst()
                Pair(c.getString(0), c.getInt(1))
            }
        assertEquals("SPAM", row.first)
        assertEquals(1, row.second)
        // 垃圾箱流即时反映(Room 失效)。
        assertEquals(listOf("51", "52"), repository.observeSpamMessages().first().map { it.messageId })
    }

    @Test
    fun markAsSpam_withBlockSender_landsDenyRule() = runTest {
        seed()

        repository.markAsSpam("52", blockSender = true)

        // 52 的发件人未设(种子无 sender_id)→ 无 senderDestination,黑名单静默跳过。
        assertEquals(
            0,
            db.openHelper.writableDatabase
                .query("SELECT COUNT(*) FROM intercept_sender_rules").use { c ->
                    c.moveToFirst()
                    c.getInt(0)
                },
        )

        // 有发件人的行:勾选拉黑 → DENY 记录落库。
        repository.markAsSpam("51", blockSender = true)
        assertEquals(
            "1555",
            db.openHelper.writableDatabase
                .query("SELECT destination FROM intercept_sender_rules WHERE allow = 0").use { c ->
                    c.moveToFirst()
                    c.getString(0)
                },
        )
    }

    @Test
    fun markNotSpam_withAllowSender_landsAllowRule() = runTest {
        seed()

        repository.markNotSpam("51", allowSender = true)

        assertEquals(
            "1555",
            db.openHelper.writableDatabase
                .query("SELECT destination FROM intercept_sender_rules WHERE allow = 1").use { c ->
                    c.moveToFirst()
                    c.getString(0)
                },
        )
    }

    // ---- u10 后置收尾:发件人规则键归一化(格式变体失效修正)------------------

    @Test
    fun markNotSpam_withAllowSender_normalizesRuleKey() = runTest {
        seed()
        exec("UPDATE participants SET display_destination = '13800138000' WHERE _id = 5")
        val previous = Locale.getDefault()
        Locale.setDefault(Locale.CHINA)
        try {
            repository.markNotSpam("51", allowSender = true)

            assertEquals(
                "+8613800138000",
                db.openHelper.writableDatabase
                    .query("SELECT destination FROM intercept_sender_rules WHERE allow = 1")
                    .use { c ->
                        c.moveToFirst()
                        c.getString(0)
                    },
            )
        } finally {
            Locale.setDefault(previous)
        }
    }

    @Test
    fun markAsSpam_withBlockSender_normalizesRuleKey() = runTest {
        seed()
        exec("UPDATE participants SET display_destination = '13800138000' WHERE _id = 5")
        exec("UPDATE messages SET sender_id = 5 WHERE _id = 52")
        val previous = Locale.getDefault()
        Locale.setDefault(Locale.CHINA)
        try {
            repository.markAsSpam("52", blockSender = true)

            assertEquals(
                "+8613800138000",
                db.openHelper.writableDatabase
                    .query("SELECT destination FROM intercept_sender_rules WHERE allow = 0")
                    .use { c ->
                        c.moveToFirst()
                        c.getString(0)
                    },
            )
        } finally {
            Locale.setDefault(previous)
        }
    }

    // ---- u11:误报/漏报修正回流(反馈流水 + 在线训练)---------------------------

    @Test
    fun markNotSpam_onSpamVerdict_recordsFeedbackAndTrainsClean() = runTest {
        seed()

        repository.markNotSpam("51", allowSender = false)

        // 反馈流水:FLIP_TO_CLEAN,previous=SPAM(审计 + T6 语料)。
        val feedback = db.openHelper.writableDatabase
            .query("SELECT event, previous_verdict FROM analysis_feedback").use { c ->
                c.moveToFirst()
                Pair(c.getString(0), c.getString(1))
            }
        assertEquals("FLIP_TO_CLEAN", feedback.first)
        assertEquals("SPAM", feedback.second)
        // 训练缝:翻案样本 (正文, isSpam=false) 到达训练器。
        assertEquals(listOf("促销回T退订" to false), trainer.trained)
    }

    @Test
    fun markAsSpam_onUncertainVerdict_recordsFeedbackAndTrainsSpam() = runTest {
        seed()

        // 52 = 开关关形态(SPAM 判定未拦截):用户手动标 = 漏报修正,是有效反馈
        // 事件(previous=SPAM 照记);正文命中训练缝(isSpam=true)。
        exec(
            "INSERT INTO parts (_id, message_id, conversation_id, text, content_type) " +
                "VALUES (520, 52, 50, '贷款免息', 'text/plain')",
        )
        repository.markAsSpam("52", blockSender = false)

        val feedback = db.openHelper.writableDatabase
            .query("SELECT event, previous_verdict FROM analysis_feedback WHERE message_id = 52")
            .use { c ->
                c.moveToFirst()
                Pair(c.getString(0), c.getString(1))
            }
        assertEquals("MARK_SPAM", feedback.first)
        assertEquals("SPAM", feedback.second)
        assertEquals(1, trainer.trained.count { it.first == "贷款免息" && it.second })
    }

    @Test
    fun alreadySpamRemark_doesNotDoubleTrain() = runTest {
        seed()

        // 51 已是 SPAM+intercepted=1:重复标 = 幂等,不重复训练/流水。
        repository.markAsSpam("51", blockSender = false)

        assertEquals(0, trainer.trained.size)
        assertEquals(
            0,
            db.openHelper.writableDatabase
                .query("SELECT COUNT(*) FROM analysis_feedback WHERE message_id = 51").use { c ->
                    c.moveToFirst()
                    c.getInt(0)
                },
        )
    }

    /** u11:训练缝替身(记录到达训练器的样本;计数返回值照实递增)。 */
    private class RecordingTrainer : dev.bipinnatus.messaging.core.domain.SpamFeedbackTrainer {
        val trained = mutableListOf<Pair<String, Boolean>>()
        override fun train(body: String, isSpam: Boolean): Int {
            trained += body to isSpam
            return trained.size
        }
    }

    /** u10:通知面替身(silent 重建尾腿的记录面)。 */
    private class RecordingNotifier : MessagingNotifier {
        val rebuilds = mutableListOf<Pair<Boolean, String?>>()
        override suspend fun updateMessages(silent: Boolean, conversationId: String?) {
            rebuilds += silent to conversationId
        }
        override suspend fun updateErrors(silent: Boolean) = Unit
        override suspend fun refreshAfterMarkRead(conversationId: String) = Unit
        override suspend fun refreshAfterMarkAllSeen() = Unit
        override suspend fun deleteConversationChannel(conversationId: String) = Unit
    }

    /** 直删腿的网关替身(spambox 测试不触 telephony 面;接口面逐成员 Noop)。 */
    private class NoopGateway : dev.bipinnatus.messaging.core.domain.TelephonySmsGateway {
        override suspend fun insertInbox(
            message: dev.bipinnatus.messaging.core.domain.TelephonySmsGateway.IncomingSms,
        ): String? = null

        override suspend fun insertSentMessage(
            message: dev.bipinnatus.messaging.core.domain.TelephonySmsGateway.SentSmsInsert,
        ): String? = null

        override suspend fun updateSmsSendingStatus(
            smsMessageUri: String,
            state: dev.bipinnatus.messaging.core.domain.MessageState,
            dateSentMillis: Long,
        ): Boolean = false

        override suspend fun updateSmsDeliveryStatus(
            smsMessageUri: String?,
            telephonyStatus: Int,
            dateSentMillis: Long,
        ) = Unit

        override suspend fun markThreadRead(
            threadId: Long,
            beforeTimestampMillis: Long,
        ): Int = 0

        override suspend fun deleteTelephonyThread(
            threadId: Long,
            cutoffTimestampMillis: Long,
        ): Int = 0

        override suspend fun querySmsInWindow(
            fromMillis: Long,
            toMillis: Long,
        ): List<dev.bipinnatus.messaging.core.domain.TelephonySmsGateway.TelephonySmsRecord> =
            emptyList()

        override suspend fun countSmsInWindow(fromMillis: Long, toMillis: Long): Int = 0

        override suspend fun queryMmsInWindow(
            fromMillis: Long,
            toMillis: Long,
        ): List<dev.bipinnatus.messaging.core.domain.TelephonySmsGateway.MmsRecord> = emptyList()

        override suspend fun countMmsInWindow(fromMillis: Long, toMillis: Long): Int = 0

        override suspend fun queryMmsParts(
            messageIds: List<Long>,
        ): List<dev.bipinnatus.messaging.core.domain.TelephonySmsGateway.MmsPartRecord> =
            emptyList()

        override suspend fun queryMmsSenderAddress(mmsId: Long): String? = null

        override suspend fun getRecipientsByThread(threadId: Long): List<String> = emptyList()

        override suspend fun getOrCreateThreadId(recipient: String): Long = 1L

        override suspend fun getOrCreateThreadId(recipients: List<String>): Long = 1L

        override suspend fun deleteTelephonyMessage(uri: String): Int = 0
    }
}
