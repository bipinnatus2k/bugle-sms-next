package dev.bipinnatus.messaging.core.data.receive

import android.content.ContentValues
import android.content.Context
import android.provider.Telephony.Sms
import dev.bipinnatus.messaging.core.data.BugleDatabase
import dev.bipinnatus.messaging.core.data.di.ConversationSelfIdNotifierAccess
import dev.bipinnatus.messaging.core.data.di.ConversationUiReadAccess
import dev.bipinnatus.messaging.core.data.di.SyncAccess
import dev.bipinnatus.messaging.core.data.participant.ParticipantRefresher
import dev.bipinnatus.messaging.core.data.sync.SyncConversationOrchestrator
import dev.bipinnatus.messaging.core.data.sync.SyncParticipant
import dev.bipinnatus.messaging.core.data.sync.SyncPhoneCodec
import dev.bipinnatus.messaging.core.domain.InterceptRulesSource
import dev.bipinnatus.messaging.core.domain.MessageAnalysis
import dev.bipinnatus.messaging.core.domain.MessageTag
import dev.bipinnatus.messaging.core.domain.MessageTagClassifier
import dev.bipinnatus.messaging.core.domain.MessageState
import dev.bipinnatus.messaging.core.domain.SmsContentAnalyzer
import dev.bipinnatus.messaging.core.domain.SpamSource
import dev.bipinnatus.messaging.core.domain.SpamVerdict
import dev.bipinnatus.messaging.core.domain.SyncService
import dev.bipinnatus.messaging.core.domain.TelephonySmsGateway
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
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
 * ReceiveSmsUseCase 的编排面单测(S6/C4 重排:落库半边自持后,原 fake 委托面记录断言改为
 * **同语义的 Room 行断言**——断言意图(subId/地址缺省、read/seen 判定、smsc 条件、
 * 主/secondary 分支、通知顺序)逐条保留,bugle 事务的端到端等价仍由 :app 特征测试
 * (ReceiveSmsMessageActionCharacterizationTest,断言零改)在真实链上裁判)。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ReceiveSmsUseCaseTest {

    private lateinit var context: Context
    private lateinit var db: BugleDatabase
    private lateinit var legacy: FakeLegacyOperations
    private lateinit var gateway: FakeGateway
    private lateinit var syncService: RecordingSyncService
    private lateinit var analyzer: FakeAnalyzer
    private lateinit var interceptRules: FakeInterceptRules
    private lateinit var useCase: ReceiveSmsUseCase

    /** per-sub 门禁开关(用例内翻动;默认开 = 票面 §7 裁定 5)。 */
    private var spamFilterOn = true

    /** T5(u15):打标腿受控调度器(advanceUntilIdle 后断言落库)。 */
    @OptIn(ExperimentalCoroutinesApi::class)
    private val tagDispatcher = StandardTestDispatcher()
    private val tagScope = CoroutineScope(tagDispatcher)

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication() as Context
        db = BugleDatabase.create(context, "c4-receive-test-${System.nanoTime()}")
        legacy = FakeLegacyOperations()
        gateway = FakeGateway()
        syncService = RecordingSyncService()
        analyzer = FakeAnalyzer()
        interceptRules = FakeInterceptRules()
        SyncAccess.testOverride = syncService
        ConversationUiReadAccess.testOverride = FakeUiReads(legacy)
        ConversationSelfIdNotifierAccess.testOverride = FakeSelfIdNotifier(legacy)
        useCase = ReceiveSmsUseCase(
            context = context,
            database = db,
            gateway = gateway,
            legacy = legacy,
            analyzer = analyzer,
            interceptRules = interceptRules,
            spamFilterEnabled = { spamFilterOn },
            // T5(u15):打标分类器替身(含「放款」→ AD_LOAN;受控调度器断言异步落库)。
            tagClassifier = MessageTagClassifier { body ->
                if (body.contains("放款")) listOf(MessageTag.AD_LOAN) else null
            },
            tagScope = tagScope,
            orchestratorFactory = { gw ->
                val codec = SyncPhoneCodec(
                    simCountryForSub = { null },
                    defaultSmsSubscriptionId = { -1 },
                )
                val refresher = ParticipantRefresher(
                    context = context,
                    codec = codec,
                    subscriptionInfoForSub = { null },
                )
                SyncConversationOrchestrator(
                    database = db,
                    gateway = gw,
                    simCountryForSub = { null },
                    defaultSmsSubscriptionId = { -1 },
                    participantInitializer = refresher::refreshParticipant,
                )
            },
            isSecondaryUser = { legacy.secondaryUser },
        )
    }

    /** 预置一名拉黑参与者(normalized 与发件人同串;旧 isBlockedDestination 的查询锚)。 */
    private fun seedBlockedSender() {
        val normalized = SyncPhoneCodec(
            simCountryForSub = { null },
            defaultSmsSubscriptionId = { -1 },
        ).canonicalBySimLocale("15557654321", 2)
        db.openHelper.writableDatabase.execSQL(
            "INSERT INTO participants (sub_id, sim_slot_id, normalized_destination," +
                " send_destination, blocked) VALUES (-2, -1, '$normalized', '15557654321', 1)",
        )
    }

    @After
    fun tearDown() {
        SyncAccess.testOverride = null
        ConversationUiReadAccess.testOverride = null
        ConversationSelfIdNotifierAccess.testOverride = null
        db.close()
    }

    /** SmsReceiver.deliverSmsMessages 的组包形状(SmsReceiver.java:119-132)。 */
    private fun deliverStyleValues(subId: Int): ContentValues = ContentValues().apply {
        put(Sms.ADDRESS, "15557654321")
        put(Sms.BODY, "hello")
        put(Sms.DATE_SENT, 1_000L)
        put(Sms.PROTOCOL, 0)
        put(Sms.REPLY_PATH_PRESENT, 0)
        put(Sms.SERVICE_CENTER, "+15550001111")
        put(Sms.ERROR_CODE, 0)
        put(Sms.Inbox.DATE, 2_000L)
        put(Sms.Inbox.READ, 0)
        put(Sms.Inbox.SEEN, 0)
        put(Sms.SUBSCRIPTION_ID, subId)
    }

    /** 查单行 helper(行级断言面)。 */
    private fun queryRow(sql: String): android.database.Cursor =
        db.openHelper.writableDatabase.query(sql).apply { moveToNext() }

    private fun countRows(sql: String): Int = queryRow(sql).let { it.getInt(0).also { _ -> it.close() } }

    @Test
    fun subIdAndAddressFallbacksMirrorLegacy() {
        val values = deliverStyleValues(7)
        values.remove(Sms.SUBSCRIPTION_ID)
        values.remove(Sms.ADDRESS)

        val result = useCase.receive(values)

        assertEquals(-1, result.subId) // 旧 DEFAULT_SELF_SUB_ID(ReceiveSmsMessageAction.java:68-69)
        // 空地址回退为 unknown-sender 哨兵并回写 values(旧 :72-77;哨兵与 legacy 同字面量)
        assertEquals(SyncParticipant.UNKNOWN_SENDER_DESTINATION, values.getAsString(Sms.ADDRESS))
        assertEquals(SyncParticipant.UNKNOWN_SENDER_DESTINATION, gateway.recorded.single().address)
        assertEquals(2_000L, syncService.insertedTimestamps.single()) // 记 sync 时刻仍走(旧 :82-83)
    }

    @Test
    fun telephonyInsertMapsFullLegacyColumnSet() {
        useCase.receive(deliverStyleValues(2))

        val insert = gateway.recorded.single()
        assertEquals(2, insert.subId)
        assertEquals("15557654321", insert.address)
        assertEquals("hello", insert.body)
        assertEquals(2_000L, insert.dateMillis)
        assertEquals(1_000L, insert.dateSentMillis) // values 含 DATE_SENT → 写列
        assertEquals(0, insert.protocol)
        assertNull(insert.subject) // values 无 SUBJECT 键 → 不写列
        assertEquals(false, insert.replyPathPresent) // 显式 0 → 写 0
        assertEquals("+15550001111", insert.serviceCenter)
        assertEquals(0, insert.errorCode)
        assertEquals(42L, insert.threadId) // resolve 产出的线程 id 随行落库(W1c 锁定)
        // telephony SEEN 恒 1、READ 用判定值(W1c 惊讶点 3)
        assertTrue(insert.seen)
        assertFalse(insert.read)
    }

    @Test
    fun readSeenFollowsFocusObservableBlocked() {
        legacy.inFocused = true
        useCase.receive(deliverStyleValues(2))
        // focused → read=true → seen=true(旧 :107-110)
        assertTrue(gateway.recorded.single().read)
        queryRow("SELECT read, seen, 1 FROM messages").use { c ->
            assertTrue(c.getInt(0) == 1)
            assertTrue(c.getInt(1) == 1)
        }

        setUp()
        legacy.inObservable = true
        useCase.receive(deliverStyleValues(2))
        // observable → read=false、seen=true
        assertFalse(gateway.recorded.single().read)
        queryRow("SELECT read, seen FROM messages").use { c ->
            assertEquals(0, c.getInt(0))
            assertEquals(1, c.getInt(1))
        }

        setUp()
        seedBlockedSender()
        useCase.receive(deliverStyleValues(2))
        // blocked → seen=true(bugle 行),telephony READ 仍 0
        assertFalse(gateway.recorded.single().read)
        queryRow(
            "SELECT seen, archive_status FROM messages m JOIN conversations c" +
                " ON m.conversation_id = c._id",
        ).use { c ->
            assertEquals(1, c.getInt(0))
            assertEquals(1, c.getInt(1)) // blocked 以 archived 语义传会话(keepArchived 同源)
        }
    }

    @Test
    fun smsServiceCenterOnlyWhenReplyPathPresent() {
        useCase.receive(deliverStyleValues(2))
        queryRow("SELECT sms_service_center FROM conversations").use { c ->
            assertTrue(c.isNull(0)) // REPLY_PATH_PRESENT=0 → 不落 sms_service_center(旧 :135-139)
        }

        setUp()
        val values = deliverStyleValues(2)
        values.put(Sms.REPLY_PATH_PRESENT, 1)
        useCase.receive(values)
        queryRow("SELECT sms_service_center FROM conversations").use { c ->
            assertEquals("+15550001111", c.getString(0)) // 旧 :135-139
        }
    }

    @Test
    fun messageRowAndTextPartMirrorCreateReceivedSmsMessage() {
        val result = useCase.receive(deliverStyleValues(2))

        val messageId = result.messageId!!.toLong()
        queryRow(
            "SELECT message_protocol, message_status, seen, read, received_timestamp," +
                " sent_timestamp, sms_message_uri, conversation_id, sender_id, self_id" +
                " FROM messages WHERE _id = $messageId",
        ).use { c ->
            assertEquals(0, c.getInt(0)) // PROTOCOL_SMS(MessageData.java:287)
            assertEquals(MessageState.INCOMING_COMPLETE.toLegacyValue(), c.getInt(1)) // :288
            assertEquals(0, c.getInt(2)) // seen(read=observable=blocked=false)
            assertEquals(0, c.getInt(3)) // read(not focused)
            assertEquals(2_000L, c.getLong(4))
            assertEquals(1_000L, c.getLong(5))
            assertEquals("content://sms/inbox/1", c.getString(6)) // telephony uri 随行
            assertEquals(result.conversationId, c.getString(7))
        }
        // 一条 text part(MessageData.java:292 → createTextMessagePart)
        assertEquals(
            1,
            countRows(
                "SELECT COUNT(*) FROM parts WHERE message_id = $messageId" +
                    " AND content_type = 'text/plain' AND uri IS NULL AND text = 'hello'",
            ),
        )
    }

    @Test
    fun secondaryUserSkipsInsertButStillNotifies() {
        legacy.secondaryUser = true
        val values = deliverStyleValues(2)

        val result = useCase.receive(values)

        assertFalse(result.inserted)
        assertNull(result.messageId)
        assertTrue(gateway.recorded.isEmpty()) // 不插 telephony(旧 :168-173)
        assertEquals(0, countRows("SELECT COUNT(*) FROM messages"))
        assertEquals(listOf("1"), legacy.notified) // 通知仍走(旧 :174-178)
    }

    @Test
    fun notifyRunsAfterInsertForPrimaryUser() {
        val result = useCase.receive(deliverStyleValues(2))

        assertTrue(result.inserted)
        assertEquals("1", result.messageId)
        assertEquals(result.conversationId, "1")
        // 顺序:先落库事务、后通知(旧 :140-161 → :174-178)
        assertEquals(1, countRows("SELECT COUNT(*) FROM messages"))
        assertEquals(listOf("1"), legacy.notified)
        assertTrue(legacy.notifiedAfterInsert)
    }

    // ---- u9 门禁(票面 §3.2;垃圾箱读源/通知排除的写侧半边)---------------------

    @Test
    fun spamVerdictInterceptsMetadataNotifyAndToast() {
        analyzer.nextResult = MessageAnalysis(SpamVerdict.SPAM, 1f, SpamSource.RULES, null)

        val result = useCase.receive(deliverStyleValues(2))

        assertEquals(SpamVerdict.SPAM, result.spamVerdict)
        // 接收门禁:通知不调、toast 不跳(票面 §0 硬约束 1 / §3.2 第 2/3 条)。
        assertTrue(legacy.notified.isEmpty())
        assertTrue(legacy.toasted.isEmpty())
        // 消息+分析行照落(拦截不丢消息);intercepted=1(门禁语义锚)。
        assertEquals(1, countRows("SELECT COUNT(*) FROM messages"))
        assertEquals(1, countRows("SELECT COUNT(*) FROM message_analysis"))
        val analysisRow = queryRow(
            "SELECT spam_verdict, intercepted, verification_code FROM message_analysis",
        )
        assertEquals("SPAM", analysisRow.getString(0))
        assertEquals(1, analysisRow.getInt(1))
        // 元数据不推进:会话 sort_timestamp 保持 0(垃圾首条会话天然不可见,
        // 票面 §3.2 第 1 条)。
        assertEquals(0L, queryRow("SELECT sort_timestamp FROM conversations").getLong(0))
        // telephony 照插(系统底账不变,票面 §3.2 第 5 条)。
        assertEquals(1, gateway.recorded.size)
        // 行面 read=0/seen=1(垃圾箱未读标记面,票面 §3.2 第 4 条)。
        assertEquals(0, queryRow("SELECT read FROM messages").getInt(0))
        assertEquals(1, queryRow("SELECT seen FROM messages").getInt(0))
    }

    @Test
    fun spamFilterOffRecordsVerdictButDoesNotIntercept() {
        spamFilterOn = false
        analyzer.nextResult = MessageAnalysis(SpamVerdict.SPAM, 1f, SpamSource.RULES, null)

        useCase.receive(deliverStyleValues(2))

        // 开关关 = 零拦截痕迹(票面 §3.2):通知照走、元数据照推进。
        assertEquals(listOf("1"), legacy.notified)
        assertTrue(queryRow("SELECT sort_timestamp FROM conversations").getLong(0) > 0L)
        // 分析行照落(判定保观测;开关只门禁拦截,验证码提取不受连坐)——
        // verdict=SPAM 但 intercepted=0(排除谓词锚,不进垃圾箱/不排除)。
        assertEquals("SPAM", queryRow("SELECT spam_verdict FROM message_analysis").getString(0))
        assertEquals(0, queryRow("SELECT intercepted FROM message_analysis").getInt(0))
    }

    // ---- T5(u15):异步打标腿(通知落定后 fire-and-forget 写 tags)----------------

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun asyncTagging_writesTagsAfterReceive() {
        val values = deliverStyleValues(2).apply { put(Sms.BODY, "当天放款无抵押贷款") }

        useCase.receive(values)
        tagDispatcher.scheduler.advanceUntilIdle()

        // Room 写在自身执行器上(测试时钟推不完它):短轮询等落库(上限 5s)。
        val deadline = System.currentTimeMillis() + 5_000
        var tags: String? = null
        while (tags == null && System.currentTimeMillis() < deadline) {
            tags = queryRow("SELECT tags FROM message_analysis").getString(0)
            if (tags == null) Thread.sleep(20)
        }
        assertEquals("[\"AD_LOAN\"]", tags)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun asyncTagging_noHit_leavesTagsNull() {
        useCase.receive(deliverStyleValues(2))
        tagDispatcher.scheduler.advanceUntilIdle()

        assertNull(queryRow("SELECT tags FROM message_analysis").getString(0))
    }

    @Test
    fun cleanAnalysisWithCodeRecordsRowAndNotifies() {
        analyzer.nextResult = MessageAnalysis(SpamVerdict.CLEAN, 0f, SpamSource.NONE, "135790")

        useCase.receive(deliverStyleValues(2))

        assertEquals(listOf("1"), legacy.notified)
        assertEquals(
            "135790",
            queryRow("SELECT verification_code FROM message_analysis").getString(0),
        )
        assertEquals(0, queryRow("SELECT intercepted FROM message_analysis").getInt(0))
    }

    @Test
    fun unknownVerdictBehavesLikeClean() {
        analyzer.nextResult = MessageAnalysis.unknown()

        useCase.receive(deliverStyleValues(2))

        // UNKNOWN = 分析不可用 → 照常落库/照常通知(失败策略,票面 §3.1)。
        assertEquals(listOf("1"), legacy.notified)
        assertEquals(1, countRows("SELECT COUNT(*) FROM message_analysis"))
        assertEquals("UNKNOWN", queryRow("SELECT spam_verdict FROM message_analysis").getString(0))
    }

    @Test
    fun secondaryUserSpamAlsoSkipsNotification() {
        legacy.secondaryUser = true
        analyzer.nextResult = MessageAnalysis(SpamVerdict.SPAM, 1f, SpamSource.RULES, null)

        useCase.receive(deliverStyleValues(2))

        // 门禁对主/secondary 分支统一(secondary 无落库,通知腿同被拦)。
        assertTrue(legacy.notified.isEmpty())
        assertEquals(0, countRows("SELECT COUNT(*) FROM message_analysis"))
    }

    // ---- u10 发件人白/黑名单门禁(白压 SPAM / 黑压 CLEAN / 白优先于黑)----------

    @Test
    fun senderAllowlistForcesCleanEvenWhenVerdictIsSpam() {
        interceptRules.allowed.add("15557654321")
        analyzer.nextResult = MessageAnalysis(SpamVerdict.SPAM, 1f, SpamSource.RULES, null)

        val result = useCase.receive(deliverStyleValues(2))

        // 白名单压过 SPAM verdict:不拦截(通知照走、元数据照推进、intercepted=0)。
        assertEquals(SpamVerdict.SPAM, result.spamVerdict)
        assertEquals(listOf("1"), legacy.notified)
        assertTrue(queryRow("SELECT sort_timestamp FROM conversations").getLong(0) > 0L)
        assertEquals(0, queryRow("SELECT intercepted FROM message_analysis").getInt(0))
    }

    @Test
    fun senderDenylistForcesInterceptEvenWhenVerdictIsClean() {
        interceptRules.denied.add("15557654321")

        val result = useCase.receive(deliverStyleValues(2))

        // 黑名单压过 CLEAN verdict(且高于 per-sub 开关):通知不调、intercepted=1。
        assertTrue(legacy.notified.isEmpty())
        assertEquals(1, queryRow("SELECT intercepted FROM message_analysis").getInt(0))
    }

    @Test
    fun senderAllowlistWinsOverDenylist() {
        interceptRules.allowed.add("15557654321")
        interceptRules.denied.add("15557654321")
        analyzer.nextResult = MessageAnalysis(SpamVerdict.SPAM, 1f, SpamSource.RULES, null)

        useCase.receive(deliverStyleValues(2))

        // 白优先于黑(用户最近意志;缓存实现同守护)。
        assertEquals(listOf("1"), legacy.notified)
        assertEquals(0, queryRow("SELECT intercepted FROM message_analysis").getInt(0))
    }

    private class FakeUiReads(val legacy: FakeLegacyOperations) : ConversationUiReadAccess.ConversationUiReads {
        override fun isFocusedConversation(conversationId: String): Boolean = legacy.inFocused
        override fun isNewMessageObservable(conversationId: String): Boolean = legacy.inObservable
    }

    private class FakeSelfIdNotifier(val legacy: FakeLegacyOperations) : ConversationSelfIdNotifierAccess.ConversationSelfIdNotifier {
        override fun broadcastConversationSelfIdChange(conversationId: String, selfId: String?) {
            legacy.broadcasts.add(conversationId to selfId)
        }
    }

    /** 记录型 SyncService 替身(只暴露用例触达的 onNewMessageInserted)。 */
    private class RecordingSyncService : SyncService {
        val insertedTimestamps = mutableListOf<Long>()
        override fun startSyncBatch(upperBoundTimestamp: Long) = Unit
        override fun onNewMessageInserted(timestamp: Long) {
            insertedTimestamps.add(timestamp)
        }
        override fun isBatchDirty(lowerBoundTimestamp: Long): Boolean = false
        override suspend fun shouldSync(full: Boolean, startTimestamp: Long): Boolean = false
        override fun complete() = Unit
        override fun isSyncing(): Boolean = false
        override fun isSyncing(upperBoundTimestamp: Long): Boolean = false
        override suspend fun delayUntilFullSync(startTimestamp: Long): Long = 0L
        override suspend fun hasFirstSyncCompleted(): Boolean = true
        override suspend fun resetLastSyncTimestamps() = Unit
        override fun observeInitialSyncPending(): kotlinx.coroutines.flow.Flow<Boolean> =
            kotlinx.coroutines.flow.flowOf(false)
        override suspend fun sync(full: Boolean, startTimestamp: Long) =
            dev.bipinnatus.messaging.core.domain.SyncResult(started = false)
    }

    private class FakeGateway : TelephonySmsGateway {
        val recorded = mutableListOf<TelephonySmsGateway.IncomingSms>()

        override suspend fun insertInbox(message: TelephonySmsGateway.IncomingSms): String? {
            recorded.add(message)
            return "content://sms/inbox/1"
        }

        override suspend fun insertSentMessage(message: TelephonySmsGateway.SentSmsInsert): String? =
            throw UnsupportedOperationException()

        override suspend fun updateSmsSendingStatus(
            smsMessageUri: String,
            state: dev.bipinnatus.messaging.core.domain.MessageState,
            dateSentMillis: Long,
        ): Boolean = throw UnsupportedOperationException()

        override suspend fun updateSmsDeliveryStatus(
            smsMessageUri: String?,
            telephonyStatus: Int,
            dateSentMillis: Long,
        ): Unit = throw UnsupportedOperationException()

        override suspend fun markThreadRead(
            threadId: Long,
            beforeTimestampMillis: Long,
        ): Int = throw UnsupportedOperationException()

        override suspend fun deleteTelephonyThread(
            threadId: Long,
            cutoffTimestampMillis: Long,
        ): Int = throw UnsupportedOperationException()

        override suspend fun querySmsInWindow(
            fromMillis: Long,
            toMillis: Long,
        ): List<TelephonySmsGateway.TelephonySmsRecord> = throw UnsupportedOperationException()

        override suspend fun countSmsInWindow(fromMillis: Long, toMillis: Long): Int =
            throw UnsupportedOperationException()

        // ---- C2 MMS 读面(接收用例测试不触达)----
        override suspend fun queryMmsInWindow(
            fromMillis: Long,
            toMillis: Long,
        ): List<TelephonySmsGateway.MmsRecord> = throw UnsupportedOperationException()

        override suspend fun countMmsInWindow(fromMillis: Long, toMillis: Long): Int =
            throw UnsupportedOperationException()

        override suspend fun queryMmsParts(
            messageIds: List<Long>,
        ): List<TelephonySmsGateway.MmsPartRecord> = throw UnsupportedOperationException()

        override suspend fun queryMmsSenderAddress(mmsId: Long): String? =
            throw UnsupportedOperationException()

        override suspend fun getRecipientsByThread(threadId: Long): List<String> =
            throw UnsupportedOperationException()

        override suspend fun getOrCreateThreadId(recipient: String): Long = 42L

        // S9/T3.1 多收件人形态(fake 面不产群发线程语义)。
        override suspend fun getOrCreateThreadId(recipients: List<String>): Long = -1L

        // S9/T3.2 telephony 删行(fake 面无行可删)。
        override suspend fun deleteTelephonyMessage(uri: String): Int = 0
    }

    private class FakeLegacyOperations : LegacySmsReceiveOperations {
        var secondaryUser = false
        var inFocused = false
        var inObservable = false
        val broadcasts = mutableListOf<Pair<String, String?>>()
        val notified = mutableListOf<String>()
        var notifiedAfterInsert = false

        /** u9:toast 记录面(拦截行跳过播报的断言锚)。 */
        val toasted = mutableListOf<String>()

        override fun notifyReceiveHandled(conversationId: String) {
            notifiedAfterInsert = notified.isEmpty()
            notified.add(conversationId)
        }

        override fun toastMessageReceived(
            conversationId: String,
            senderDisplayName: String?,
            messageText: String,
        ) {
            toasted.add(conversationId)
        }
    }

    /**
     * u9:可编程分析器替身(默认 CLEAN 零码;用例经 nextResult 预设判定)。
     * analyzed 记录喂入正文(「分析照跑」的零痕迹断言锚)。
     */
    private class FakeAnalyzer : SmsContentAnalyzer {
        var nextResult: MessageAnalysis? = null
        val analyzed = mutableListOf<String>()

        override suspend fun analyze(sender: String, body: String, subId: Int): MessageAnalysis {
            analyzed.add(body)
            return nextResult ?: MessageAnalysis(SpamVerdict.CLEAN, 0f, SpamSource.NONE, null)
        }
    }

    /**
     * u10:发件人规则替身(空表 = NEUTRAL;用例经 allowed/denied 集预置白/黑)。
     */
    private class FakeInterceptRules : InterceptRulesSource {
        val allowed = mutableSetOf<String>()
        val denied = mutableSetOf<String>()

        override fun codeRules(): List<dev.bipinnatus.messaging.core.domain.CustomCodeRule> =
            emptyList()

        override fun spamRules(): List<dev.bipinnatus.messaging.core.domain.CustomSpamRule> =
            emptyList()

        override fun senderVerdict(
            destination: String,
        ): dev.bipinnatus.messaging.core.domain.SenderVerdict = when {
            destination in allowed -> dev.bipinnatus.messaging.core.domain.SenderVerdict.ALLOW
            destination in denied -> dev.bipinnatus.messaging.core.domain.SenderVerdict.DENY
            else -> dev.bipinnatus.messaging.core.domain.SenderVerdict.NEUTRAL
        }
    }
}
