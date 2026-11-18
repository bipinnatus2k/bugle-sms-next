package dev.bipinnatus.messaging.feature.conversationlist

import androidx.paging.compose.collectAsLazyPagingItems
import com.github.takahirom.roborazzi.RobolectricDeviceQualifiers
import com.github.takahirom.roborazzi.captureRoboImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import dev.bipinnatus.messaging.core.designsystem.BugleTheme
import dev.bipinnatus.messaging.core.domain.ArchiveMode
import dev.bipinnatus.messaging.core.domain.ConversationListItem
import androidx.compose.material3.SnackbarHostState
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

// ConversationListScreen 的 Roborazzi 截图测试(ticket screenshot-testing)。
//
// 屏是无状态纯函数(不涉 Hilt/Nav3,VM 语义由 ConversationListViewModelTest 裁判),
// 分页数据走 PagingTestHelpers.staticPagedFlow 替身 —— 与 ConversationListScreenTest
// 同一装配面,差异只有两处:主题锁死(darkTheme=false + dynamicColor=false,理由见
// :core:chatui ChatAvatarRoborazziTest 头注;该测试的裸 MaterialTheme 与真实渲染脱节)、
// qualifiers 锁 Pixel7(窗口尺寸进金标准图)。
//
// **timestamp 必须是固定常量**:时间标签对比"当下"求值,用 System.currentTimeMillis()
// 会让金标准图隔天假红(Robolectric 的 now 是真实墙钟,AGENTS.md gotcha)。固定过去
// 时刻渲染出固定的日期串,verify 跨天稳定。
//
// 整屏捕获走 onRoot():行布局/顶栏/搜索入口/FAB 一帧全锁;行的揭示态视觉由
// :core:chatui 的 ChatSwipeToRevealRoborazziTest 分工。
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = RobolectricDeviceQualifiers.Pixel7)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ConversationListScreenRoborazziTest {

    @get:Rule
    val composeRule = createComposeRule()

    /** 固定时刻(2023-11-14T22:13:20Z):日期标签确定性,见类头注。 */
    private val fixedTimestamp = 1_700_000_000_000L

    private val alice = ConversationListItem(
        id = "1",
        name = "Alice",
        snippetText = "hello there",
        timestamp = fixedTimestamp,
        isRead = true,
        participantCount = 1,
    )

    private val bob = ConversationListItem(
        id = "2",
        name = "Bob",
        showDraft = true,
        draftSnippetText = "unfinished",
        timestamp = fixedTimestamp,
        isRead = false,
        messageStatus = 8, // OUTGOING_FAILED → 错误徽标
    )

    private val carol = ConversationListItem(
        id = "3",
        name = "Carol",
        snippetText = "not read yet",
        timestamp = fixedTimestamp,
        isRead = false,
    )

    @Test
    fun captureListScreen() {
        composeRule.setContent {
            BugleTheme(darkTheme = false, dynamicColor = false) {
                val listItems = staticPagedFlow(listOf(alice, bob, carol)).collectAsLazyPagingItems()
                ConversationListScreen(
                    state = ConversationListUiState(),
                    listItems = listItems,
                    archiveMode = ArchiveMode.ACTIVE,
                    onConversationClick = {},
                    onCreateConversation = {},
                    onBack = {},
                    onOpenSearch = {},
                    onToggleSelection = { _, _, _ -> },
                    onArchiveSelection = {},
                    onDeleteSelection = {},
                    onClearSelection = {},
                    onScrolledToNewestChanged = {},
                    onSwipeArchive = {},
                    onSwipeUnarchive = {},
                    onSwipeDelete = { _, _ -> },
                    swipeToDelete = false,
                    snackbarHostState = SnackbarHostState(),
                )
            }
        }
        composeRule.waitForIdle()
        composeRule.onRoot()
            .captureRoboImage("src/test/snapshots/images/ConversationListScreen_list.png")
    }
}
