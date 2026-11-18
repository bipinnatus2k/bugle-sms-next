// :feature:conversationlist 的官方 Compose Preview Screenshot Testing(test-suites
// 路径)预览集(ticket screenshot-testing)。
//
// **行集预览,不是整屏**:layoutlib 单帧渲染不泵协程,collectAsLazyPagingItems 在捕获
// 时刻停在 "Loading conversations..." 中间态(2026-11-19 实证,原整屏预览因此删除)——
// 官方轨拿不到 paging 数据面;整屏(顶栏 + 行 + FAB)由 Roborazzi 轨的
// ConversationListScreenRoborazziTest 分工(waitForIdle 泵到分页装载完成)。
//
// 行外观直接用 ChatListRow(与屏内行同一组件):读 / 草稿+失败徽标 / 未读三种行态。
// timestamp 固定常量:时间标签对比"当下"求值,墙钟会漂,固定过去时刻渲染固定日期串
// (AGENTS.md 墙钟 gotcha)。主题锁定理由见 :core:chatui ChatUiScreenshotPreviews.kt
// 头注(全轨统一)。
package dev.bipinnatus.messaging.feature.conversationlist

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import com.android.tools.screenshot.PreviewTest
import dev.bipinnatus.messaging.core.chatui.ChatAvatar
import dev.bipinnatus.messaging.core.chatui.ChatListRow
import dev.bipinnatus.messaging.core.designsystem.BugleTheme
import dev.bipinnatus.messaging.core.designsystem.MessagingAvatarSize
import dev.bipinnatus.messaging.core.domain.ConversationListItem

/** 固定时刻(2023-11-15 本地):日期标签确定性,见文件头注。 */
private val previewTimestamp = 1_700_000_000_000L

@Composable
private fun listRowFor(item: ConversationListItem, supportingText: String) {
    ChatListRow(
        onClick = {},
        headlineContent = { Text(item.name ?: "") },
        supportingContent = { Text(supportingText) },
        trailingContent = { Text("Nov 15, 2023") },
        leadingContent = {
            ChatAvatar(name = item.name, photoUri = item.icon, size = MessagingAvatarSize.list)
        },
        modifier = Modifier.fillMaxWidth(),
    )
}

@PreviewTest
@Preview(name = "会话行集 · 读/草稿/未读", showBackground = true, widthDp = 412)
@Composable
fun ConversationListRowsPreview() {
    BugleTheme(darkTheme = false, dynamicColor = false) {
        Column {
            listRowFor(
                ConversationListItem(
                    id = "1",
                    name = "Alice",
                    snippetText = "hello there",
                    timestamp = previewTimestamp,
                    isRead = true,
                    participantCount = 1,
                ),
                supportingText = "hello there",
            )
            listRowFor(
                ConversationListItem(
                    id = "2",
                    name = "Bob",
                    showDraft = true,
                    draftSnippetText = "unfinished",
                    timestamp = previewTimestamp,
                    isRead = false,
                    messageStatus = 8, // OUTGOING_FAILED → 错误徽标
                ),
                supportingText = "Draft: unfinished",
            )
            listRowFor(
                ConversationListItem(
                    id = "3",
                    name = "Carol",
                    snippetText = "not read yet",
                    timestamp = previewTimestamp,
                    isRead = false,
                ),
                supportingText = "not read yet",
            )
        }
    }
}
