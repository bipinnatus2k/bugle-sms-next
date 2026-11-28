package dev.bipinnatus.messaging.feature.conversation

import androidx.paging.PagingData
import androidx.paging.testing.asSnapshot
import app.cash.turbine.test
import dev.bipinnatus.messaging.core.domain.ArchiveMode
import dev.bipinnatus.messaging.core.domain.Conversation
import dev.bipinnatus.messaging.core.domain.ConversationDeletion
import dev.bipinnatus.messaging.core.domain.ConversationListItem
import dev.bipinnatus.messaging.core.domain.ConversationRepository
import dev.bipinnatus.messaging.core.domain.Draft
import dev.bipinnatus.messaging.core.domain.Message
import dev.bipinnatus.messaging.core.domain.MessageRepository
import dev.bipinnatus.messaging.core.domain.OutgoingMessage
import dev.bipinnatus.messaging.core.domain.SelfSubscription
import dev.bipinnatus.messaging.core.domain.SpamMessage
import dev.bipinnatus.messaging.core.domain.SpamboxRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * U2 会话页 VM 测试(fake 仓库;委托断言只看参数,事务语义由委托缝的 legacy 锚点保证)。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ConversationViewModelTest {

    private class FakeConversationRepository : ConversationRepository {
        val drafts = MutableSharedFlow<Draft?>(
            replay = 1,
            onBufferOverflow = kotlinx.coroutines.channels.BufferOverflow.DROP_OLDEST,
        )
        val readCalls = mutableListOf<String>()
        val focused = mutableListOf<String>()
        val archived = mutableListOf<Pair<String, Boolean>>()
        val deleted = mutableListOf<ConversationDeletion>()

        override fun observeDraft(conversationId: String) = drafts
        val titleFlow = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)
        val selfSubsFlow = kotlinx.coroutines.flow.MutableStateFlow<
            List<dev.bipinnatus.messaging.core.domain.SelfSubscription>,
            >(emptyList())
        val messagesFlow = kotlinx.coroutines.flow.MutableStateFlow<List<Message>>(emptyList())
        override fun observeConversationTitle(conversationId: String): Flow<String?> = titleFlow
        override fun observeActiveSelfSubscriptions():
            Flow<List<dev.bipinnatus.messaging.core.domain.SelfSubscription>> = selfSubsFlow
        override suspend fun markConversationRead(conversationId: String) {
            readCalls += conversationId
        }

        // S13② 接口新成员(本 fake 不触达)。
        override suspend fun markAllMessagesSeen() = Unit
        override suspend fun markConversationMessagesSeen(conversationId: String) = Unit
        override suspend fun setConversationFocus(conversationId: String) {
            focused += conversationId
        }
        override suspend fun unsetConversationFocus() = Unit
        override suspend fun archiveConversation(conversationId: String) {
            archived += conversationId to true
        }
        override suspend fun unarchiveConversation(conversationId: String) {
            archived += conversationId to false
        }
        override suspend fun deleteConversations(conversations: List<ConversationDeletion>) {
            deleted += conversations
        }
        override suspend fun getOrCreateConversation(recipients: List<String>): String = "conv-created"
        override fun observeConversations(
            archiveMode: ArchiveMode,
        ): kotlinx.coroutines.flow.Flow<List<Conversation>> = flowOf(
            emptyList(),
        )

        // S10/T10.1 补接口新成员(分页读面;非分页测试 fake 发空 PagingData)。
        override fun observeConversationListItemsPaged(
            archiveMode: dev.bipinnatus.messaging.core.domain.ArchiveMode,
        ): kotlinx.coroutines.flow.Flow<PagingData<dev.bipinnatus.messaging.core.domain.ConversationListItem>> =
            kotlinx.coroutines.flow.flowOf(PagingData.empty())

        // S10/T10.2 补接口新成员(消息流分页读面;与 messagesFlow 同源,本测试要真行)。
        // U7-b:序事实读改可配置(跳位换算的 fake 数据面)。
        var streamTrace: List<dev.bipinnatus.messaging.core.domain.MessageStreamOrder> = emptyList()
        override suspend fun readMessageStreamOrder(
            conversationId: String,
        ): List<dev.bipinnatus.messaging.core.domain.MessageStreamOrder> = streamTrace

        override fun observeMessagesPaged(
            conversationId: String,
        ): kotlinx.coroutines.flow.Flow<androidx.paging.PagingData<dev.bipinnatus.messaging.core.domain.Message>> =
            staticPagedFlow(messagesFlow.value)

        override fun observeMessages(conversationId: String): kotlinx.coroutines.flow.Flow<List<Message>> = messagesFlow
        override fun observeConversationListItems(
            archiveMode: ArchiveMode,
        ): kotlinx.coroutines.flow.Flow<List<ConversationListItem>> = flowOf(
            emptyList(),
        )

        // S7a P3/P4 补接口新成员(不参与本测试)。
        val participantsFlow = kotlinx.coroutines.flow.MutableStateFlow<
            List<dev.bipinnatus.messaging.core.domain.Participant>,
            >(emptyList())
        override fun observeConversationParticipants(conversationId: String):
            kotlinx.coroutines.flow.Flow<List<dev.bipinnatus.messaging.core.domain.Participant>> = participantsFlow

        // S7a.5 P-C 补接口新成员。
        val selfParticipantsFlow = kotlinx.coroutines.flow.MutableStateFlow<
            List<dev.bipinnatus.messaging.core.domain.Participant>,
            >(emptyList())
        override fun observeConversationSelfParticipants(conversationId: String):
            kotlinx.coroutines.flow.Flow<List<dev.bipinnatus.messaging.core.domain.Participant>> = selfParticipantsFlow
        override fun observeBlockedParticipants():
            kotlinx.coroutines.flow.Flow<List<dev.bipinnatus.messaging.core.domain.Participant>> = flowOf(emptyList())

        // S7a.5 P-A:options 从常量改可变流(归档态/删除 cutoff 数据面)。
        val optionsFlow = kotlinx.coroutines.flow.MutableStateFlow<
            dev.bipinnatus.messaging.core.domain.ConversationOptions?,
            >(null)
        override fun observeConversationOptions(conversationId: String):
            kotlinx.coroutines.flow.Flow<dev.bipinnatus.messaging.core.domain.ConversationOptions?> = optionsFlow
        override suspend fun setDestinationBlocked(
            destination: String,
            blocked: Boolean,
            conversationId: String?,
        ) = Unit
    }

    private class FakeMessageRepository : MessageRepository, SpamboxRepository {
        val sent = mutableListOf<OutgoingMessage>()
        val savedDrafts = mutableListOf<Pair<String, String>>()
        val deletedMessages = mutableListOf<String>()
        val resentMessages = mutableListOf<String>()
        val redownloadedMms = mutableListOf<String>()
        override suspend fun sendMessage(message: OutgoingMessage) {
            sent += message
        }

        // S9/T3.4 接口新成员(本测试不触达)。
        override suspend fun sendMessageToRecipients(
            recipientsJoined: String,
            body: String,
            subject: String?,
            subId: Int,
        ) = Unit
        override suspend fun saveDraft(conversationId: String, text: String) {
            savedDrafts += conversationId to text
        }

        // S7a.5 P-B 补接口新成员。
        override suspend fun deleteMessage(messageId: String) {
            deletedMessages += messageId
        }
        override suspend fun resendMessage(messageId: String) {
            resentMessages += messageId
        }
        override suspend fun redownloadMms(messageId: String) {
            redownloadedMms += messageId
        }

        // u10 SpamboxRepository(记录面;本测试不触达标垃圾)。
        val markedSpam = mutableListOf<Pair<String, Boolean>>()
        override fun observeSpamMessages(): Flow<List<SpamMessage>> = flowOf(emptyList())
        override suspend fun markNotSpam(messageId: String, allowSender: Boolean) = Unit
        override suspend fun markAsSpam(messageId: String, blockSender: Boolean) {
            markedSpam += messageId to blockSender
        }
        override suspend fun deleteSpamMessage(messageId: String) = Unit
    }

    private val convRepo = FakeConversationRepository()
    private val msgRepo = FakeMessageRepository()
    private val dispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    /** S11/T11.3 默认应用门替身(可变,验发送面可用性的现查跟随)。 */
    private val gate = dev.bipinnatus.messaging.core.domain.DefaultSmsAppGate { defaultApp }
    private var defaultApp = true

    private fun viewModel(
        conversationId: String = "conv-1",
        focusMessageId: String? = null,
        initialSeed: ConversationDraftSeed? = null,
    ) =
        ConversationViewModel(
            conversationRepository = convRepo,
            messageRepository = msgRepo,
            spamboxRepository = msgRepo,
            conversationId = conversationId,
            focusMessageId = focusMessageId,
            defaultSmsAppGate = gate,
            initialSeed = initialSeed,
        )

    @Test
    fun send_sendsBodyToConversation_andClearsDraftText() = runTest(dispatcher) {
        val vm = viewModel()
        vm.onDraftTextChange("hello")
        vm.send()
        runCurrent()
        assertEquals(listOf("hello"), msgRepo.sent.map { it.body })
        assertEquals("conv-1", msgRepo.sent.single().conversationId)
        assertEquals("", vm.draftText.value)
    }

    @Test
    fun send_blankText_isIgnored() = runTest(dispatcher) {
        val vm = viewModel()
        vm.onDraftTextChange("   ")
        vm.send()
        runCurrent()
        assertTrue(msgRepo.sent.isEmpty())
    }

    @Test
    fun draftFlow_fillsText_untilUserEdits() = runTest(dispatcher) {
        val vm = viewModel()
        vm.draftText.test {
            assertEquals("", awaitItem())
            convRepo.drafts.emit(Draft(conversationId = "conv-1", messageId = null, text = "saved"))
            assertEquals("saved", awaitItem())
            vm.onDraftTextChange("typed")
            assertEquals("typed", awaitItem())
            convRepo.drafts.emit(Draft(conversationId = "conv-1", messageId = null, text = "stale"))
            advanceUntilIdle()
            // 用户已编辑,DB 流不再覆盖输入。
            assertEquals("typed", vm.draftText.value)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun persistDraft_writesCurrentText() = runTest(dispatcher) {
        val vm = viewModel()
        vm.onDraftTextChange("bye")
        vm.persistDraft()
        runCurrent()
        assertEquals(listOf("conv-1" to "bye"), msgRepo.savedDrafts)
    }

    @Test
    fun markRead_notInInit_resumeMarksOnce_thenExplicitAddsSecond() = runTest(dispatcher) {
        // 2026-10-27 排查修订:init 不再发已读(进场双写会打断分页首载);首个
        // ON_RESUME(onResumedUi)承担进入已读,显式 markRead 再标一次。
        val vm = viewModel()
        runCurrent()
        assertEquals("after init", emptyList<String>(), convRepo.readCalls)
        vm.onResumedUi()
        runCurrent()
        assertEquals(listOf("conv-1"), convRepo.readCalls)
        vm.markRead()
        runCurrent()
        assertEquals(listOf("conv-1", "conv-1"), convRepo.readCalls)
    }

    @Test
    fun pagedRows_preserveRepositoryDescOrder_noDoubleReversal() = runTest(dispatcher) {
        // B1 修复回归锁的分页版(S10/T10.2):VM 不得翻转(reverseLayout 列表需要
        // index 0 = 最新);同日消息(1970-01-01 同日)不插日期分隔。
        val newest = Message(
            id = "30", conversationId = "conv-1", senderParticipantId = null, selfId = null,
            state = dev.bipinnatus.messaging.core.domain.MessageState.INCOMING_COMPLETE,
            protocol = dev.bipinnatus.messaging.core.domain.Protocol.SMS,
            text = "new", sentTimestamp = 300, receivedTimestamp = 300,
        )
        val oldest = Message(
            id = "10", conversationId = "conv-1", senderParticipantId = null, selfId = null,
            state = dev.bipinnatus.messaging.core.domain.MessageState.INCOMING_COMPLETE,
            protocol = dev.bipinnatus.messaging.core.domain.Protocol.SMS,
            text = "old", sentTimestamp = 100, receivedTimestamp = 100,
        )
        convRepo.messagesFlow.value = listOf(newest, oldest)
        val vm = viewModel()
        val snapshot = vm.pagedRows.asSnapshot()
        assertEquals(
            "上游当前值保持 DESC,不再翻转",
            listOf(newest, oldest),
            snapshot.filterIsInstance<ConversationRow.MessageRow>().map { it.message },
        )
        // 同日消息不插中间分隔;流尾仍对最旧一组补头部分隔(after=null 锚 before,
        // 与 deriveConversationRows 的 sameDayMessages 用例同语义)。
        assertEquals(listOf("30", "10", "sep-10"), snapshot.map { it.key })
    }

    @Test
    fun sendAllowed_followsDefaultSmsAppGate_refreshedOnResume() = runTest(dispatcher) {
        // S11/T11.3:发送面可用性 = 默认应用现查(init + onResumedUi 刷新)。
        val vm = viewModel()
        runCurrent()
        assertTrue("默认 = 可发", vm.sendAllowed.value)
        defaultApp = false
        vm.onResumedUi()
        runCurrent()
        assertTrue("非默认 = 禁发", !vm.sendAllowed.value)
    }

    @Test
    fun pagedRows_insertsDateSeparators_onDayBoundaries() = runTest(dispatcher) {
        // S10/T10.2:分页路径经 insertSeparators 派生,判定与 deriveConversationRows
        // 共用 dateSeparatorBetween。36h 间距保证任意时区跨日;流首不插,流尾对最旧
        // 一组补头部分隔(after=null 锚 before)。
        val newer = Message(
            id = "30", conversationId = "conv-1", senderParticipantId = null, selfId = null,
            state = dev.bipinnatus.messaging.core.domain.MessageState.INCOMING_COMPLETE,
            protocol = dev.bipinnatus.messaging.core.domain.Protocol.SMS,
            text = "new", sentTimestamp = 1_700_000_000_000, receivedTimestamp = 1_700_000_000_000,
        )
        val older = Message(
            id = "10", conversationId = "conv-1", senderParticipantId = null, selfId = null,
            state = dev.bipinnatus.messaging.core.domain.MessageState.INCOMING_COMPLETE,
            protocol = dev.bipinnatus.messaging.core.domain.Protocol.SMS,
            text = "old", sentTimestamp = 1_699_870_400_000, receivedTimestamp = 1_699_870_400_000,
        )
        convRepo.messagesFlow.value = listOf(newer, older)
        val vm = viewModel()
        val snapshot = vm.pagedRows.asSnapshot()
        assertEquals(
            listOf("30", "sep-30", "10", "sep-10"),
            snapshot.map { it.key },
        )
    }

    @Test
    fun selfSubscriptions_followRepositoryFlow() = runTest(dispatcher) {
        val vm = viewModel()
        vm.selfSubscriptions.test {
            assertEquals(
                emptyList<dev.bipinnatus.messaging.core.domain.SelfSubscription>(),
                awaitItem(),
            )
            convRepo.selfSubsFlow.value = listOf(
                dev.bipinnatus.messaging.core.domain.SelfSubscription(1, "卡一"),
                dev.bipinnatus.messaging.core.domain.SelfSubscription(2, null),
            )
            assertEquals(2, awaitItem().size)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun init_setsConversationFocus() = runTest(dispatcher) {
        viewModel()
        runCurrent()
        assertTrue("focused=" + convRepo.focused + " read=" + convRepo.readCalls, convRepo.focused.contains("conv-1"))
    }

    @Test
    fun title_fallsBackToConversationId_thenFollowsRepository() = runTest(dispatcher) {
        val vm = viewModel()
        assertEquals("初始未加载回退裸 id", "conv-1", vm.title.value)
        vm.title.test {
            assertEquals("conv-1", awaitItem())
            convRepo.titleFlow.value = "Alice, Bob"
            assertEquals("Alice, Bob", awaitItem())
            convRepo.titleFlow.value = null
            assertEquals("清空后仍回退", "conv-1", awaitItem())
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun send_withoutSelection_usesSystemDefaultSubId() = runTest(dispatcher) {
        val vm = viewModel()
        vm.onDraftTextChange("hi")
        vm.send()
        runCurrent()
        assertEquals(-1, msgRepo.sent.single().subId)
    }

    @Test
    fun send_withSelectedSub_passesSelectedSubId() = runTest(dispatcher) {
        val vm = viewModel()
        vm.selectSubId(5)
        vm.onDraftTextChange("hi")
        vm.send()
        runCurrent()
        assertEquals(5, msgRepo.sent.single().subId)
    }

    @Test
    fun selectSubId_togglingBackToNull_restoresAuto() = runTest(dispatcher) {
        val vm = viewModel()
        vm.selectSubId(2)
        vm.selectSubId(null)
        vm.onDraftTextChange("hi")
        vm.send()
        runCurrent()
        assertEquals(-1, msgRepo.sent.single().subId)
    }

    // ------------------------------------------------------------------ S7a.5 P-A

    @Test
    fun options_followRepositoryFlow_forArchiveToggleAndCutoff() = runTest(dispatcher) {
        val vm = viewModel()
        vm.options.test {
            assertEquals("初始未装载", null, awaitItem())
            convRepo.optionsFlow.value = dev.bipinnatus.messaging.core.domain.ConversationOptions(
                conversationId = "conv-1",
                archived = true,
                sortTimestamp = 1234L,
            )
            assertEquals(true, awaitItem()?.archived)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun otherParticipant_singleOrNull_groupChatsExposeNull() = runTest(dispatcher) {
        val vm = viewModel()
        vm.otherParticipant.test {
            assertEquals(null, awaitItem())
            convRepo.participantsFlow.value = listOf(participant("1"))
            assertEquals("1", awaitItem()?.id)
            convRepo.participantsFlow.value = listOf(participant("1"), participant("2"))
            assertEquals("群聊无一对一对方", null, awaitItem())
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun archive_unarchive_delegateToRepository() = runTest(dispatcher) {
        val vm = viewModel()
        vm.archiveConversation()
        runCurrent()
        assertEquals(listOf("conv-1" to true), convRepo.archived)
        vm.unarchiveConversation()
        runCurrent()
        assertEquals(listOf("conv-1" to true, "conv-1" to false), convRepo.archived)
    }

    @Test
    fun deleteConversation_usesOptionsSortTimestampAsCutoff() = runTest(dispatcher) {
        val vm = viewModel()
        // options 是 WhileSubscribed stateIn:先挂收集者(生产侧由屏幕 collect 承担)。
        backgroundScope.launch { vm.options.collect {} }
        runCurrent()
        convRepo.optionsFlow.value = dev.bipinnatus.messaging.core.domain.ConversationOptions(
            conversationId = "conv-1",
            archived = false,
            sortTimestamp = 42L,
        )
        runCurrent()
        vm.deleteConversation()
        runCurrent()
        assertEquals(
            listOf(dev.bipinnatus.messaging.core.domain.ConversationDeletion("conv-1", 42L)),
            convRepo.deleted,
        )
    }

    @Test
    fun deleteConversation_withoutOptionsRow_fallsBackToCurrentTime() = runTest(dispatcher) {
        val vm = viewModel()
        val before = System.currentTimeMillis()
        vm.deleteConversation()
        runCurrent()
        val deletion = convRepo.deleted.single()
        assertEquals("conv-1", deletion.conversationId)
        assertTrue("cutoff 应回退为当前时刻", deletion.cutoffTimestampMillis in before..System.currentTimeMillis())
    }

    private fun participant(id: String) = dev.bipinnatus.messaging.core.domain.Participant(
        id = id,
        normalizedDestination = "+1555000$id",
        subscriptionId = -1,
    )

    // ------------------------------------------------------------------ S7a.5 P-B

    @Test
    fun deleteMessage_resend_redownload_delegateWithMessageId() = runTest(dispatcher) {
        val vm = viewModel()
        vm.deleteMessage("42")
        vm.resendMessage("43")
        vm.redownloadMms("44")
        runCurrent()
        assertEquals(listOf("42"), msgRepo.deletedMessages)
        assertEquals(listOf("43"), msgRepo.resentMessages)
        assertEquals(listOf("44"), msgRepo.redownloadedMms)
    }

    // ------------------------------------------------------------------ u8 转发草稿种子

    /** u8 种子固定样本(文本 + 一条附件;各用例共用)。 */
    private fun seed() = ConversationDraftSeed(
        text = "fwd body",
        attachments = listOf(
            dev.bipinnatus.messaging.core.domain.OutgoingAttachment(
                uri = "content://part/1",
                contentType = "image/jpeg",
            ),
        ),
    )

    @Test
    fun initialSeed_seedsComposer_andBlocksDraftFlowOverwrite() = runTest(dispatcher) {
        val vm = viewModel(initialSeed = seed())
        runCurrent()
        assertEquals("fwd body", vm.draftText.value)
        assertEquals("content://part/1", vm.attachments.value.single().uri)
        // DB 草稿流随后的发射不得覆盖种子(userEdited 门;种子顶替既有草稿语义)。
        convRepo.drafts.emit(Draft(conversationId = "conv-1", messageId = null, text = "stale"))
        advanceUntilIdle()
        assertEquals("fwd body", vm.draftText.value)
    }

    @Test
    fun initialSeed_thenSend_carriesSeedIntoOutgoingMessage() = runTest(dispatcher) {
        val vm = viewModel(initialSeed = seed())
        runCurrent()
        vm.send()
        runCurrent()
        val sent = msgRepo.sent.single()
        assertEquals("fwd body", sent.body)
        assertEquals("content://part/1", sent.attachments.single().uri)
        // 发送后 composer 清空(既有 send 语义不受种子影响)。
        assertEquals("", vm.draftText.value)
    }

    @Test
    fun persistDraft_writesSeededContent() = runTest(dispatcher) {
        val vm = viewModel(initialSeed = seed())
        runCurrent()
        vm.persistDraft()
        runCurrent()
        assertEquals(listOf("conv-1" to "fwd body"), msgRepo.savedDrafts)
    }

    // ------------------------------------------------------------------ U7-b 跳转锚换算

    private fun MessageStreamOrder(id: String, ts: Long) =
        dev.bipinnatus.messaging.core.domain.MessageStreamOrder(id, ts)

    /** 跨日 trace → 锚行位 = 消息行数 + 分隔行数(fake 数据面,U7-b 全链);apply 消费后清空。 */
    @Test
    fun jumpTargetRow_computesRowPositionFromTrace_andConsumesOnce() = runTest(dispatcher) {
        // 新→旧 DESC 两日(trace 与分页流同构序):行序 = [m-newer, sep, m-older, sep(老组头)]。
        // 新旧相距 5 个整日,任何时区都跨日(时区偏移至多 ±14h)。
        val newerTs = System.currentTimeMillis()
        convRepo.streamTrace = listOf(
            MessageStreamOrder("m-newer", newerTs),
            MessageStreamOrder("m-older", newerTs - 5 * 86_400_000L),
        )
        val vm = viewModel(focusMessageId = "m-older")
        advanceUntilIdle()
        assertEquals(2, vm.jumpTargetRow.value)
        vm.jumpApplied()
        assertEquals("一次性消费:apply 后不再回跳", null, vm.jumpTargetRow.value)
    }

    @Test
    fun jumpTargetRow_anchorOutsideStreamStaysNull() = runTest(dispatcher) {
        convRepo.streamTrace = listOf(MessageStreamOrder("m-newer", 1_000L))
        val vm = viewModel(focusMessageId = "m-missing")
        advanceUntilIdle()
        assertEquals(null, vm.jumpTargetRow.value)
    }

    @Test
    fun jumpTargetRow_withoutAnchorStaysNull() = runTest(dispatcher) {
        convRepo.streamTrace = listOf(MessageStreamOrder("m-newer", 1_000L))
        val vm = viewModel()
        advanceUntilIdle()
        assertEquals(null, vm.jumpTargetRow.value)
    }
}
