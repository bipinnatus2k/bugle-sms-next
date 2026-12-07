package dev.bipinnatus.messaging.feature.conversationlist

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Description
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import androidx.paging.compose.collectAsLazyPagingItems
import com.github.takahirom.roborazzi.RobolectricDeviceQualifiers
import com.github.takahirom.roborazzi.captureRoboImage
import dev.bipinnatus.messaging.core.chatui.ChatBubble
import dev.bipinnatus.messaging.core.chatui.ChatBubbleCluster
import dev.bipinnatus.messaging.core.chatui.ChatComposerBar
import dev.bipinnatus.messaging.core.chatui.ChatComposerSim
import dev.bipinnatus.messaging.core.designsystem.BugleTheme
import dev.bipinnatus.messaging.core.domain.ArchiveMode
import dev.bipinnatus.messaging.core.domain.ConversationListItem
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

// README 宣传图录制(ticket screenshot-testing 的第 4 轨;GrapheneOS 式多屏横排)。
//
// **与金标准轨的区别**:本类不是防漂移的 verify 面——产出物直接进仓库
// `docs/assets/marketing/` 由 README 引用,regression 由人眼在 diff 里看。输出路径
// 固定常量;`recordRoborazziDebug` 重录后 README 无需改图名。
//
// 确定性三锁与金标准轨一致:BugleTheme(darkTheme=false, dynamicColor=false)、
// Pixel7 qualifiers、固定 timestamp 常量(AGENTS.md 墙钟 gotcha)。
//
// 内容面:① 会话列表 = 真 ConversationListScreen(8 行,覆盖未读/草稿+失败徽标/
// 群发 AvatarStack);② 气泡会话 = :core:chatui 的 ChatBubble/ChatComposerBar 组件
// 拼装(收/发/聚簇/附件/双卡;ConversationScreen 绑 VM,不可直接装配——组件级拼装
// 与 conversationlist 官方轨的策略一致)。依赖边界:本模块不可依赖 :feature:search
// (hygiene T2.2),搜索屏不进宣传集。
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = RobolectricDeviceQualifiers.Pixel7)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MarketingScreenshotsRoborazziTest {

    @get:Rule
    val composeRule = createComposeRule()

    /** 固定时刻(2023-11-14T22:13:20Z):日期标签确定性,见类头注。 */
    private val fixedTimestamp = 1_700_000_000_000L

    /** 输出目录(仓库根相对;Roborazzi 按模块 cwd 解析,`../..` 上到仓库根)。 */
    private fun marketingPath(name: String) = "../../docs/assets/marketing/$name"

    /**
     * 宣传列表 fixture(6 行):未读两条、草稿一条、失败+草稿一条、群发一条、
     * 已读普通两条——行态覆盖面优先,时间戳全部锚 [fixedTimestamp] 派生。
     */
    private fun marketingListItems(): List<ConversationListItem> = listOf(
        ConversationListItem(
            id = "1",
            name = "Alice",
            snippetText = "See you at 7 then!",
            timestamp = fixedTimestamp,
            isRead = false,
            participantCount = 1,
        ),
        ConversationListItem(
            id = "2",
            name = "Design crew",
            snippetText = "Carol: mockups are up",
            timestamp = fixedTimestamp - 60_000L,
            isRead = false,
            participantCount = 4,
        ),
        ConversationListItem(
            id = "3",
            name = "Bob",
            snippetText = "Draft: still on for Friday",
            showDraft = true,
            draftSnippetText = "still on for Friday",
            timestamp = fixedTimestamp - 120_000L,
            isRead = true,
            participantCount = 1,
        ),
        ConversationListItem(
            id = "4",
            name = "Carol",
            snippetText = "The photos from yesterday",
            timestamp = fixedTimestamp - 3_600_000L,
            isRead = true,
            participantCount = 1,
        ),
        ConversationListItem(
            id = "5",
            name = "Dave",
            snippetText = "",
            showDraft = true,
            draftSnippetText = "unsent",
            timestamp = fixedTimestamp - 86_400_000L,
            isRead = false,
            messageStatus = 8, // OUTGOING_FAILED → 错误徽标
            participantCount = 1,
        ),
        ConversationListItem(
            id = "6",
            name = "Frank",
            snippetText = "Got it, thanks",
            timestamp = fixedTimestamp - 90_000_000L,
            isRead = true,
            participantCount = 1,
        ),
    )

    @Test
    fun captureConversationList() {
        composeRule.setContent {
            BugleTheme(darkTheme = false, dynamicColor = false) {
                val listItems = marketingListItems()
                    .let { staticPagedFlow(it) }
                    .collectAsLazyPagingItems()
                Surface(color = MaterialTheme.colorScheme.surface) {
                    ConversationListScreen(
                        state = ConversationListUiState(),
                        listItems = listItems,
                        archiveMode = ArchiveMode.ACTIVE,
                        onConversationClick = {},
                        onCreateConversation = {},
                        onBack = {},
                        onToggleSelection = { _, _, _ -> },
                        onArchiveSelection = {},
                        onDeleteSelection = {},
                        onClearSelection = {},
                        onSwipeArchive = {},
                        onSwipeDelete = { _, _ -> },
                        snackbarHostState = SnackbarHostState(),
                    )
                }
            }
        }
        composeRule.waitForIdle()
        composeRule.onRoot().captureRoboImage(marketingPath("conversations.png"))
    }

    @Test
    fun captureConversationBubbles() {
        composeRule.setContent {
            BugleTheme(darkTheme = false, dynamicColor = false) {
                Column(modifier = Modifier.fillMaxSize()) {
                    Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                        Column(modifier = Modifier.fillMaxWidth().padding(8.dp)) {
                            IncomingBubble(
                                text = "Hey! Are we still meeting tomorrow?",
                                footer = "10:24",
                                cluster = ChatBubbleCluster.Top,
                            )
                            IncomingBubble(
                                text = "I booked the usual place",
                                cluster = ChatBubbleCluster.Bottom,
                                footer = null,
                            )
                            OutgoingBubble(
                                text = "Yes! Here's the menu I mentioned",
                                footer = "10:26 · SIM 1",
                                cluster = ChatBubbleCluster.Isolated,
                            )
                            IncomingBubble(
                                text = "Perfect, see you there",
                                footer = "10:27 · Read",
                                cluster = ChatBubbleCluster.Isolated,
                            )
                        }
                    }
                    ChatComposerBar(
                        text = "",
                        onTextChange = {},
                        onSend = {},
                        onAttach = {},
                        panelExpanded = false,
                        enabled = true,
                        sendEnabled = false,
                        placeholder = "Text message",
                        attachLabel = "Add attachment",
                        sendLabel = "Send",
                        attachIcon = Icons.Default.Add,
                        sendIcon = Icons.AutoMirrored.Filled.Send,
                        attachments = emptyList(),
                        onRemoveAttachment = {},
                        removeAttachmentLabel = "Remove attachment",
                        attachmentTypeIcon = Icons.Filled.Description,
                        attachmentRemoveIcon = Icons.Default.Close,
                        sims = listOf(
                            ChatComposerSim(id = "0", label = "SIM 1"),
                            ChatComposerSim(id = "1", label = "SIM 2"),
                        ),
                        selectedSimLabel = "SIM 1",
                    )
                }
            }
        }
        composeRule.waitForIdle()
        composeRule.onRoot().captureRoboImage(marketingPath("conversation.png"))
    }

    @Composable
    private fun IncomingBubble(text: String, footer: String?, cluster: ChatBubbleCluster) {
        ChatBubble(
            outgoing = false,
            onLongClick = {},
            cluster = cluster,
            footer = footer?.let { f -> { Text(f) } },
        ) {
            Text(text)
        }
    }

    @Composable
    private fun OutgoingBubble(text: String, footer: String?, cluster: ChatBubbleCluster) {
        ChatBubble(
            outgoing = true,
            onLongClick = {},
            cluster = cluster,
            footer = footer?.let { f -> { Text(f) } },
        ) {
            Text(text)
        }
    }
}
