package dev.bipinnatus.messaging.feature.conversation

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performSemanticsAction
import dev.bipinnatus.messaging.core.domain.ArchiveMode
import dev.bipinnatus.messaging.core.domain.Conversation
import dev.bipinnatus.messaging.core.domain.ConversationDeletion
import dev.bipinnatus.messaging.core.domain.ConversationListItem
import dev.bipinnatus.messaging.core.domain.ConversationRepository
import dev.bipinnatus.messaging.core.domain.Draft
import dev.bipinnatus.messaging.core.domain.Message
import dev.bipinnatus.messaging.core.domain.MessageRepository
import dev.bipinnatus.messaging.core.domain.OutgoingMessage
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

    private class FakeRepos : ConversationRepository, MessageRepository {
        override fun observeConversations(archiveMode: ArchiveMode): Flow<List<Conversation>> =
            flowOf(emptyList())

        // S7a.5 P-B:消息流从常量改可变流(长按菜单测试用)。
        val messagesFlow = kotlinx.coroutines.flow.MutableStateFlow<List<Message>>(emptyList())
        override fun observeMessages(conversationId: String): Flow<List<Message>> = messagesFlow

        override fun observeDraft(conversationId: String): Flow<Draft?> = flowOf(null)
        val titleFlow = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)
        val selfSubIds = kotlinx.coroutines.flow.MutableStateFlow<
            List<dev.bipinnatus.messaging.core.domain.SelfSubscription>>(emptyList())
        override fun observeConversationTitle(conversationId: String): Flow<String?> = titleFlow
        override fun observeActiveSelfSubscriptions():
            Flow<List<dev.bipinnatus.messaging.core.domain.SelfSubscription>> = selfSubIds

        override fun observeConversationListItems(
            archiveMode: ArchiveMode,
        ): Flow<List<ConversationListItem>> = flowOf(emptyList())

        val archivedCalls = mutableListOf<Boolean>()
        override suspend fun archiveConversation(conversationId: String) { archivedCalls += true }

        override suspend fun unarchiveConversation(conversationId: String) { archivedCalls += false }

        val deleteCalls = mutableListOf<ConversationDeletion>()
        override suspend fun deleteConversations(conversations: List<ConversationDeletion>) {
            deleteCalls += conversations
        }
        override suspend fun getOrCreateConversation(recipients: List<String>): String = "conv-created"

        override suspend fun markConversationRead(conversationId: String) = Unit
    override suspend fun setConversationFocus(conversationId: String) = Unit
    override suspend fun unsetConversationFocus() = Unit

        // S7a P3/P4 补接口新成员(不参与本测试)。
        val participantsFlow = kotlinx.coroutines.flow.MutableStateFlow<
            List<dev.bipinnatus.messaging.core.domain.Participant>>(emptyList())
        override fun observeConversationParticipants(conversationId: String):
            Flow<List<dev.bipinnatus.messaging.core.domain.Participant>> = participantsFlow
        // S7a.5 P-C:会话内 self 参与者流(卡号解析)。
        val selfParticipantsFlow = kotlinx.coroutines.flow.MutableStateFlow<
            List<dev.bipinnatus.messaging.core.domain.Participant>>(emptyList())
        override fun observeConversationSelfParticipants(conversationId: String):
            Flow<List<dev.bipinnatus.messaging.core.domain.Participant>> = selfParticipantsFlow
        override fun observeBlockedParticipants():
            Flow<List<dev.bipinnatus.messaging.core.domain.Participant>> = flowOf(emptyList())
        // S7a.5 P-A:options 可变流。
        val optionsFlow = kotlinx.coroutines.flow.MutableStateFlow<
            dev.bipinnatus.messaging.core.domain.ConversationOptions?>(null)
        override fun observeConversationOptions(conversationId: String):
            Flow<dev.bipinnatus.messaging.core.domain.ConversationOptions?> = optionsFlow
        override suspend fun setDestinationBlocked(
            destination: String,
            blocked: Boolean,
            conversationId: String?,
        ) = Unit

        override suspend fun sendMessage(message: OutgoingMessage) = Unit

        override suspend fun saveDraft(conversationId: String, text: String) = Unit

        // S7a.5 P-B 补接口新成员。
        val deletedMessages = mutableListOf<String>()
        val resentMessages = mutableListOf<String>()
        val redownloadedMms = mutableListOf<String>()
        override suspend fun deleteMessage(messageId: String) { deletedMessages += messageId }
        override suspend fun resendMessage(messageId: String) { resentMessages += messageId }
        override suspend fun redownloadMms(messageId: String) { redownloadedMms += messageId }
    }

    @Test
    fun screenRendersComposeBar_andAcceptsInput() {
        composeRule.setContent {
            val viewModel = ConversationViewModel(
                conversationRepository = FakeRepos(),
                messageRepository = FakeRepos(),
                conversationId = "conv-smoke",
            )
            ConversationScreen(viewModel = viewModel, onBack = {})
        }
        composeRule.onNodeWithContentDescription("发送").assertExists()
        composeRule.onNodeWithText("输入消息").performTextInput("hi")
    }

    @Test
    fun titleShowsRepositoryName_andSimChipsAppearWithTwoSubs() {
        val repos = FakeRepos()
        repos.titleFlow.value = "Alice"
        composeRule.setContent {
            val viewModel = ConversationViewModel(
                conversationRepository = repos,
                messageRepository = repos,
                conversationId = "conv-smoke",
            )
            ConversationScreen(viewModel = viewModel, onBack = {})
        }
        // 标题接仓库流(裸 id 修复)。
        composeRule.onNodeWithText("Alice").assertExists()
        // 单卡不显示选择行。
        composeRule.onNodeWithText("SIM 1").assertDoesNotExist()
        // 双卡显示 自动 + 两个 chip(B0 SIM 选择器接线)。
        composeRule.runOnUiThread {
            repos.selfSubIds.value = listOf(
                dev.bipinnatus.messaging.core.domain.SelfSubscription(2, "卡一"),
                dev.bipinnatus.messaging.core.domain.SelfSubscription(5, null),
            )
        }
        composeRule.onNodeWithText("自动").assertExists()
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
                conversationId = "conv-smoke",
            )
            ConversationScreen(
                viewModel = viewModel,
                onBack = onBack,
                onDial = onDial,
                onAddContact = onAddContact,
            )
        }
    }

    @Test
    fun topMenu_showsLegacySet_withoutPeerEntries_whenNoOtherParticipant() {
        val repos = FakeRepos()
        setContentWithMenu(repos)
        composeRule.onNodeWithContentDescription("更多选项").performClick()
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
        composeRule.onNodeWithContentDescription("更多选项").performClick()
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
        composeRule.onNodeWithContentDescription("更多选项").performClick()
        composeRule.onNodeWithText("Archive").performClick()
        composeRule.runOnUiThread {
            assertEquals(listOf(true), repos.archivedCalls)
            assertEquals("旧 closeConversation 语义:归档后关屏", 1, backCount)
        }
        // 删除:确认框 → 入队(cutoff = options.sortTimestamp)→ 关屏。
        composeRule.runOnUiThread {
            repos.optionsFlow.value = dev.bipinnatus.messaging.core.domain.ConversationOptions(
                conversationId = "conv-smoke", archived = false, sortTimestamp = 99L,
            )
        }
        composeRule.onNodeWithContentDescription("更多选项").performClick()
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

    // ------------------------------------------------------------ S7a.5 P-B 消息长按菜单

    private fun message(
        id: String,
        state: dev.bipinnatus.messaging.core.domain.MessageState,
        text: String? = "hello",
    ) = Message(
        id = id,
        conversationId = "conv-smoke",
        senderParticipantId = null,
        selfId = null,
        state = state,
        protocol = dev.bipinnatus.messaging.core.domain.Protocol.SMS,
        text = text,
        sentTimestamp = 1_000,
        receivedTimestamp = 1_000,
    )


    /**
     * 挂屏助手。NoRipple:Robolectric 软渲染下涟漪层重绘矢量会在
     * DrawCache 处 NPE(Bitmap.createBitmap 返回 null,Robolectric 4.17 +
     * compose 1.9 图形栈局限),测试关涟漪不改交互语义。
     */
    private fun setContentScreen(repos: FakeRepos) {
        composeRule.setContent {
            androidx.compose.runtime.CompositionLocalProvider(
                androidx.compose.foundation.LocalIndication provides NoRipple,
            ) {
                val viewModel = ConversationViewModel(
                    conversationRepository = repos,
                    messageRepository = repos,
                    conversationId = "conv-smoke",
                )
                ConversationScreen(viewModel = viewModel, onBack = {}, onForwardMessage = {})
            }
        }
    }

    @Test
    fun longPress_completeIncoming_showsLegacySet_andCopyWritesClipboard() {
        val repos = FakeRepos()
        repos.messagesFlow.value = listOf(message("1", dev.bipinnatus.messaging.core.domain.MessageState.INCOMING_COMPLETE))
        setContentScreen(repos)
        composeRule.onNodeWithText("hello").performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnLongClick)
        // 入向完成态:分享/转发/复制/详情/删除可见;无附件故无保存;非失败故无重发/下载。
        composeRule.onNodeWithText("Share").assertExists()
        composeRule.onNodeWithText("Forward").assertExists()
        composeRule.onNodeWithText("Copy text").assertExists()
        composeRule.onNodeWithText("View details").assertExists()
        composeRule.onNodeWithText("Delete").assertExists()
        composeRule.onNodeWithText("Save").assertDoesNotExist()
        composeRule.onNodeWithText("Send").assertDoesNotExist()
        composeRule.onNodeWithText("Download").assertDoesNotExist()
        // 复制进剪贴板(旧 copy_text 分支语义)。
        composeRule.onNodeWithText("Copy text").performClick()
        val clipboard = org.robolectric.RuntimeEnvironment.getApplication()
            .getSystemService(android.content.ClipboardManager::class.java)
        val copied = clipboard.primaryClip
        assertEquals("hello", copied?.getItemAt(0)?.text?.toString())
    }

    @Test
    fun longPress_failedOutgoing_showsResend_downloadStateShowsDownload() {
        val repos = FakeRepos()
        repos.messagesFlow.value = listOf(
            message("1", dev.bipinnatus.messaging.core.domain.MessageState.OUTGOING_FAILED),
        )
        setContentScreen(repos)
        composeRule.onNodeWithText("hello").performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnLongClick)
        composeRule.onNodeWithText("Send").assertExists()
        composeRule.onNodeWithText("Share").assertDoesNotExist()
        composeRule.onNodeWithText("Forward").assertDoesNotExist()
        composeRule.onNodeWithText("Send").performClick()
        composeRule.runOnUiThread { assertEquals(listOf("1"), repos.resentMessages) }
    }

    @Test
    fun longPress_manualDownloadMms_showsDownload_delegates() {
        val repos = FakeRepos()
        repos.messagesFlow.value = listOf(
            message("9", dev.bipinnatus.messaging.core.domain.MessageState.INCOMING_YET_TO_MANUAL_DOWNLOAD),
        )
        setContentScreen(repos)
        composeRule.onNodeWithText("hello").performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnLongClick)
        composeRule.onNodeWithText("Download").assertExists()
        composeRule.onNodeWithText("Download").performClick()
        composeRule.runOnUiThread { assertEquals(listOf("9"), repos.redownloadedMms) }
    }

    @Test
    fun deleteMessage_confirmsThenDelegates() {
        val repos = FakeRepos()
        repos.messagesFlow.value = listOf(
            message("5", dev.bipinnatus.messaging.core.domain.MessageState.INCOMING_COMPLETE),
        )
        setContentScreen(repos)
        composeRule.onNodeWithText("hello").performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnLongClick)
        composeRule.onNodeWithText("Delete").performClick()
        composeRule.onNodeWithText("Delete this message?").assertExists()
        composeRule.onNodeWithText("Delete").performClick()
        composeRule.runOnUiThread { assertEquals(listOf("5"), repos.deletedMessages) }
    }

    // ------------------------------------------------------------ S7a.5 P-C/P-D

    private fun incomingAt(id: String, selfId: String?, received: Long) = Message(
        id = id,
        conversationId = "conv-smoke",
        senderParticipantId = "7",
        selfId = selfId,
        state = dev.bipinnatus.messaging.core.domain.MessageState.INCOMING_COMPLETE,
        protocol = dev.bipinnatus.messaging.core.domain.Protocol.SMS,
        text = "hello",
        sentTimestamp = received,
        receivedTimestamp = received,
    )

    @Test
    fun bubbleMeta_showsTimeRow_andSimNamePrefixedForIncomingOnMultiSim() {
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
        repos.messagesFlow.value = listOf(incomingAt("1", selfId = "3", received = System.currentTimeMillis()))
        setContentScreen(repos)
        // 时间行(刚到 = Now;入向/出向都取 received_timestamp)。
        composeRule.onNodeWithText("Now").assertExists()
        // 入向卡号带 to 前缀(旧 incoming_sim_name_text)。
        composeRule.onNodeWithText("to 卡一").assertExists()
    }

    @Test
    fun bubbleMeta_hidesSimName_onSingleSim() {
        val repos = FakeRepos()
        repos.selfParticipantsFlow.value = listOf(
            dev.bipinnatus.messaging.core.domain.Participant(
                id = "3",
                normalizedDestination = "+1555self",
                subscriptionId = 2,
                subscriptionName = "卡一",
            ),
        )
        repos.messagesFlow.value = listOf(incomingAt("1", selfId = "3", received = System.currentTimeMillis()))
        setContentScreen(repos)
        composeRule.onNodeWithText("to 卡一").assertDoesNotExist()
        composeRule.onNodeWithText("Now").assertExists()
    }

    @Test
    fun dateSeparator_appearsBetweenDayGroups() {
        val repos = FakeRepos()
        val zone = java.time.ZoneId.systemDefault()
        val today = java.time.LocalDate.now().atStartOfDay(zone).toInstant().toEpochMilli()
        val yesterday = java.time.LocalDate.now().minusDays(1)
            .atStartOfDay(zone).toInstant().toEpochMilli()
        repos.messagesFlow.value = listOf(
            incomingAt("2", selfId = null, received = today),
            incomingAt("1", selfId = null, received = yesterday),
        )
        setContentScreen(repos)
        composeRule.onAllNodesWithTag("conversation_date_separator").onFirst().assertExists()
        composeRule.onNodeWithText("Today").assertExists()
        composeRule.onNodeWithText("Yesterday").assertExists()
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
        repos.messagesFlow.value = listOf(incomingAt("1", selfId = "3", received = System.currentTimeMillis()))
        setContentScreen(repos)
        composeRule.onNodeWithText("hello").performSemanticsAction(
            androidx.compose.ui.semantics.SemanticsActions.OnLongClick,
        )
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
                listOf(dev.bipinnatus.messaging.core.domain.MessageAttachment(
                    "content://media/1", "image/png",
                )),
            )
            assertEquals(1, result.failed)
            showAttachmentSaveToast(context, result)
            assertEquals(
                "Couldn't save 1 attachment",
                org.robolectric.shadows.ShadowToast.getTextOfLatestToast(),
            )
        }

    @Test
    fun detailsDialog_showsLegacyFieldSet() {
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
        composeRule.onNodeWithText("hello").performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnLongClick)
        composeRule.onNodeWithText("View details").performClick()
        composeRule.onNodeWithText("Message details").assertExists()
        composeRule.onNodeWithText("Text message", substring = true).assertExists()
        composeRule.onNodeWithText("+15550001", substring = true).assertExists()
    }
}
