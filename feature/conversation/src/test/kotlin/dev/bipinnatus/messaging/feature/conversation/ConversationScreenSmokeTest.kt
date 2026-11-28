package dev.bipinnatus.messaging.feature.conversation

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.paging.PagingData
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
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** 冒烟:会话页在 Robolectric + Compose 下可渲染,输入可触发回调(U2)。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ConversationScreenSmokeTest {

    @get:Rule
    val composeRule = createComposeRule()

    // hygiene T2.2:附件面板缝由 :app 注入真面板;本冒烟只验会话屏自身,给空面板
    // (⑤草案 §9 R4 起为 6 参:onConfirm 移除;expansion 下行 + onExpansionChange 上行照旧)。
    private val noMediaPicker: MediaPickerPanelSlot = { _, _, _, _, _, _ -> }

    private class FakeRepos : ConversationRepository, MessageRepository, SpamboxRepository {
        override fun observeConversations(archiveMode: ArchiveMode): Flow<List<Conversation>> =
            flowOf(emptyList())

        // S7a.5 P-B:消息流从常量改可变流(长按菜单测试用)。
        val messagesFlow = kotlinx.coroutines.flow.MutableStateFlow<List<Message>>(emptyList())

        // S10/T10.1 补接口新成员(分页读面;非分页测试 fake 发空 PagingData)。
        override fun observeConversationListItemsPaged(
            archiveMode: dev.bipinnatus.messaging.core.domain.ArchiveMode,
        ): kotlinx.coroutines.flow.Flow<PagingData<dev.bipinnatus.messaging.core.domain.ConversationListItem>> =
            kotlinx.coroutines.flow.flowOf(PagingData.empty())

        // S10/T10.2 补接口新成员(消息流分页读面;与 messagesFlow 同源,本测试要真行)。
        override suspend fun readMessageStreamOrder(
            conversationId: String,
        ): List<dev.bipinnatus.messaging.core.domain.MessageStreamOrder> = emptyList()

        override fun observeMessagesPaged(
            conversationId: String,
        ): kotlinx.coroutines.flow.Flow<androidx.paging.PagingData<dev.bipinnatus.messaging.core.domain.Message>> =
            staticPagedFlow(messagesFlow.value)

        override fun observeMessages(conversationId: String): Flow<List<Message>> = messagesFlow

        override fun observeDraft(conversationId: String): Flow<Draft?> = flowOf(null)
        val titleFlow = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)
        val selfSubIds = kotlinx.coroutines.flow.MutableStateFlow<
            List<dev.bipinnatus.messaging.core.domain.SelfSubscription>,
            >(emptyList())
        override fun observeConversationTitle(conversationId: String): Flow<String?> = titleFlow
        override fun observeActiveSelfSubscriptions():
            Flow<List<dev.bipinnatus.messaging.core.domain.SelfSubscription>> = selfSubIds

        override fun observeConversationListItems(
            archiveMode: ArchiveMode,
        ): Flow<List<ConversationListItem>> = flowOf(emptyList())

        val archivedCalls = mutableListOf<Boolean>()
        override suspend fun archiveConversation(conversationId: String) {
            archivedCalls += true
        }

        override suspend fun unarchiveConversation(conversationId: String) {
            archivedCalls += false
        }

        val deleteCalls = mutableListOf<ConversationDeletion>()
        override suspend fun deleteConversations(conversations: List<ConversationDeletion>) {
            deleteCalls += conversations
        }
        override suspend fun getOrCreateConversation(recipients: List<String>): String = "conv-created"

        override suspend fun markConversationRead(conversationId: String) = Unit

        // S13② 接口新成员(本 fake 不触达)。
        override suspend fun markAllMessagesSeen() = Unit
        override suspend fun markConversationMessagesSeen(conversationId: String) = Unit
        override suspend fun setConversationFocus(conversationId: String) = Unit
        override suspend fun unsetConversationFocus() = Unit

        // S7a P3/P4 补接口新成员(不参与本测试)。
        val participantsFlow = kotlinx.coroutines.flow.MutableStateFlow<
            List<dev.bipinnatus.messaging.core.domain.Participant>,
            >(emptyList())
        override fun observeConversationParticipants(conversationId: String):
            Flow<List<dev.bipinnatus.messaging.core.domain.Participant>> = participantsFlow

        // S7a.5 P-C:会话内 self 参与者流(卡号解析)。
        val selfParticipantsFlow = kotlinx.coroutines.flow.MutableStateFlow<
            List<dev.bipinnatus.messaging.core.domain.Participant>,
            >(emptyList())
        override fun observeConversationSelfParticipants(conversationId: String):
            Flow<List<dev.bipinnatus.messaging.core.domain.Participant>> = selfParticipantsFlow
        override fun observeBlockedParticipants():
            Flow<List<dev.bipinnatus.messaging.core.domain.Participant>> = flowOf(emptyList())

        // S7a.5 P-A:options 可变流。
        val optionsFlow = kotlinx.coroutines.flow.MutableStateFlow<
            dev.bipinnatus.messaging.core.domain.ConversationOptions?,
            >(null)
        override fun observeConversationOptions(conversationId: String):
            Flow<dev.bipinnatus.messaging.core.domain.ConversationOptions?> = optionsFlow
        override suspend fun setDestinationBlocked(
            destination: String,
            blocked: Boolean,
            conversationId: String?,
        ) = Unit

        override suspend fun sendMessage(message: OutgoingMessage) = Unit

        // S9/T3.4 接口新成员(本测试不触达)。
        override suspend fun sendMessageToRecipients(
            recipientsJoined: String,
            body: String,
            subject: String?,
            subId: Int,
        ) = Unit

        override suspend fun saveDraft(conversationId: String, text: String) = Unit

        // S7a.5 P-B 补接口新成员。
        val deletedMessages = mutableListOf<String>()
        val resentMessages = mutableListOf<String>()
        val redownloadedMms = mutableListOf<String>()
        override suspend fun deleteMessage(messageId: String) {
            deletedMessages += messageId
        }
        override suspend fun resendMessage(messageId: String) {
            resentMessages += messageId
        }
        override suspend fun redownloadMms(messageId: String) {
            redownloadedMms += messageId
        }

        // 补接口新成员(u10 SpamboxRepository;记录面供标垃圾断言)。
        val markedSpam = mutableListOf<Pair<String, Boolean>>()
        override fun observeSpamMessages(): Flow<List<SpamMessage>> = flowOf(emptyList())
        override suspend fun markNotSpam(messageId: String, allowSender: Boolean) = Unit
        override suspend fun markAsSpam(messageId: String, blockSender: Boolean) {
            markedSpam += messageId to blockSender
        }
        override suspend fun deleteSpamMessage(messageId: String) {
            deletedMessages += messageId
        }
    }

    @Test
    fun screenRendersComposeBar_andAcceptsInput() {
        composeRule.setContent {
            val viewModel = ConversationViewModel(
                conversationRepository = FakeRepos(),
                messageRepository = FakeRepos(),
                spamboxRepository = FakeRepos(),
                conversationId = "conv-smoke",
            )
            ConversationScreen(
                viewModel = viewModel,
                onBack = {},
                mediaPickerPanel = noMediaPicker,
            )
        }
        // 规格 ⑤ §9.3:三条文案改资源串后,Robolectric 默认 locale(en)取英值;发送键改走
        // tag(它的朗读文案来自 conversation_compose_send,与 message_action_resend 的 Send 撞词面)。
        // 7d02824e(用户裁定):发送键随文本显隐——空输入不组合,输入后出现。
        composeRule.onNodeWithTag("chat_compose_send").assertDoesNotExist()
        composeRule.onNodeWithText("Type a message").assertExists()
        composeRule.onNodeWithTag("chat_compose_input").performTextInput("hi")
        composeRule.onNodeWithTag("chat_compose_send").assertExists()
    }

    @Test
    fun titleShowsRepositoryName_andSimChipsAppearWithTwoSubs() {
        val repos = FakeRepos()
        repos.titleFlow.value = "Alice"
        composeRule.setContent {
            val viewModel = ConversationViewModel(
                conversationRepository = repos,
                messageRepository = repos,
                spamboxRepository = repos,
                conversationId = "conv-smoke",
            )
            ConversationScreen(
                viewModel = viewModel,
                onBack = {},
                mediaPickerPanel = noMediaPicker,
            )
        }
        // 标题接仓库流(裸 id 修复)。
        composeRule.onNodeWithText("Alice").assertExists()
        // 单卡(此处零卡)不出现 SIM 尾部按钮:可见门一字不改(规格 ⑤ D8)。
        composeRule.onNodeWithTag("chat_compose_sim").assertDoesNotExist()
        composeRule.onNodeWithText("SIM 1").assertDoesNotExist()
        // 双卡:胶囊内尾部按钮出现,未锁定 → 显示「自动」;各卡名收在锚定选择器小卡里
        // (⑤草案 §9 R3,原 ⑤ D6/§9.2 的 leading 账号位 + DropdownMenu 覆盖层退役)。
        composeRule.runOnUiThread {
            repos.selfSubIds.value = listOf(
                dev.bipinnatus.messaging.core.domain.SelfSubscription(2, "卡一"),
                dev.bipinnatus.messaging.core.domain.SelfSubscription(5, null),
            )
        }
        composeRule.onNodeWithTag("chat_compose_sim").assertExists()
        composeRule.onNodeWithText("Auto").assertExists()
        composeRule.onNodeWithTag("chat_compose_sim").performClick()
        composeRule.onNodeWithTag("chat_compose_sim_selector").assertExists()
        composeRule.onNodeWithText("卡一").assertExists()
        composeRule.onNodeWithText("SIM 2").assertExists()
    }

    // ------------------------------------------------------------ S7a.5 P-A 顶栏菜单

    private fun setContentWithMenu(
        repos: FakeRepos,
        onBack: () -> Unit = {},
        onDial: (String) -> Unit = {},
        onAddContact: (String) -> Unit = {},
    ) {
        composeRule.setContent {
            val viewModel = ConversationViewModel(
                conversationRepository = repos,
                messageRepository = repos,
                spamboxRepository = repos,
                conversationId = "conv-smoke",
            )
            ConversationScreen(
                viewModel = viewModel,
                onBack = onBack,
                onDial = onDial,
                onAddContact = onAddContact,
                mediaPickerPanel = noMediaPicker,
            )
        }
    }

    @Test
    fun topMenu_showsLegacySet_withoutPeerEntries_whenNoOtherParticipant() {
        val repos = FakeRepos()
        setContentWithMenu(repos)
        composeRule.onNodeWithTag("conversation_top_bar_overflow").performClick()
        // People & options / 归档 / 删除 三项常驻(Robolectric 默认 en,取英值断言)。
        composeRule.onNodeWithText("People & options").assertExists()
        composeRule.onNodeWithText("Archive").assertExists()
        composeRule.onNodeWithText("Delete").assertExists()
        // 一对一数据面缺席:打电话/添加联系人隐藏。
        composeRule.onNodeWithText("Make a call").assertDoesNotExist()
        composeRule.onNodeWithText("Add contact").assertDoesNotExist()
    }

    @Test
    fun topMenu_peerEntriesAppear_forSingleUnresolvedOther() {
        val repos = FakeRepos()
        // Robolectric 默认无 FEATURE_TELEPHONY(旧 isVoiceCapable 门),补上再进组合。
        org.robolectric.Shadows.shadowOf(
            org.robolectric.RuntimeEnvironment.getApplication().packageManager,
        ).setSystemFeature(android.content.pm.PackageManager.FEATURE_TELEPHONY, true)
        repos.participantsFlow.value = listOf(
            dev.bipinnatus.messaging.core.domain.Participant(
                id = "7",
                normalizedDestination = "+15550001",
                sendDestination = "+1 555 0001",
                subscriptionId = -1,
            ),
        )
        setContentWithMenu(
            repos,
            onDial = { dialed = it },
            onAddContact = { addedContact = it },
        )
        composeRule.onNodeWithTag("conversation_top_bar_overflow").performClick()
        composeRule.onNodeWithText("Make a call").assertExists()
        composeRule.onNodeWithText("Add contact").assertExists()
        composeRule.onNodeWithText("Make a call").performClick()
        composeRule.runOnUiThread { assertEquals("+1 555 0001", dialed) }
    }

    @Test
    fun topMenu_archiveDelegates_andClosesScreen_deleteConfirms() {
        val repos = FakeRepos()
        var backCount = 0
        setContentWithMenu(repos, onBack = { backCount++ })
        composeRule.onNodeWithTag("conversation_top_bar_overflow").performClick()
        composeRule.onNodeWithText("Archive").performClick()
        composeRule.runOnUiThread {
            assertEquals(listOf(true), repos.archivedCalls)
            assertEquals("旧 closeConversation 语义:归档后关屏", 1, backCount)
        }
        // 删除:确认框 → 入队(cutoff = options.sortTimestamp)→ 关屏。
        composeRule.runOnUiThread {
            repos.optionsFlow.value = dev.bipinnatus.messaging.core.domain.ConversationOptions(
                conversationId = "conv-smoke",
                archived = false,
                sortTimestamp = 99L,
            )
        }
        composeRule.onNodeWithTag("conversation_top_bar_overflow").performClick()
        composeRule.onNodeWithText("Delete").performClick()
        composeRule.onNodeWithText("Delete this conversation?").assertExists()
        composeRule.onNodeWithText("Delete").performClick()
        composeRule.runOnUiThread {
            assertEquals(1, repos.deleteCalls.size)
            assertEquals(99L, repos.deleteCalls.single().cutoffTimestampMillis)
            assertEquals(2, backCount)
        }
    }

    private var dialed: String? = null
    private var addedContact: String? = null

    /**
     * 空涟漪:Robolectric 4.17 软渲染下,涟漪层重绘矢量会走到 DrawCache 的
     * Bitmap.createBitmap 返回 null 而崩(设备真机无此问题);长按交互测试
     * 关掉涟漪即可,不改变被测的手势/回调语义。
     */
    private val NoRipple = object : androidx.compose.foundation.IndicationNodeFactory {
        override fun create(
            interactionSource: androidx.compose.foundation.interaction.InteractionSource,
        ): androidx.compose.ui.node.DelegatableNode = object : androidx.compose.ui.Modifier.Node() {}
        override fun hashCode(): Int = javaClass.hashCode()
        override fun equals(other: Any?): Boolean = other === this
    }

    // -------------------------------------- S7a.5 P-B 选择模式顶栏(用户裁决改版)

    private fun message(
        id: String,
        state: dev.bipinnatus.messaging.core.domain.MessageState,
        text: String? = "hello",
        receivedTimestamp: Long = 1_000,
    ) = Message(
        id = id,
        conversationId = "conv-smoke",
        senderParticipantId = null,
        selfId = null,
        state = state,
        protocol = dev.bipinnatus.messaging.core.domain.Protocol.SMS,
        text = text,
        sentTimestamp = receivedTimestamp,
        receivedTimestamp = receivedTimestamp,
    )

    /**
     * 挂屏助手。NoRipple:Robolectric 软渲染下涟漪层重绘矢量会在
     * DrawCache 处 NPE(Bitmap.createBitmap 返回 null,Robolectric 4.17 +
     * compose 1.9 图形栈局限),测试关涟漪不改交互语义。
     */
    private fun setContentScreen(
        repos: FakeRepos,
        onForwardMessages: (List<Message>) -> Unit = {},
    ) {
        composeRule.setContent {
            androidx.compose.runtime.CompositionLocalProvider(
                androidx.compose.foundation.LocalIndication provides NoRipple,
            ) {
                val viewModel = ConversationViewModel(
                    conversationRepository = repos,
                    messageRepository = repos,
                    spamboxRepository = repos,
                    conversationId = "conv-smoke",
                )
                ConversationScreen(
                    viewModel = viewModel,
                    onBack = {},
                    onForwardMessages = onForwardMessages,
                    mediaPickerPanel = noMediaPicker,
                )
            }
        }
    }

    /**
     * ③ §10.3 的形状:真实触摸长按气泡 → 浮层 → 点首项「多选」进选择模式。
     *
     * 旧写法把长按作为**语义动作**派发(`performSemanticsAction` 配 `SemanticsActions.OnLongClick`),
     * 它绕过指针分发,对本票要锁的"正文选择容器抢长按"这类回归零区分度(D2);而长按本身在 ③ 之后
     * 不再直接进多选,所以进选择模式必须多走浮层那一步(①§9.1 契约)。
     * `"Select"` 取 en 值:Robolectric 默认 locale 是 en,zh 值见规格 ③ §8.3。
     */
    private fun longPressThenSelect(text: String) {
        composeRule.onNodeWithText(text).performTouchInput { longClick() }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Select").performClick()
    }

    private fun longPressHello() = longPressThenSelect("hello")

    @Test
    fun longPress_entersSelection_tapToggles_andCloseExits() {
        val repos = FakeRepos()
        repos.messagesFlow.value = listOf(
            message("2", dev.bipinnatus.messaging.core.domain.MessageState.INCOMING_COMPLETE, text = "second"),
            message("1", dev.bipinnatus.messaging.core.domain.MessageState.INCOMING_COMPLETE, text = "first"),
        )
        setContentScreen(repos)
        // 长按 → 浮层 → 「多选」进选择模式(顶栏换选中工具条,计数标题)。
        longPressThenSelect("first")
        composeRule.onNodeWithText("1 selected").assertExists()
        // 点击另一条翻选(多选;单条动作在多选下隐藏)。
        composeRule.onNodeWithText("second").performClick()
        composeRule.onNodeWithText("2 selected").assertExists()
        // 再点同一条取消;全清后回归常规顶栏。
        composeRule.onNodeWithText("second").performClick()
        composeRule.onNodeWithText("1 selected").assertExists()
        composeRule.onNodeWithContentDescription("Clear selection").performClick()
        composeRule.onNodeWithText("1 selected").assertDoesNotExist()
        composeRule.onNodeWithTag("conversation_top_bar_overflow").assertExists()
    }

    @Test
    fun selection_multiSelect_batchCopyAndForward_deleteDelegatesMulti() {
        val repos = FakeRepos()
        // 时间锚:1(旧)→ 2(新),复制/转发断言按时间正序。
        repos.messagesFlow.value = listOf(
            message(
                "2",
                dev.bipinnatus.messaging.core.domain.MessageState.INCOMING_COMPLETE,
                text = "second",
                receivedTimestamp = 2_000,
            ),
            message(
                "1",
                dev.bipinnatus.messaging.core.domain.MessageState.INCOMING_COMPLETE,
                text = "first",
                receivedTimestamp = 1_000,
            ),
        )
        var forwarded: List<Message>? = null
        setContentScreen(repos, onForwardMessages = { forwarded = it })
        longPressThenSelect("first")
        composeRule.onNodeWithText("second").performClick()
        // u8 批量化:多选下复制/转发可见(旧版单条门控在此被推翻);分享/详情仍单条限定。
        composeRule.onNodeWithTag("message_action_share").assertDoesNotExist()
        composeRule.onNodeWithTag("message_action_copy").assertExists()
        composeRule.onNodeWithTag("message_action_delete").assertExists()
        // 复制 = 可复制条目按时间正序拼接。
        composeRule.onNodeWithTag("message_action_copy").performClick()
        val clipboard = org.robolectric.RuntimeEnvironment.getApplication()
            .getSystemService(android.content.ClipboardManager::class.java)
        assertEquals("first\nsecond", clipboard.primaryClip?.getItemAt(0)?.text?.toString())
        // 退出选择态后重进,再验证批量转发(溢出项;时间正序整体交给桥侧合并)。
        longPressThenSelect("first")
        composeRule.onNodeWithText("second").performClick()
        composeRule.onNodeWithTag("message_action_overflow").performClick()
        composeRule.onNodeWithText("Forward").assertExists()
        composeRule.onNodeWithText("View details").assertDoesNotExist()
        composeRule.onNodeWithText("Forward").performClick()
        composeRule.runOnUiThread {
            assertEquals(listOf("1", "2"), forwarded?.map { it.id })
        }
        // 转发回调清选退出选择态(onForward 装配语义);重进选择态再验批量删除。
        longPressThenSelect("first")
        composeRule.onNodeWithText("second").performClick()
        // 删除对多选生效:确认框 → 逐条入队。
        composeRule.onNodeWithTag("message_action_delete").performClick()
        composeRule.onNodeWithText("Delete this message?").assertExists()
        composeRule.onNodeWithText("Delete").performClick()
        composeRule.runOnUiThread {
            assertEquals(listOf("1", "2"), repos.deletedMessages.sorted())
        }
    }

    @Test
    fun selection_mixedWithUnforwardable_forwardHidden_copyStillWorks() {
        val repos = FakeRepos()
        // 一条可转发 + 一条失败出向(不可转发):批量转发门控 = 整批均可转发 → 隐藏;
        // 复制门控 = 任一可复制 → 仍在。文案区分两气泡(onNodeWithText 撞双节点)。
        repos.messagesFlow.value = listOf(
            message(
                "2",
                dev.bipinnatus.messaging.core.domain.MessageState.OUTGOING_FAILED,
                text = "boom",
                receivedTimestamp = 2_000,
            ),
            message(
                "1",
                dev.bipinnatus.messaging.core.domain.MessageState.INCOMING_COMPLETE,
                receivedTimestamp = 1_000,
            ),
        )
        setContentScreen(repos)
        longPressThenSelect("boom")
        composeRule.onNodeWithText("hello").performClick()
        composeRule.onNodeWithTag("message_action_overflow").performClick()
        composeRule.onNodeWithText("Forward").assertDoesNotExist()
        composeRule.onNodeWithTag("message_action_copy").assertExists()
        // 单条门控项照旧单条限定:多选下重发/详情不出现。
        composeRule.onNodeWithText("Send").assertDoesNotExist()
        composeRule.onNodeWithText("View details").assertDoesNotExist()
    }

    @Test
    fun selection_copyIcon_writesClipboard() {
        val repos = FakeRepos()
        repos.messagesFlow.value = listOf(
            message("1", dev.bipinnatus.messaging.core.domain.MessageState.INCOMING_COMPLETE),
        )
        setContentScreen(repos)
        longPressHello()
        composeRule.onNodeWithTag("message_action_copy").performClick()
        val clipboard = org.robolectric.RuntimeEnvironment.getApplication()
            .getSystemService(android.content.ClipboardManager::class.java)
        assertEquals("hello", clipboard.primaryClip?.getItemAt(0)?.text?.toString())
    }

    @Test
    fun selection_failedOutgoing_showsResendInOverflow_delegates() {
        val repos = FakeRepos()
        repos.messagesFlow.value = listOf(
            message("1", dev.bipinnatus.messaging.core.domain.MessageState.OUTGOING_FAILED),
        )
        setContentScreen(repos)
        longPressHello()
        composeRule.onNodeWithTag("message_action_share").assertDoesNotExist()
        composeRule.onNodeWithTag("message_action_overflow").performClick()
        composeRule.onNodeWithText("Send").assertExists()
        composeRule.onNodeWithText("Forward").assertDoesNotExist()
        composeRule.onNodeWithText("Send").performClick()
        composeRule.runOnUiThread { assertEquals(listOf("1"), repos.resentMessages) }
    }

    @Test
    fun selection_manualDownloadMms_showsDownloadInOverflow_delegates() {
        val repos = FakeRepos()
        repos.messagesFlow.value = listOf(
            message("9", dev.bipinnatus.messaging.core.domain.MessageState.INCOMING_YET_TO_MANUAL_DOWNLOAD),
        )
        setContentScreen(repos)
        longPressHello()
        composeRule.onNodeWithTag("message_action_overflow").performClick()
        composeRule.onNodeWithText("Download").assertExists()
        composeRule.onNodeWithText("Download").performClick()
        composeRule.runOnUiThread { assertEquals(listOf("9"), repos.redownloadedMms) }
    }

    @Test
    fun detailsDialog_viaSelectionOverflow_showsLegacyFields() {
        val repos = FakeRepos()
        repos.messagesFlow.value = listOf(
            message("5", dev.bipinnatus.messaging.core.domain.MessageState.INCOMING_COMPLETE),
        )
        repos.participantsFlow.value = listOf(
            dev.bipinnatus.messaging.core.domain.Participant(
                id = "7",
                normalizedDestination = "+15550001",
                subscriptionId = -1,
            ),
        )
        setContentScreen(repos)
        longPressHello()
        composeRule.onNodeWithTag("message_action_overflow").performClick()
        composeRule.onNodeWithText("View details").performClick()
        composeRule.onNodeWithText("Message details").assertExists()
        composeRule.onNodeWithText("Text message", substring = true).assertExists()
        composeRule.onNodeWithText("+15550001", substring = true).assertExists()
    }

    @Test
    fun detailsDialog_simRowAppearsOnMultiSim_withSelfRecipientForIncoming() {
        val repos = FakeRepos()
        repos.selfSubIds.value = listOf(
            dev.bipinnatus.messaging.core.domain.SelfSubscription(2, "卡一"),
            dev.bipinnatus.messaging.core.domain.SelfSubscription(5, "卡二"),
        )
        repos.selfParticipantsFlow.value = listOf(
            dev.bipinnatus.messaging.core.domain.Participant(
                id = "3",
                normalizedDestination = "+1555self",
                subscriptionId = 2,
                subscriptionName = "卡一",
            ),
        )
        repos.participantsFlow.value = listOf(
            dev.bipinnatus.messaging.core.domain.Participant(
                id = "7",
                normalizedDestination = "+15550001",
                subscriptionId = -1,
            ),
        )
        repos.messagesFlow.value = listOf(
            Message(
                id = "1",
                conversationId = "conv-smoke",
                senderParticipantId = "7",
                selfId = "3",
                state = dev.bipinnatus.messaging.core.domain.MessageState.INCOMING_COMPLETE,
                protocol = dev.bipinnatus.messaging.core.domain.Protocol.SMS,
                text = "hello",
                sentTimestamp = System.currentTimeMillis(),
                receivedTimestamp = System.currentTimeMillis(),
            ),
        )
        setContentScreen(repos)
        longPressHello()
        composeRule.onNodeWithTag("message_action_overflow").performClick()
        composeRule.onNodeWithText("View details").performClick()
        // SIM 行(多卡 + 订阅名,整行拼接匹配避免与 SIM 选择 chip/气泡卡号撞节点)。
        composeRule.onNodeWithText("SIM: 卡一", substring = true).assertExists()
        // 收件人含入向所用 self(旧 addSelf 语义),不含发件方。
        composeRule.onNodeWithText("+1555self", substring = true).assertExists()
    }

    @Test
    fun saveAttachments_unresolvableInsert_countsFailure_andToastsError() =
        kotlinx.coroutines.test.runTest {
            val context = org.robolectric.RuntimeEnvironment.getApplication()
            // Robolectric 未注册 MediaStore provider:insert 返回 null → 走失败分支
            // (SaveAttachmentTask onPostExecute 的 error plural 取词)。
            val result = saveAttachmentsToStorage(
                context,
                listOf(
                    dev.bipinnatus.messaging.core.domain.MessageAttachment(
                        "content://media/1",
                        "image/png",
                    ),
                ),
            )
            assertEquals(1, result.failed)
            showAttachmentSaveToast(context, result)
            assertEquals(
                "Couldn't save 1 attachment",
                org.robolectric.shadows.ShadowToast.getTextOfLatestToast(),
            )
        }
}
