package dev.bipinnatus.messaging.feature.conversation

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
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

        override fun observeMessages(conversationId: String): Flow<List<Message>> =
            flowOf(emptyList())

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
}
