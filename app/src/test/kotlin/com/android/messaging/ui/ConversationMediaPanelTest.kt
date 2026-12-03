package com.android.messaging.ui

import android.content.ComponentName
import android.content.Context
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.paging.PagingData
import androidx.test.core.app.ApplicationProvider
import com.android.messaging.CharacterizationTestApplication
import dev.bipinnatus.messaging.core.domain.ArchiveMode
import dev.bipinnatus.messaging.core.domain.Conversation
import dev.bipinnatus.messaging.core.domain.ConversationDeletion
import dev.bipinnatus.messaging.core.domain.ConversationListItem
import dev.bipinnatus.messaging.core.domain.ConversationOptions
import dev.bipinnatus.messaging.core.domain.ConversationRepository
import dev.bipinnatus.messaging.core.domain.Draft
import dev.bipinnatus.messaging.core.domain.Message
import dev.bipinnatus.messaging.core.domain.MessageRepository
import dev.bipinnatus.messaging.core.domain.OutgoingMessage
import dev.bipinnatus.messaging.core.domain.Participant
import dev.bipinnatus.messaging.core.domain.SelfSubscription
import dev.bipinnatus.messaging.core.domain.SpamMessage
import dev.bipinnatus.messaging.core.domain.SpamboxRepository
import dev.bipinnatus.messaging.feature.conversation.ComposerPanelExpansion
import dev.bipinnatus.messaging.feature.conversation.ConversationScreen
import dev.bipinnatus.messaging.feature.conversation.ConversationViewModel
import dev.bipinnatus.messaging.feature.conversation.MediaPick
import dev.bipinnatus.messaging.feature.conversation.MediaPickerPanelSlot
import dev.bipinnatus.messaging.feature.mediapicker.MediaPickerExpansion
import dev.bipinnatus.messaging.feature.mediapicker.MediaPickerItem
import dev.bipinnatus.messaging.feature.mediapicker.MediaPickerPanel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.rules.TestRule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config

/**
 * U4 对接冒烟(hygiene T2.2 自 :feature:conversation 迁入):会话屏"附件"键 →
 * :app 聚合层注入的 mediapicker 面板;选择即时入 VM 待发集 + composer 附件块展示,
 * 附件键切换请求收面(⑤草案 §9 R2/R4,确认条已退役);选中集走既有
 * addAttachment/removeAttachment 链。面板缝装配在 :app,集成验证也归 :app。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = CharacterizationTestApplication::class)
class ConversationMediaPanelTest {

    /**
     * :app 本地测试 APK 打包生产 merged manifest,ui-test-manifest 空宿主不并入
     * (PermissionCheckScreenSmokeTest 同款坑):createComposeRule 的宿主 Activity
     * 运行时补登记,RuleChain 保证先于 compose 规则。
     */
    private val registerComposeHostActivity = TestRule { base, _ ->
        val context = ApplicationProvider.getApplicationContext<Context>()
        Shadows.shadowOf(context.packageManager).addActivityIfNotPresent(
            ComponentName(context.packageName, "androidx.activity.ComponentActivity"),
        )
        base
    }

    private val composeTestRule = createComposeRule()

    @get:Rule
    val composeRule: TestRule = RuleChain
        .outerRule(registerComposeHostActivity)
        .around(composeTestRule)

    private class FakeRepos :
        ConversationRepository,
        MessageRepository,
        SpamboxRepository {
        val messagesFlow = MutableStateFlow<List<Message>>(emptyList())
        // S10/T10.1 补接口新成员(分页读面;非分页测试 fake 发空 PagingData)。
    override fun observeConversationListItemsPaged(
        archiveMode: dev.bipinnatus.messaging.core.domain.ArchiveMode,
    ): kotlinx.coroutines.flow.Flow<PagingData<dev.bipinnatus.messaging.core.domain.ConversationListItem>> =
        kotlinx.coroutines.flow.flowOf(PagingData.empty())

    // S10/T10.2 补接口新成员(消息流分页读面;非分页测试 fake 发空 PagingData)。
    override suspend fun readMessageStreamOrder(
        conversationId: String,
    ): List<dev.bipinnatus.messaging.core.domain.MessageStreamOrder> = emptyList()

    override fun observeMessagesPaged(
        conversationId: String,
    ): kotlinx.coroutines.flow.Flow<androidx.paging.PagingData<dev.bipinnatus.messaging.core.domain.Message>> =
        kotlinx.coroutines.flow.flowOf(androidx.paging.PagingData.empty())


    override fun observeMessages(conversationId: String): Flow<List<Message>> = messagesFlow
        override fun observeConversations(archiveMode: ArchiveMode): Flow<List<Conversation>> =
            flowOf(emptyList())

        override fun observeConversationListItems(
            archiveMode: ArchiveMode,
        ): Flow<List<ConversationListItem>> = flowOf(emptyList())
        override fun observeDraft(conversationId: String): Flow<Draft?> = flowOf(null)
        val titleFlow = MutableStateFlow<String?>(null)
        override fun observeConversationTitle(conversationId: String): Flow<String?> = titleFlow
        override fun observeActiveSelfSubscriptions(): Flow<List<SelfSubscription>> =
            flowOf(emptyList())

        override fun observeConversationParticipants(
            conversationId: String,
        ): Flow<List<Participant>> = flowOf(emptyList())

        override fun observeConversationSelfParticipants(
            conversationId: String,
        ): Flow<List<Participant>> = flowOf(emptyList())

        override fun observeBlockedParticipants(): Flow<List<Participant>> =
            flowOf(emptyList())

        override fun observeConversationOptions(
            conversationId: String,
        ): Flow<ConversationOptions?> = flowOf(null)

        override suspend fun archiveConversation(conversationId: String) = Unit
        override suspend fun unarchiveConversation(conversationId: String) = Unit
        override suspend fun deleteConversations(
            conversations: List<ConversationDeletion>,
        ) = Unit
        override suspend fun getOrCreateConversation(recipients: List<String>): String =
            "conv-created"

        override suspend fun markConversationRead(conversationId: String) = Unit
        // S13② 接口新成员(本 fake 不触达)。
        override suspend fun markAllMessagesSeen() = Unit
        override suspend fun markConversationMessagesSeen(conversationId: String) = Unit
        override suspend fun setConversationFocus(conversationId: String) = Unit
        override suspend fun unsetConversationFocus() = Unit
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
        override suspend fun deleteMessage(messageId: String) = Unit
        override suspend fun resendMessage(messageId: String) = Unit
        override suspend fun redownloadMms(messageId: String) = Unit

        // 补接口新成员(u10 SpamboxRepository)。
        override fun observeSpamMessages(): Flow<List<dev.bipinnatus.messaging.core.domain.SpamMessage>> =
            flowOf(emptyList())
        override suspend fun markNotSpam(messageId: String, allowSender: Boolean) = Unit
        override suspend fun markAsSpam(messageId: String, blockSender: Boolean) = Unit
        override suspend fun deleteSpamMessage(messageId: String) = Unit
    }

    /**
     * 与 ConversationScreenBindings.mediaPickerPanelSlot 同形的缝装配(联检映射面);
     * 规格 ⑤ §7.3:两套三态枚举的映射只活在 :app(会话页的 `ComposerPanelExpansion`
     * ↔ 面板的 `MediaPickerExpansion`,feature→feature 禁令 P7)——映射函数复用生产侧
     * 那两条 `internal`(同模块可见),避免同一张 `when` 表写两份。⑤草案 §9 R4:
     * 缝 7→6 参(onConfirm 移除)。
     */
    private fun mediaPanelSlot(): MediaPickerPanelSlot =
        { selected, onSelect, onUnselect, onDismiss, expansion, onExpansionChange ->
            MediaPickerPanel(
                selected = selected.map { MediaPickerItem(it.uri, it.contentType) },
                onSelect = { onSelect(MediaPick(it.uri, it.contentType)) },
                onUnselect = onUnselect,
                onDismiss = onDismiss,
                expansion = expansion.toMediaPickerExpansion(),
                onExpansionChange = { reported ->
                    onExpansionChange(reported.toComposerPanelExpansion())
                },
                modifier = Modifier.fillMaxWidth(),
            )
        }

    private fun render(repos: FakeRepos): ConversationViewModel {
        val viewModel = ConversationViewModel(
            conversationRepository = repos,
            messageRepository = repos,
            spamboxRepository = repos,
            conversationId = "conv-mp",
        )
        composeTestRule.setContent {
            ConversationScreen(
                viewModel = viewModel,
                onBack = {},
                mediaPickerPanel = mediaPanelSlot(),
            )
        }
        return viewModel
    }

    @Test
    fun attachButton_opensPanel_withDocumentTabReachable() {
        val repos = FakeRepos()
        val viewModel = render(repos)

        // 面板未开:点附件键开面板(四页签入口)。规格 ⑤ §9.3 后它的朗读文案来自资源,
        // 命中面改用 tag(与文案解耦)。
        composeTestRule.onNodeWithTag("chat_compose_attach").performClick()
        composeTestRule.onNodeWithTag("mediapicker_panel").assertExists()
        composeTestRule.onNodeWithTag("mediapicker_tab_document").performClick()
        composeTestRule.onNodeWithTag("mediapicker_pick_documents").assertExists()
        composeTestRule.onNodeWithTag("mediapicker_tab_gallery").performClick()

        // 4ff2fb01(用户裁定):待发 chips 行停用——面板开着时不再渲染 chips,附件全部
        // 收在 VM 待发集与面板选中态里(规格 ⑤ 的"chips 常驻"形状作废)。
        composeTestRule.runOnIdle { viewModel.addAttachment("content://mp/9", "image/jpeg") }
        composeTestRule.onNodeWithTag("chat_chip_content://mp/9").assertDoesNotExist()
        composeTestRule.onNodeWithTag("mediapicker_panel").assertExists()
    }

    /**
     * ⑤草案 §9 R4(2026-10-26 真机反馈):选择即时入 VM 待发集 + composer 附件块可见;
     * 附件键第二次点击 = 切换请求收面板(确认条已退役,收面 = 附件键/拖拽);
     * 待发集与 composer 展示不受收面影响(chips 行维持停用,4ff2fb01)。
     */
    @Test
    fun selectionFlowsThroughViewModel_andComposerBlockSurvivesPanelClose() {
        val repos = FakeRepos()
        val viewModel = render(repos)

        composeTestRule.onNodeWithTag("chat_compose_attach").performClick()
        composeTestRule.onNodeWithTag("mediapicker_panel").assertExists()

        // 选中即入待发集(既有 addAttachment 链;图库/相机/录音共用同一回调)。
        composeTestRule.runOnIdle {
            viewModel.addAttachment("content://mp/1", "image/jpeg")
        }
        // 入框展示:composer 附件块即时出现(面板还开着)。
        composeTestRule.onNodeWithTag("chat_compose_attachment_content://mp/1").assertExists()
        composeTestRule.onNodeWithTag("mediapicker_confirm_bar").assertDoesNotExist()

        // 附件键第二次点击 = 切换请求 → 面板收起(R2 的判向在 ConversationScreen)。
        composeTestRule.onNodeWithTag("chat_compose_attach").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("mediapicker_panel").assertDoesNotExist()

        // 收面不动待发集:VM 里仍在,composer 附件块继续展示。
        composeTestRule.onNodeWithTag("chat_compose_attachment_content://mp/1").assertExists()
        composeTestRule.onNodeWithTag("chat_chip_content://mp/1").assertDoesNotExist()
    }

    @Test
    fun panelUnselect_removesFromViewModelAttachments() {
        val repos = FakeRepos()
        val viewModel = render(repos)
        composeTestRule.runOnIdle {
            viewModel.addAttachment("content://mp/1", "image/jpeg")
        }

        composeTestRule.onNodeWithTag("chat_compose_attach").performClick()
        // 面板 onUnselect 回调 → removeAttachment(图库取消选择同链)。
        composeTestRule.runOnIdle {
            viewModel.removeAttachment("content://mp/1")
        }
        // 取消后面板保持(选择即回调用,无确认步);composer 附件块随待发集清空消失(R4)。
        composeTestRule.onNodeWithTag("mediapicker_panel").assertExists()
        composeTestRule.onNodeWithTag("chat_compose_attachment_content://mp/1")
            .assertDoesNotExist()
    }

    /** 参数面联检(映射面:MediaPick ↔ MediaPickerItem 同形)。 */
    @Test
    fun panelItemMapping_matchesOutgoingAttachmentShape() {
        val pick = MediaPick("content://x", "video/mp4")
        val item = MediaPickerItem(pick.uri, pick.contentType)
        assertEquals("content://x", item.uri)
        assertEquals("video/mp4", item.contentType)
    }
}
