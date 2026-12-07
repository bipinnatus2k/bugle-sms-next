package dev.bipinnatus.messaging.feature.conversationlist

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.rounded.SignalCellular4Bar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.paging.compose.collectAsLazyPagingItems
import com.github.takahirom.roborazzi.RobolectricDeviceQualifiers
import com.github.takahirom.roborazzi.captureRoboImage
import dev.bipinnatus.messaging.core.chatui.ChatBubble
import dev.bipinnatus.messaging.core.chatui.ChatBubbleCluster
import dev.bipinnatus.messaging.core.chatui.ChatComposerBar
import dev.bipinnatus.messaging.core.chatui.ChatComposerSim
import dev.bipinnatus.messaging.core.chatui.showsMeta
import dev.bipinnatus.messaging.core.designsystem.BugleTheme
import dev.bipinnatus.messaging.core.designsystem.MessagingBubble
import dev.bipinnatus.messaging.core.domain.ArchiveMode
import dev.bipinnatus.messaging.core.domain.ConversationListItem
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.LocalTime
import java.time.format.DateTimeFormatter

// README 宣传图录制(ticket screenshot-testing 的第 4 轨;GrapheneOS Messaging 的
// ReadmeScreenshots 手法复刻,git 源 D:/Project/kotlin/Messaging app/src/screenshotTest)。
//
// **与金标准轨的区别**:本类不是防漂移的 verify 面——产出物直接进仓库
// `docs/assets/marketing/` 由 README 引用,regression 由人眼在 diff 里看。
// `recordRoborazziDebug --tests "*MarketingScreenshotsRoborazziTest"` 重录后 README
// 无需改图名。类名含 RoborazziTest 后缀 = CI `-PciSkipScreenshotTracks` 的排除面。
//
// GrapheneOS 四要素(逐条对应):
//  1. **手绘系统栏**:layoutlib/Robolectric 不画系统栏——StatusBar(时钟/WiFi/信号/
//     电池胶囊)与手势条由本测试在内容之上手绘(GrapheneOS ReadmeSystemBars 同构);
//  2. **假 insets**:SideEffect 给 compose view 的 parent(View 级)塞
//     WindowInsetsCompat(statusBars=24dp / navigationBars=手势条),屏内容
//     edge-to-edge 后真屏自己让位——顶栏/底栏不再贴屏缘;
//  3. **真 scaffold 结构**:列表 = 真 ConversationListScreen(自带头部大标题/搜索/
//     FAB);会话 = m3 TopAppBar(真屏 ConversationTopBar 的同款结构) + 气泡列 +
//     composer,气泡聚簇/间距/语义按真屏调用点(③草案 §3.3 的 2dp/8dp 与
//     showsMeta 抑制);
//  4. **时钟锚定**:状态栏时钟用固定 LocalTime;消息 footer 时间是字面量——
//     不触墙钟(AGENTS.md 墙钟 gotcha)。
//
// 主题锁死(darkTheme=false + dynamicColor=false)与 Pixel7 qualifiers 同金标准轨。
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = RobolectricDeviceQualifiers.Pixel7)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MarketingScreenshotsRoborazziTest {

    @get:Rule
    val composeRule = createComposeRule()

    /** 输出目录(仓库根相对;Roborazzi 按模块 cwd 解析,`../..` 上到仓库根)。 */
    private fun marketingPath(name: String) = "../../docs/assets/marketing/$name"

    /** Pixel 系状态栏高度 24dp(420dpi 下 ~108px,GrapheneOS 常量同值)。 */
    private val statusBarHeight = 24.dp

    /** 手势导航条高度(GrapheneOS GESTURE_BAR 63px@420dpi ≈ 24dp 的手柄区)。 */
    private val gestureBarHeight = 20.dp

    /** 状态栏时钟(GrapheneOS 用场景时刻;这里固定清晨 10:09,与消息 footer 同场)。 */
    private val statusBarClock: LocalTime = LocalTime.of(10, 9)
    private val clockFormat = DateTimeFormatter.ofPattern("h:mm")

    /**
     * 电池数字样式(GrapheneOS BatteryLevelTextStyle 同构):显式行高居中——9sp 文本的
     * 默认行高把数字压向胶囊下缘,不修样式只靠 offset 修不平。
     */
    private val batteryLevelStyle = TextStyle(
        fontSize = 8.5.sp,
        fontWeight = FontWeight.Medium,
        lineHeight = 8.5.sp,
        lineHeightStyle = LineHeightStyle(
            alignment = LineHeightStyle.Alignment.Center,
            trim = LineHeightStyle.Trim.None,
        ),
    )

    @Test
    fun captureConversationList() {
        composeRule.setContent {
            BugleTheme(darkTheme = false, dynamicColor = false) {
                PhoneChrome(statusBarClock = statusBarClock) {
                    val listItems = marketingListItems()
                        .let { staticPagedFlow(it) }
                        .collectAsLazyPagingItems()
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
                PhoneChrome(statusBarClock = statusBarClock) {
                    ConversationScene()
                }
            }
        }
        composeRule.waitForIdle()
        composeRule.onRoot().captureRoboImage(marketingPath("conversation.png"))
    }

    /**
     * 手机 chrome(状态栏 + 手势条 + 假 insets)包住任意屏内容——GrapheneOS
     * ReadmeScreen/ReadmeSystemBars 的对应物:内容铺满,chrome 叠绘,insets 下行。
     */
    @Composable
    private fun PhoneChrome(statusBarClock: LocalTime, content: @Composable () -> Unit) {
        val composeView = LocalView.current
        val density = LocalDensity.current
        Box(modifier = Modifier.fillMaxSize()) {
            content()
            StatusBar(clock = statusBarClock, modifier = Modifier.align(Alignment.TopCenter))
            GestureHandle(modifier = Modifier.align(Alignment.BottomCenter))
        }
        // SideEffect 在内容 effects 安装完 Compose 的 insets 监听后执行;insets 塞给
        // compose view 的 View 级 parent(layoutlib/Robolectric 的宿主),屏内容的
        // TopAppBar/列表按真机语义让位。
        androidx.compose.runtime.SideEffect {
            fun px(dp: androidx.compose.ui.unit.Dp): Int = with(density) { dp.roundToPx() }
            val insets = WindowInsetsCompat.Builder()
                .setInsets(
                    WindowInsetsCompat.Type.statusBars(),
                    Insets.of(0, px(statusBarHeight), 0, 0),
                )
                .setInsets(
                    WindowInsetsCompat.Type.navigationBars(),
                    Insets.of(0, 0, 0, px(gestureBarHeight)),
                )
                .setVisible(WindowInsetsCompat.Type.systemBars(), true)
                .build()
            (composeView.parent as? android.view.View)?.let { host ->
                ViewCompat.setOnApplyWindowInsetsListener(host) { _, _ -> insets }
                ViewCompat.dispatchApplyWindowInsets(host, insets)
            }
        }
    }

    /** 状态栏:时钟(左)+ 信号/电池胶囊(右)——GrapheneOS StatusBar 同构。 */
    @Composable
    private fun StatusBar(clock: LocalTime, modifier: Modifier = Modifier) {
        val color = MaterialTheme.colorScheme.onSurface
        Row(
            modifier = modifier
                .fillMaxWidth()
                .height(statusBarHeight)
                .padding(horizontal = 24.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(text = clock.format(clockFormat), color = color, fontSize = 14.sp)
            Spacer(modifier = Modifier.weight(1f))
            Icon(
                imageVector = Icons.Rounded.SignalCellular4Bar,
                contentDescription = null,
                modifier = Modifier.size(14.dp),
                tint = color,
            )
            Spacer(modifier = Modifier.padding(start = 3.dp))
            BatteryCapsule(color = color)
        }
    }

    /** 电池胶囊(实心圆角矩形 + 数字)+ 尾端极片——GrapheneOS StatusBarBattery 同构。 */
    @Composable
    private fun BatteryCapsule(color: Color) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(width = 22.dp, height = 12.dp)
                    .background(color = color, shape = RoundedCornerShape(3.5.dp)),
                contentAlignment = Alignment.Center,
            ) {
                // 数字居中靠显式行高样式与微调偏移(GrapheneOS BatteryLevelTextStyle 同款:
                // 9sp 行内文本的基线天然偏下,不修就会贴胶囊下缘)。
                Text(
                    text = "100",
                    color = MaterialTheme.colorScheme.surface,
                    style = batteryLevelStyle,
                    modifier = Modifier.offset(y = (-0.5).dp),
                )
            }
            Box(
                modifier = Modifier
                    .padding(start = 1.dp)
                    .size(width = 1.5.dp, height = 5.dp)
                    .background(color = color, shape = RoundedCornerShape(topEnd = 1.dp, bottomEnd = 1.dp)),
            )
        }
    }

    /** 底部手势条(GrapheneOS GestureHandle 同构:居中圆角横条)。 */
    @Composable
    private fun GestureHandle(modifier: Modifier = Modifier) {
        Box(
            modifier = modifier.height(gestureBarHeight),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                modifier = Modifier
                    .size(width = 100.dp, height = 4.dp)
                    .background(color = MaterialTheme.colorScheme.onSurface, shape = CircleShape),
            )
        }
    }

    /**
     * 会话场景 = m3 TopAppBar(真屏 ConversationTopBar 同款结构:返回/标题/来电/溢出)
     * + 气泡列(reverseLayout 视觉:最新贴 composer)+ ChatComposerBar。
     * 气泡间距按真屏调用点:同簇 2dp、簇外 8dp(③草案 §3.3);meta 经 footer 槽
     * (R7),聚簇抑制按 showsMeta。
     */
    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    private fun ConversationScene() {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.surface),
        ) {
            ConversationTopBar(title = "Alice", subtitle = "2 participants")
            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                BubbleColumn(modifier = Modifier.align(Alignment.BottomStart))
            }
            ComposerBar()
        }
    }

    /** 真屏 ConversationTopBar 的同款结构(m3 TopAppBar:返回/双行标题/来电/溢出)。 */
    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    private fun ConversationTopBar(title: String, subtitle: String) {
        TopAppBar(
            title = {
                Column {
                    Text(text = title, style = MaterialTheme.typography.titleLarge)
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            },
            navigationIcon = {
                IconButton(onClick = {}) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null)
                }
            },
            actions = {
                IconButton(onClick = {}) {
                    Icon(Icons.Default.Call, contentDescription = null)
                }
                IconButton(onClick = {}) {
                    Icon(Icons.Default.MoreVert, contentDescription = null)
                }
            },
            colors = TopAppBarDefaults.topAppBarColors(
                containerColor = MaterialTheme.colorScheme.surface,
            ),
        )
    }

    /** 气泡列(视觉自上而下:旧 → 新;收发交替 + 一组两条聚簇)。 */
    @Composable
    private fun BubbleColumn(modifier: Modifier = Modifier) {
        Column(
            modifier = modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp),
        ) {
            Bubble(
                outgoing = false,
                text = "Hey! Are we still meeting tomorrow?",
                footer = "10:02",
                cluster = ChatBubbleCluster.Isolated,
                topGap = 8.dp,
            )
            Bubble(
                outgoing = true,
                text = "Yes! I booked the usual place",
                footer = "10:04 · Delivered",
                cluster = ChatBubbleCluster.Isolated,
                topGap = 8.dp,
            )
            Bubble(
                outgoing = false,
                text = "I'm bringing the trail map",
                footer = null,
                cluster = ChatBubbleCluster.Top,
                topGap = 8.dp,
            )
            Bubble(
                outgoing = false,
                text = "and the coffee setup ☕",
                footer = "10:07 · Alice",
                cluster = ChatBubbleCluster.Bottom,
                topGap = 2.dp,
            )
            Bubble(
                outgoing = true,
                text = "Perfect, see you there",
                footer = "10:09 · Delivered",
                cluster = ChatBubbleCluster.Isolated,
                topGap = 8.dp,
            )
            Spacer(modifier = Modifier.height(8.dp))
        }
    }

    /** 真屏 composer 的同款参数面(双卡选择器在场,选中 SIM 1)。 */
    @Composable
    private fun ComposerBar() {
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

    /** 真屏气泡行的对应物:满宽行 + 对齐侧气泡 + footer meta(showsMeta 抑制)。 */
    @Composable
    private fun Bubble(
        outgoing: Boolean,
        text: String,
        footer: String?,
        cluster: ChatBubbleCluster,
        topGap: androidx.compose.ui.unit.Dp,
    ) {
        Box(modifier = Modifier.fillMaxWidth().padding(top = topGap)) {
            ChatBubble(
                outgoing = outgoing,
                onLongClick = {},
                cluster = cluster,
                modifier = Modifier.align(if (outgoing) Alignment.CenterEnd else Alignment.CenterStart),
                footer = if (cluster.showsMeta && footer != null) {
                    { Text(footer) }
                } else {
                    null
                },
            ) {
                // 正文左右留白走 designsystem token(真屏 BubbleMessageSections 同款)。
                Text(
                    text = text,
                    modifier = Modifier.padding(horizontal = MessagingBubble.bodyPaddingH),
                )
            }
        }
    }

    /**
     * 宣传列表 fixture(6 行):未读两条、草稿一条、失败+草稿一条、群发一条、
     * 已读普通两条——行态覆盖面优先,时间戳全部锚 [FIXED_TIMESTAMP] 派生。
     */
    private fun marketingListItems(): List<ConversationListItem> = listOf(
        ConversationListItem(
            id = "1",
            name = "Alice",
            snippetText = "See you at 7 then!",
            timestamp = FIXED_TIMESTAMP,
            isRead = false,
            participantCount = 1,
        ),
        ConversationListItem(
            id = "2",
            name = "Design crew",
            snippetText = "Carol: mockups are up",
            timestamp = FIXED_TIMESTAMP - 60_000L,
            isRead = false,
            participantCount = 4,
        ),
        ConversationListItem(
            id = "3",
            name = "Bob",
            snippetText = "Draft: still on for Friday",
            showDraft = true,
            draftSnippetText = "still on for Friday",
            timestamp = FIXED_TIMESTAMP - 120_000L,
            isRead = true,
            participantCount = 1,
        ),
        ConversationListItem(
            id = "4",
            name = "Carol",
            snippetText = "The photos from yesterday",
            timestamp = FIXED_TIMESTAMP - 3_600_000L,
            isRead = true,
            participantCount = 1,
        ),
        ConversationListItem(
            id = "5",
            name = "Dave",
            snippetText = "",
            showDraft = true,
            draftSnippetText = "unsent",
            timestamp = FIXED_TIMESTAMP - 86_400_000L,
            isRead = false,
            messageStatus = 8, // OUTGOING_FAILED → 错误徽标
            participantCount = 1,
        ),
        ConversationListItem(
            id = "6",
            name = "Frank",
            snippetText = "Got it, thanks",
            timestamp = FIXED_TIMESTAMP - 90_000_000L,
            isRead = true,
            participantCount = 1,
        ),
    )

    private companion object {
        /** 固定时刻(2023-11-14T22:13:20Z):列表日期标签确定性(墙钟 gotcha)。 */
        const val FIXED_TIMESTAMP = 1_700_000_000_000L
    }
}
