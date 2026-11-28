package dev.bipinnatus.messaging.feature.conversation

import androidx.activity.ComponentActivity
import androidx.compose.foundation.IndicationNodeFactory
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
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
import dev.bipinnatus.messaging.core.domain.MessageAttachment
import dev.bipinnatus.messaging.core.domain.MessageRepository
import dev.bipinnatus.messaging.core.domain.MessageState
import dev.bipinnatus.messaging.core.domain.OutgoingMessage
import dev.bipinnatus.messaging.core.domain.Participant
import dev.bipinnatus.messaging.core.domain.Protocol
import dev.bipinnatus.messaging.core.domain.SelfSubscription
import dev.bipinnatus.messaging.core.domain.SpamMessage
import dev.bipinnatus.messaging.core.domain.SpamboxRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * 规格 ③ §10.4(T13–T21):气泡手势矩阵的产品可见面 + SIM/meta 区段真值表 + 聚簇调用点。
 *
 * 与冒烟文件的分工:那边锁"进选择模式之后的世界"(§10.3 只改了进门方式),这边锁
 * **进门本身**(长按 → 浮层 → 项)与**气泡几何之外的 meta**(D7/D12 今天零覆盖)。
 * 串取 en 值(Robolectric 默认 locale = en;zh 值见 §8.3)。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ConversationBubbleGestureTest {

    // Android 版 rule:R9 的返回键语义经宿主 Activity 的 OnBackPressedDispatcher 派发,
    // 需要 `.activity` 句柄(createComposeRule 的 ComposeContentTestRule 不暴露)。
    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val noMediaPicker: MediaPickerPanelSlot = { _, _, _, _, _, _ -> }

    /** 会话 + 消息两面的内存替身(仓库既有惯例:每个测试文件自带 private 同款)。 */
    private class FakeRepos : ConversationRepository, MessageRepository, SpamboxRepository {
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

        override suspend fun readMessageStreamOrder(
            conversationId: String,
        ): List<dev.bipinnatus.messaging.core.domain.MessageStreamOrder> = emptyList()

        override fun observeMessagesPaged(conversationId: String): Flow<PagingData<Message>> =
            staticPagedFlow(messagesFlow.value)

        override fun observeMessages(conversationId: String): Flow<List<Message>> = messagesFlow

        override fun observeDraft(conversationId: String): Flow<Draft?> = flowOf(null)

        override fun observeConversationTitle(conversationId: String): Flow<String?> = titleFlow

        override fun observeActiveSelfSubscriptions(): Flow<List<SelfSubscription>> = selfSubIds

        override fun observeConversationParticipants(conversationId: String): Flow<List<Participant>> = participantsFlow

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
        override suspend fun sendMessageToRecipients(
            recipientsJoined: String,
            body: String,
            subject: String?,
            subId: Int,
        ) = Unit

        override suspend fun saveDraft(conversationId: String, text: String) = Unit

        // u8:浮层删除回调的落点面(确认框后逐条入队)。
        val deletedMessages = mutableListOf<String>()
        override suspend fun deleteMessage(messageId: String) {
            deletedMessages += messageId
        }
        override suspend fun resendMessage(messageId: String) = Unit
        override suspend fun redownloadMms(messageId: String) = Unit

        // 补接口新成员(u10 SpamboxRepository)。
        override fun observeSpamMessages(): Flow<List<SpamMessage>> = flowOf(emptyList())
        override suspend fun markNotSpam(messageId: String, allowSender: Boolean) = Unit
        override suspend fun markAsSpam(messageId: String, blockSender: Boolean) = Unit
        override suspend fun deleteSpamMessage(messageId: String) = Unit
    }

    /**
     * 空涟漪宿主(Robolectric 4.17 软渲染下涟漪层重绘矢量会在 DrawCache 的
     * Bitmap.createBitmap 返回 null 而崩;关涟漪不改被测的手势/回调语义)。
     */
    private val NoRipple = object : IndicationNodeFactory {
        override fun create(interactionSource: InteractionSource): DelegatableNode =
            object : Modifier.Node() {}

        override fun hashCode(): Int = javaClass.hashCode()
        override fun equals(other: Any?): Boolean = other === this
    }

    private fun setContentScreen(
        repos: FakeRepos,
        onOpenAttachment: (uri: String, contentType: String) -> Unit = { _, _ -> },
        // u8:浮层转发回调捕获面(单条 = 单元素列表)。
        onForwardMessages: (List<Message>) -> Unit = {},
    ) {
        composeRule.setContent {
            CompositionLocalProvider(LocalIndication provides NoRipple) {
                val viewModel = ConversationViewModel(
                    conversationRepository = repos,
                    messageRepository = repos,
                    spamboxRepository = repos,
                    conversationId = "conv-gesture",
                )
                ConversationScreen(
                    viewModel = viewModel,
                    onBack = {},
                    onOpenAttachment = onOpenAttachment,
                    onForwardMessages = onForwardMessages,
                    mediaPickerPanel = noMediaPicker,
                )
            }
        }
    }

    private fun message(
        id: String,
        state: MessageState,
        text: String?,
        at: Long = System.currentTimeMillis(),
        selfId: String? = null,
        senderParticipantId: String? = null,
        attachments: List<MessageAttachment> = emptyList(),
    ) = Message(
        id = id,
        conversationId = "conv-gesture",
        senderParticipantId = senderParticipantId,
        selfId = selfId,
        state = state,
        protocol = Protocol.SMS,
        text = text,
        sentTimestamp = at,
        receivedTimestamp = at,
        attachments = attachments,
    )

    /** D2 的唯一进门形状:真实触摸长按 → 浮层 → 点首项「多选」。 */
    private fun longPress(text: String) {
        composeRule.onNodeWithText(text).performTouchInput { longClick() }
        composeRule.waitForIdle()
    }

    private fun longPressThenSelect(text: String) {
        longPress(text)
        composeRule.onNodeWithText("Select").performClick()
    }

    // ------------------------------------------------------------------ T13–T16 浮层本体

    /**
     * T13/W1:长按气泡**不再**直接进多选,而是弹出动作浮层(u8 后 = 多选/复制文字/
     * 转发/查看详情/删除五条);`"1 selected"` 不存在是这一条的全部意义(旧形状在这里
     * 会直接进选择模式)。
     */
    @Test
    fun longPressOpensActionOverlay_withoutEnteringSelection() {
        val repos = FakeRepos()
        repos.messagesFlow.value = listOf(
            message("1", MessageState.INCOMING_COMPLETE, text = "hello"),
        )
        setContentScreen(repos)
        longPress("hello")
        composeRule.onNodeWithText("Select").assertExists()
        composeRule.onNodeWithText("Copy text").assertExists()
        composeRule.onNodeWithText("1 selected").assertDoesNotExist()
    }

    /**
     * u8(2026-11-22 用户裁定,推翻 ③ D10):浮层动作集扩为五条——「转发/查看详情/删除」
     * 补回,可见性门控与选择顶栏同源;浮层「转发」经 onForwardMessages 报单条(单元素
     * 列表,顶栏批量与浮层单条共用桥侧合并)。
     */
    @Test
    fun overlayForwardItem_reportsSingleMessage_viaForwardMessages() {
        val repos = FakeRepos()
        repos.messagesFlow.value = listOf(
            message("1", MessageState.INCOMING_COMPLETE, text = "hello"),
        )
        var forwarded: List<Message>? = null
        setContentScreen(repos, onForwardMessages = { forwarded = it })
        longPress("hello")
        composeRule.onNodeWithText("Forward").assertExists()
        composeRule.onNodeWithText("View details").assertExists()
        composeRule.onNodeWithText("Delete").assertExists()
        composeRule.onNodeWithText("Forward").performClick()
        composeRule.runOnUiThread {
            assertEquals(listOf("1"), forwarded?.map { it.id })
        }
    }

    /** u8:失败出向不可转发(canForwardMessage 门控与顶栏同源)→ 浮层无「转发」项。 */
    @Test
    fun overlayFailedOutgoing_hidesForward_keepsDetailsAndDelete() {
        val repos = FakeRepos()
        repos.messagesFlow.value = listOf(
            message("1", MessageState.OUTGOING_FAILED, text = "boom"),
        )
        setContentScreen(repos)
        longPress("boom")
        composeRule.onNodeWithText("Forward").assertDoesNotExist()
        composeRule.onNodeWithText("View details").assertExists()
        composeRule.onNodeWithText("Delete").assertExists()
    }

    /** u8:浮层「删除」= 确认框 → 确认后逐条入队(复用屏级 deleteCandidates 面)。 */
    @Test
    fun overlayDeleteItem_opensConfirmation_andDeletesOnConfirm() {
        val repos = FakeRepos()
        repos.messagesFlow.value = listOf(
            message("1", MessageState.INCOMING_COMPLETE, text = "hello"),
        )
        setContentScreen(repos)
        longPress("hello")
        composeRule.onNodeWithText("Delete").performClick()
        composeRule.onNodeWithText("Delete this message?").assertExists()
        composeRule.onNodeWithText("Delete").performClick()
        composeRule.runOnUiThread {
            assertEquals(listOf("1"), repos.deletedMessages)
        }
    }

    /** u8:浮层「查看详情」= 详情对话框(复用屏级 detailsMessage 面)。 */
    @Test
    fun overlayDetailsItem_opensDetailsDialog() {
        val repos = FakeRepos()
        repos.messagesFlow.value = listOf(
            message("1", MessageState.INCOMING_COMPLETE, text = "hello"),
        )
        setContentScreen(repos)
        longPress("hello")
        composeRule.onNodeWithText("View details").performClick()
        composeRule.onNodeWithText("Message details").assertExists()
    }

    /** T14/D10:浮层首项「多选」= 选择模式的唯一入口(长按本身不再兼任)。 */
    @Test
    fun overlaySelectItem_entersSelectionMode() {
        val repos = FakeRepos()
        repos.messagesFlow.value = listOf(
            message("1", MessageState.INCOMING_COMPLETE, text = "hello"),
        )
        setContentScreen(repos)
        longPressThenSelect("hello")
        composeRule.onNodeWithText("1 selected").assertExists()
    }

    /**
     * R9(2026-10-26 真机反馈修订,③草案 §11):选择态按返回 = **先清选中**,再按才退出。
     *
     * 注入面 = 真实返回键派发(测试宿主 Activity 的 OnBackPressedDispatcher,onBackPressed()
     * 走启用的 BackHandler)——比语义函数化更接近真机的那一按;若未来 dispatcher 在
     * Robolectric 无脸,退路 = 把清选逻辑函数化打桩(真机复核条款登记在 ③草案 §11)。
     */
    @Test
    fun backPressInSelectionMode_clearsSelectionBeforeExiting() {
        val repos = FakeRepos()
        repos.messagesFlow.value = listOf(
            message("1", MessageState.INCOMING_COMPLETE, text = "hello"),
        )
        setContentScreen(repos)
        longPressThenSelect("hello")
        composeRule.onNodeWithText("1 selected").assertExists()

        composeRule.activity.onBackPressedDispatcher.onBackPressed()
        composeRule.waitForIdle()

        // 第一按 = 清选中:选择顶栏消失,屏还在(消息仍可命中)——不是退出。
        composeRule.onNodeWithText("1 selected").assertDoesNotExist()
        composeRule.onNodeWithText("hello").assertExists()
    }

    /**
     * ③草案 §4.5 预览内容脸(R7 真机反馈修订,③草案 §11):预览正文可命中(正文 = 列表行 +
     * 预览副本共 2 份),且外部 meta 说明件也是**两处各一份**(R7:预览气泡下方渲染与列表行
     * 同款的小件——旧"页脚不出现"的锁被 R7 推翻)。
     */
    @Test
    fun overlayPreviewShowsBodyCopy_withTheSameExternalCaptionAsTheRow() {
        val repos = FakeRepos()
        repos.messagesFlow.value = listOf(
            message("1", MessageState.INCOMING_COMPLETE, text = "hello"),
        )
        setContentScreen(repos)
        longPress("hello")
        composeRule.onAllNodesWithText("hello").assertCountEquals(2)
        composeRule.onAllNodesWithText("Now").assertCountEquals(2)
    }

    /**
     * R6(2026-10-26 真机反馈修订,③草案 §11):预览正文包 `SelectionContainer`——选择容器
     * 只在预览正文上(列表行正文留裸,D1:选择容器在场时长按到不了指针栈)。
     *
     * **语义面测试**:Robolectric 里长按选择会触发 magnifier 原生炸(③ §6 探针 PT-A1…A7、
     * AGENTS 坑),不走手势长按;观测脸 = 容器自身的 tag(foundation 1.12.1 的
     * SelectionContainer 不往语义树写 SetSelection 动作,源码核对过);真机复核条款登记在
     * ③草案 §11。
     */
    @Test
    fun previewBodyCarriesTheSelectionContainer_whileTheRowBodyStaysBare() {
        val repos = FakeRepos()
        repos.messagesFlow.value = listOf(
            message("1", MessageState.INCOMING_COMPLETE, text = "hello"),
        )
        setContentScreen(repos)
        longPress("hello")

        composeRule.onAllNodesWithTag("message_preview_selection_container", useUnmergedTree = true)
            .assertCountEquals(1)
        composeRule.onAllNodesWithText("hello").assertCountEquals(2)
    }

    /**
     * T15/D11:浮层次项写剪贴板,且**点项即关**(`onClick` 里先落 `overlayOpen = false`)。
     * 关闭只有这一条可测路径——点外部没有任何测试面(§3.3 b4/b5、§3.6 h10)。
     */
    @Test
    fun overlayCopyItem_writesClipboard_andClosesOverlay() {
        val repos = FakeRepos()
        repos.messagesFlow.value = listOf(
            message("1", MessageState.INCOMING_COMPLETE, text = "hello"),
        )
        setContentScreen(repos)
        longPress("hello")
        composeRule.onNodeWithText("Copy text").performClick()
        composeRule.waitForIdle()
        val clipboard = org.robolectric.RuntimeEnvironment.getApplication()
            .getSystemService(android.content.ClipboardManager::class.java)
        composeRule.runOnUiThread {
            assertEquals("hello", clipboard.primaryClip?.getItemAt(0)?.text?.toString())
        }
        composeRule.onNodeWithText("Copy text").assertDoesNotExist()
        composeRule.onNodeWithText("Select").assertDoesNotExist()
    }

    /**
     * T16/§8.1:多选态下长按 = 翻选,**任何行的浮层都不弹**(`expanded = overlayOpen &&
     * !selectionMode` 的半边)。
     *
     * 形状要点:浮层的开合标记是**行局部**的(D5),而且点外部永远不会触发
     * `onDismissRequest`(§3.3 b4/b5、§3.6 h10 实测),所以两行可以同时开着——这正是
     * `!selectionMode` 那一半存在的理由。只在"进多选之后才长按"的形状里,overlayOpen
     * 从来没被置起来,去掉 `&& !selectionMode` 也测不出(实测:那一版这里全绿),
     * 所以必须先进多选、再让**另一行**的浮项还在屏上。
     */
    @Test
    fun longPressInSelectionMode_toggles_andKeepsEveryRowOverlayClosed() {
        val repos = FakeRepos()
        repos.messagesFlow.value = listOf(
            message("3", MessageState.INCOMING_COMPLETE, text = "third"),
            message("2", MessageState.INCOMING_COMPLETE, text = "second"),
            message("1", MessageState.INCOMING_COMPLETE, text = "first"),
        )
        setContentScreen(repos)
        // 两行同时开着浮层:行局部标记 + 没有点外关闭 = 两组动作项。
        longPress("first")
        longPress("second")
        composeRule.onAllNodesWithText("Select").assertCountEquals(2)
        // 从其中一组进多选;"[0]" 属于哪一行不重要,计数与后面的翻选都不依赖它。
        composeRule.onAllNodesWithText("Select")[0].performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("1 selected").assertExists()
        // 半边锁:多选态下任何行的浮层项都不在(去掉 !selectionMode 后这里剩一组)。
        composeRule.onAllNodesWithText("Select").assertCountEquals(0)
        composeRule.onAllNodesWithText("Copy text").assertCountEquals(0)
        // 另一半:长按第三条(必然未选中)= 翻选,而不是弹浮层。
        longPress("third")
        composeRule.onNodeWithText("2 selected").assertExists()
    }

    // ---------------------------------------------------------------- T17–T18 附件位(D6)

    /**
     * T17/D6:非图片附件行自己也能弹浮层——槽位的 `combinedClickable` 必须把长按
     * **转传**给气泡(gotcha 10:嵌套 plain clickable 会把父级长按吞成自己的点击)。
     * 选非图片槽:它不依赖 Coil 装载。
     */
    @Test
    fun longPressOnAttachmentRow_opensOverlay() {
        val repos = FakeRepos()
        repos.messagesFlow.value = listOf(
            message(
                "1",
                MessageState.INCOMING_COMPLETE,
                text = "note",
                attachments = listOf(MessageAttachment("content://scratch/report.pdf", "application/pdf")),
            ),
        )
        setContentScreen(repos)
        longPress("Attachment: application/pdf")
        composeRule.onNodeWithText("Select").assertExists()
    }

    /**
     * T18/W3(现网缺陷修法):多选态下点附件 = 翻选,**不**开大图。
     * 去掉 `onAttachmentTap` 的 `selectionMode` 分支后,计数不涨且 [opened] 多一条。
     */
    @Test
    fun attachmentTapInSelectionMode_toggles_andDoesNotOpenViewer() {
        val repos = FakeRepos()
        repos.messagesFlow.value = listOf(
            message(
                "2",
                MessageState.INCOMING_COMPLETE,
                text = "file",
                attachments = listOf(MessageAttachment("content://scratch/report.pdf", "application/pdf")),
            ),
            message("1", MessageState.INCOMING_COMPLETE, text = "note"),
        )
        val opened = mutableListOf<String>()
        setContentScreen(repos, onOpenAttachment = { uri, _ -> opened += uri })
        longPressThenSelect("note")
        composeRule.onNodeWithText("Attachment: application/pdf").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("2 selected").assertExists()
        composeRule.runOnUiThread { assertEquals(emptyList<String>(), opened) }
    }

    // ------------------------------------------------------- T19 SIM/meta 真值表(D12/G-H)

    /**
     * T19:一次挂屏、状态驱动走完四格。
     *  - ①单卡 → 卡号不存在、时间存在;
     *  - ②多卡 + 入向 + 有名 → `"to 乙卡"`;
     *  - ③多卡 + 出向 + 有名 → `"乙卡"`(不带 `"to "`);
     *  - ④多卡 + 空订阅名 → 卡号不存在(连 `"to "` 这种空占位也不许出现)。
     *
     * ②③在同一状态里同时成立:列表里两条消息一进一出、同 selfId,`sameCluster` 的
     * 方向半边让两条都成 `Isolated`,于是两格各打一条 meta 行。
     *
     * 卡名用 `"乙卡"` 而**不**用规格示例的 `"卡一"`:多卡态顶下的 SimSelectorRow 会把
     * 订阅名渲染成 chip,而 chip 取 [SelfSubscription.displayName]、气泡卡号取会话 self
     * 参与者的 `subscriptionName`,是两条不同的流;两条同名会让 `onNodeWithText` 撞两个节点。
     */
    @Test
    fun simMetaTruthTable_singleVsMultiSim_andNamedSelfParticipant() {
        val repos = FakeRepos()
        repos.messagesFlow.value = listOf(
            message(
                "2",
                MessageState.OUTGOING_COMPLETE,
                text = "outbound",
                selfId = "3",
                senderParticipantId = "7",
            ),
            message(
                "1",
                MessageState.INCOMING_COMPLETE,
                text = "inbound",
                selfId = "3",
                senderParticipantId = "7",
            ),
        )
        setContentScreen(repos)
        // ① 单卡(活动订阅 0..1 条):没有卡号,时间行照常。
        composeRule.runOnUiThread { repos.selfSubIds.value = listOf(SelfSubscription(2, "主卡")) }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("to 乙卡").assertDoesNotExist()
        composeRule.onNodeWithText("乙卡").assertDoesNotExist()
        composeRule.onAllNodesWithText("Now").assertCountEquals(2)
        // ② + ③ 多卡 + self 参与者有名:入向带 "to " 前缀,出向裸卡名。
        composeRule.runOnUiThread {
            repos.selfSubIds.value = listOf(
                SelfSubscription(2, "主卡"),
                SelfSubscription(5, "副卡"),
            )
            repos.selfParticipantsFlow.value = listOf(
                Participant(
                    id = "3",
                    normalizedDestination = "+1555self",
                    subscriptionId = 2,
                    subscriptionName = "乙卡",
                ),
            )
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("to 乙卡").assertExists()
        composeRule.onNodeWithText("乙卡").assertExists()
        // ④ 订阅名为空:takeUnless { isEmpty() } 把整段卡号收成 null。
        composeRule.runOnUiThread {
            repos.selfParticipantsFlow.value = listOf(
                Participant(
                    id = "3",
                    normalizedDestination = "+1555self",
                    subscriptionId = 2,
                    subscriptionName = "",
                ),
            )
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("乙卡").assertDoesNotExist()
        composeRule.onNodeWithText("to ").assertDoesNotExist()
        composeRule.onAllNodesWithText("Now").assertCountEquals(2)
    }

    // ------------------------------------------------------------------ T20–T21 聚簇半边

    /**
     * T20/D7 调用点:同簇两条(同发件人、同方向、同 selfId、相差 0 毫秒)里
     * **上面**那条(index + 1,reverseLayout 的较旧一侧)meta 整段不显示,下面那条显示。
     *
     * 时间戳取同一个值,是为了让"两条同属一日"与 [System.currentTimeMillis] 的漂移无关:
     * 跨午夜的假阳性窗口本来是"簇窗 60 秒",对齐后宽度归零(Robolectric 的
     * `System.currentTimeMillis()` 是真实墙钟,`mainClock.advanceTimeBy` 与
     * `ShadowSystemClock.advanceBy` 都不移动它,没法把 now 钉到午夜)。
     *
     * 方向性靠 `getBoundsInRoot` 的 y 轴:浮在上面的正文 < 下面的正文 < 唯一那份时间行。
     * 把 `showsMeta` 改成 `!tightTop` 后那份时间行跑到上面那条,最后一条断言即红;
     * 把 meta 改成恒显示则计数红。
     */
    @Test
    fun clusteredPair_hidesMetaOnUpperRow_only() {
        val repos = FakeRepos()
        val at = System.currentTimeMillis()
        repos.messagesFlow.value = listOf(
            // index 0 = 视觉下方(最新),index 1 = 视觉上方(较旧)。
            message("2", MessageState.INCOMING_COMPLETE, text = "lower-body", at = at, senderParticipantId = "7"),
            message("1", MessageState.INCOMING_COMPLETE, text = "upper-body", at = at, senderParticipantId = "7"),
        )
        setContentScreen(repos)
        composeRule.onNodeWithText("upper-body").assertExists()
        composeRule.onNodeWithText("lower-body").assertExists()
        // 整段:两条里只有一份 meta。
        composeRule.onAllNodesWithText("Now").assertCountEquals(1)
        // 取叶子正文:合并语义下气泡容器把两条 Text 收进同一节点,三条查询会返回同一个
        // 矩形(实测 meta == lower == DpRect(8,180,35,268)),`useUnmergedTree` 才量得到各自的位置。
        val upper = composeRule.onNodeWithText("upper-body", useUnmergedTree = true).getBoundsInRoot()
        val lower = composeRule.onNodeWithText("lower-body", useUnmergedTree = true).getBoundsInRoot()
        val meta = composeRule.onNodeWithText("Now", useUnmergedTree = true).getBoundsInRoot()
        // 视觉轴:上行的正文在上,下行正文其次,那份 meta 落在下行正文之下 = 属于下行。
        assertTrue("reverseLayout 方向前提:upper=$upper lower=$lower", upper.top < lower.top)
        assertTrue("meta 应属于下面那条:meta=$meta lower=$lower upper=$upper", meta.top > lower.top)
    }

    /**
     * T21/§8.5 的 null 侧:同发件人、相差正好 60 秒(仍在簇窗内)的两条被**日期分隔行**
     * 隔开 → 邻居窥视取到 DateSeparator,`as? MessageRow` = null → 两条都是 `Isolated`,
     * meta 都显示。若窥视绕过行模型(按消息下标算邻居),这里只会剩一份卡号。
     *
     * 时间戳锚在本地午夜两侧(而不是 `now` 的两侧),让跨日判定与测试运行时刻无关。
     */
    @Test
    fun dateSeparatorBreaksCluster_andBothRowsShowMeta() {
        val zone = java.time.ZoneId.systemDefault()
        val midnight = java.time.LocalDate.now().atStartOfDay(zone).toInstant().toEpochMilli()
        val repos = FakeRepos()
        repos.selfSubIds.value = listOf(
            SelfSubscription(2, "主卡"),
            SelfSubscription(5, "副卡"),
        )
        repos.selfParticipantsFlow.value = listOf(
            Participant(
                id = "3",
                normalizedDestination = "+1555self",
                subscriptionId = 2,
                subscriptionName = "乙卡",
            ),
        )
        repos.messagesFlow.value = listOf(
            message(
                "2",
                MessageState.INCOMING_COMPLETE,
                text = "today",
                at = midnight + 30_000,
                selfId = "3",
                senderParticipantId = "7",
            ),
            message(
                "1",
                MessageState.INCOMING_COMPLETE,
                text = "yesterday",
                at = midnight - 30_000,
                selfId = "3",
                senderParticipantId = "7",
            ),
        )
        setContentScreen(repos)
        // 分隔行确实在。这里不能数个数:最旧一组尾部也补一条头部分隔(deriveConversationRows
        // 的 after == null 分支),两条消息跨日时共 2 条;而标签按"整 24 小时数天数"
        // (numberOfDaysPassed),所以午夜前 30 秒那条仍写作 "Today"(既有语义,非本票引入)。
        composeRule.onAllNodesWithTag("conversation_date_separator").onFirst().assertExists()
        composeRule.onNodeWithText("today").assertExists()
        composeRule.onNodeWithText("yesterday").assertExists()
        composeRule.onAllNodesWithText("to 乙卡").assertCountEquals(2)
    }
}
