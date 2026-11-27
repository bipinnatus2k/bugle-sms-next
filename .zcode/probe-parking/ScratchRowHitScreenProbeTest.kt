package dev.bipinnatus.messaging.feature.conversation

import androidx.compose.foundation.IndicationNodeFactory
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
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
import dev.bipinnatus.messaging.core.domain.MessageState
import dev.bipinnatus.messaging.core.domain.OutgoingMessage
import dev.bipinnatus.messaging.core.domain.Participant
import dev.bipinnatus.messaging.core.domain.Protocol
import dev.bipinnatus.messaging.core.domain.SelfSubscription
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * ③-r2 PT-R 一次性探针(交付删净):**会话页**上"整行命中"的两块地基。
 *
 *  1. PT-R1:打法自证。测试侧没有整行的 tag(生产面 `:core:chatui` 不硬编码 testTag,
 *     仓库现状是 tag 全在 feature 侧),所以要命中行内某个坐标只能靠 `onRoot()` +
 *     **绝对坐标**(dp→px 在注入块里做:`TouchInjectionScope` 本身就是 `Density`)。
 *     打进气泡矩形中心必须翻选 → 读数可信。
 *  2. PT-R2:同一处几何,打气泡**外侧**的行内空白(出向消息的左端)。现网手势挂在气泡
 *     本体上 ⇒ 这一条**按预期转红**;它就是 ③-r2 要翻案的那一半,修好后转绿。
 *
 * 两条都打出向消息:空侧在行的左端(入向的空侧在右端,而那里没有 tag 参照可量)。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ScratchRowHitScreenProbeTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val noMediaPicker: MediaPickerPanelSlot = { _, _, _, _, _ -> }

    /** 与 ConversationBubbleGestureTest 同款内存替身(仓库惯例:每个测试文件自带一份)。 */
    private class FakeRepos : ConversationRepository, MessageRepository {
        val messagesFlow = MutableStateFlow<List<Message>>(emptyList())
        val titleFlow = MutableStateFlow<String?>(null)
        val selfSubIds = MutableStateFlow<List<SelfSubscription>>(emptyList())
        val participantsFlow = MutableStateFlow<List<Participant>>(emptyList())
        val selfParticipantsFlow = MutableStateFlow<List<Participant>>(emptyList())
        val optionsFlow = MutableStateFlow<dev.bipinnatus.messaging.core.domain.ConversationOptions?>(null)

        override fun observeConversations(archiveMode: ArchiveMode): Flow<List<Conversation>> =
            flowOf(emptyList())

        override fun observeConversationListItems(archiveMode: ArchiveMode):
            Flow<List<ConversationListItem>> = flowOf(emptyList())

        override fun observeConversationListItemsPaged(archiveMode: ArchiveMode):
            Flow<PagingData<ConversationListItem>> = flowOf(PagingData.empty())

        override fun observeMessagesPaged(conversationId: String): Flow<PagingData<Message>> =
            staticPagedFlow(messagesFlow.value)

        override fun observeMessages(conversationId: String): Flow<List<Message>> = messagesFlow

        override fun observeDraft(conversationId: String): Flow<Draft?> = flowOf(null)

        override fun observeConversationTitle(conversationId: String): Flow<String?> = titleFlow

        override fun observeActiveSelfSubscriptions(): Flow<List<SelfSubscription>> = selfSubIds

        override fun observeConversationParticipants(conversationId: String):
            Flow<List<Participant>> = participantsFlow

        override fun observeConversationSelfParticipants(conversationId: String):
            Flow<List<Participant>> = selfParticipantsFlow

        override fun observeBlockedParticipants(): Flow<List<Participant>> = flowOf(emptyList())

        override fun observeConversationOptions(conversationId: String):
            Flow<dev.bipinnatus.messaging.core.domain.ConversationOptions?> = optionsFlow

        override suspend fun archiveConversation(conversationId: String) = Unit
        override suspend fun unarchiveConversation(conversationId: String) = Unit
        override suspend fun deleteConversations(conversations: List<ConversationDeletion>) = Unit
        override suspend fun getOrCreateConversation(recipients: List<String>): String = "conv-created"
        override suspend fun markConversationRead(conversationId: String) = Unit
        override suspend fun setConversationFocus(conversationId: String) = Unit
        override suspend fun unsetConversationFocus() = Unit
        override suspend fun setDestinationBlocked(
            destination: String,
            blocked: Boolean,
            conversationId: String?,
        ) = Unit

        override suspend fun sendMessage(message: OutgoingMessage) = Unit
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
    }

    private val NoRipple = object : IndicationNodeFactory {
        override fun create(interactionSource: InteractionSource): DelegatableNode =
            object : Modifier.Node() {}

        override fun hashCode(): Int = javaClass.hashCode()
        override fun equals(other: Any?): Boolean = other === this
    }

    private fun setContentScreen(repos: FakeRepos) {
        composeRule.setContent {
            CompositionLocalProvider(LocalIndication provides NoRipple) {
                val viewModel = ConversationViewModel(
                    conversationRepository = repos,
                    messageRepository = repos,
                    conversationId = "conv-rowhit",
                )
                ConversationScreen(
                    viewModel = viewModel,
                    onBack = {},
                    onOpenAttachment = { _, _ -> },
                    onForwardMessage = {},
                    mediaPickerPanel = noMediaPicker,
                )
            }
        }
    }

    private fun message(id: String, state: MessageState, text: String?) = Message(
        id = id,
        conversationId = "conv-rowhit",
        senderParticipantId = null,
        selfId = "3",
        state = state,
        protocol = Protocol.SMS,
        text = text,
        sentTimestamp = System.currentTimeMillis(),
        receivedTimestamp = System.currentTimeMillis(),
        attachments = emptyList(),
    )

    /** ③ 的唯一进门形状:真实长按 → 浮层 → 点「多选」。 */
    private fun enterSelection(text: String) {
        composeRule.onNodeWithText(text).performTouchInput { longClick() }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Select").performClick()
        composeRule.waitForIdle()
    }

    /** 绝对坐标真实触摸(dp 入参,px 换算在注入块里做)。 */
    private fun tapAbsolute(x: Dp, y: Dp) {
        composeRule.onRoot().performTouchInput {
            down(androidx.compose.ui.geometry.Offset(x.toPx(), y.toPx()))
            up()
        }
        composeRule.waitForIdle()
    }

    /** 读数:那条消息是否**已退出**选择模式(顶栏计数消失)。 */
    private fun selectionCleared(): Boolean =
        runCatching { composeRule.onNodeWithText("1 selected").assertDoesNotExist() }.isSuccess

    private fun bubbleBounds() =
        composeRule.onNodeWithTag("message_bubble").getBoundsInRoot()

    /** `DpRect` **没有** `center`(px 版 `Rect` 才有)——实测编译器原文见交付报告。 */
    private fun androidx.compose.ui.unit.DpRect.centreX(): Dp = left + (right - left) / 2f

    private fun androidx.compose.ui.unit.DpRect.centreY(): Dp = top + (bottom - top) / 2f

    /** PT-R1:绝对坐标打进气泡中心 → 翻选(打法本身可信)。 */
    @Test
    fun probeR1_absoluteCoordinateTapInsideTheBubbleTogglesSelection() {
        val repos = FakeRepos()
        repos.messagesFlow.value = listOf(
            message("1", MessageState.OUTGOING_COMPLETE, text = "row hit probe"),
        )
        setContentScreen(repos)
        enterSelection("row hit probe")
        composeRule.onNodeWithText("1 selected").assertExists()

        val bubble = bubbleBounds()
        println("PT-R1 bubble=$bubble root=${composeRule.onRoot().getBoundsInRoot()}")
        tapAbsolute(bubble.centreX(), bubble.centreY())
        val cleared = selectionCleared()
        println("PT-R1 tap inside bubble centre -> selectionCleared=$cleared")
        assertTrue("绝对坐标打法必须可达(否则 PT-R2 的读数无意义)", cleared)
    }

    /** PT-R2:打在气泡外侧的行内空白 —— 现网按预期**不**翻选(红就是结论)。 */
    @Test
    fun probeR2_currentShapeDoesNotToggleOnTheEmptySideOfTheRow() {
        val repos = FakeRepos()
        repos.messagesFlow.value = listOf(
            message("1", MessageState.OUTGOING_COMPLETE, text = "row hit probe"),
        )
        setContentScreen(repos)
        enterSelection("row hit probe")

        val bubble = bubbleBounds()
        println("PT-R2 bubble left=${bubble.left} tap at 6dp, centre y=${bubble.centreY()}")
        assertTrue("前提:6dp 必须落在气泡左缘之外,否则这一针没打在行内空白上", bubble.left > 6.dp)
        tapAbsolute(6.dp, bubble.centreY())
        val cleared = selectionCleared()
        println("PT-R2 empty-side tap -> selectionCleared=$cleared (现网期望 false)")
        assertFalse("现网:手势只在气泡本体上,行内空白无回调", cleared)
    }
}
