package dev.bipinnatus.messaging.feature.search

import android.text.format.DateUtils
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SearchBar
import androidx.compose.material3.SearchBarDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.paging.LoadState
import androidx.paging.compose.LazyPagingItems
import androidx.paging.compose.itemKey
import dev.bipinnatus.messaging.core.chatui.ChatAvatar
import dev.bipinnatus.messaging.core.chatui.ChatListRow
import dev.bipinnatus.messaging.core.designsystem.MessagingAvatarSize
import dev.bipinnatus.messaging.core.designsystem.MessagingSpacing
import dev.bipinnatus.messaging.core.domain.MessageSearchResult
import dev.bipinnatus.messaging.core.domain.SelfSubscription

/**
 * 消息搜索屏(U7;同会话列表的 Screen 模式样板:**无状态 + 全回调**——数据经
 * [state]/[results] 进,复合维回写与导航经回调出,ViewModel 与 Nav3 都在 entryProvider
 * 装配层,本文件零依赖,纯 Compose 测试友好)。
 *
 * 布局 = m3 SearchBar 整屏 search view(2026-11-22 迁移补完,形态 A;Scaffold 退役):
 *  - 搜索面:[SearchBarDefaults.InputField](自带返回 + 清空入;singleLine 与 IME search
 *    动作由组件内部硬编码,不占签名)置顶,m3 自带 divider 分隔;进入即聚焦。系统返回
 *    由 SearchBar 的 PredictiveBackHandler 接管(手势带 m3 predictive-back 缩放)→
 *    `onExpandedChange(false)` → [onBack];屏级 BackHandler 相应退役,避免双注册。
 *  - content:卡号滤片条(活动订阅各一枚 chip,选中 = 该维 AND 生效;空选集 = 全部卡;
 *    活动订阅为空时整条隐藏 = 单卡机零占位)与结果区三分支——无复合维 → 提示位(输入
 *    关键词 / 点选卡号);有复合维且分页刷新在途且无行 → 搜索占位;有复合维且 refresh
 *    落定无行 → 无结果;其余 → 结果列表。行 = [ChatListRow]:标题槽 = 会话标题(空回退
 *    "Unknown contact"),supporting = 展示文本两行截断 + 关键词高亮([highlightedText]
 *    ——纯展示层,大小写折叠与数据层 LIKE 的 ASCII 折叠同口径),尾列 = 相对时刻(会话
 *    列表行同款 DateUtils.getRelativeTimeSpanString)。leading = 名字首字头像。
 *    底部自补 navigationBars inset(SearchBar 默认 windowInsets 只含 systemBars 的
 *    Horizontal + Top,基座 Activity 已 edge-to-edge)。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MessageSearchScreen(
    modifier: Modifier = Modifier,
    state: MessageSearchUiState,
    /** 结果行分页数据(VM 的 results 经 collectAsLazyPagingItems 送入)。 */
    results: LazyPagingItems<MessageSearchResult>,
    onQueryChange: (String) -> Unit,
    /** 翻转一张卡号滤片的选中位(VM 的 toggleSubscription 落点)。 */
    onToggleSubscription: (Int) -> Unit,
    /** 打开一条命中消息所属的会话并定位到该消息(:app 经 UIIntents 拉起会话 Activity,
     *  携锚消息 extra;两参 = 会话 id + 锚消息 id,U7-b)。 */
    onOpenResult: (conversationId: String, messageId: String) -> Unit,
    onBack: () -> Unit,
) {
    SearchBar(
        inputField = {
            SearchInputField(
                query = state.query,
                onQueryChange = onQueryChange,
                onBack = onBack,
            )
        },
        expanded = true,
        // 常开 search view:唯一收起请求 = 系统返回(SearchBar 的 PredictiveBackHandler
        // 与 back 键都落此处;InputField 聚焦只发 true,与本处理器互不干扰)。
        onExpandedChange = { if (!it) onBack() },
        modifier = modifier.testTag("message_search_root"),
        content = {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .windowInsetsPadding(WindowInsets.navigationBars),
            ) {
                // 卡号滤片条:活动订阅为空(单卡机 / 无已解析 self)时隐藏整条。
                if (state.subscriptions.isNotEmpty()) {
                    SubscriptionChipsRow(
                        subscriptions = state.subscriptions,
                        selectedSubIds = state.selectedSubIds,
                        onToggle = onToggleSubscription,
                    )
                }
                if (state.facetActive) {
                    ResultArea(
                        results = results,
                        keyword = state.query,
                        onOpenResult = onOpenResult,
                    )
                } else {
                    HintArea()
                }
            }
        },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SearchInputField(
    query: String,
    onQueryChange: (String) -> Unit,
    onBack: () -> Unit,
) {
    // 进入即聚焦(搜索屏的默认动线;Robolectric 无 IME,仅焦点态变化,测试无感)。
    val focusRequester = remember { FocusRequester() }
    SearchBarDefaults.InputField(
        query = query,
        onQueryChange = onQueryChange,
        // 实时检索:每击键已经 onQueryChange 回写,IME search 动作无需重发。singleLine
        // 与 imeAction.Search 由 InputField 内部 BasicTextField 硬编码,不占签名。
        onSearch = { },
        expanded = true,
        onExpandedChange = { if (!it) onBack() },
        modifier = Modifier
            .testTag("message_search_field")
            .focusRequester(focusRequester),
        placeholder = { Text(stringResource(R.string.message_search_hint)) },
        leadingIcon = {
            IconButton(onClick = onBack) {
                Icon(
                    Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = stringResource(R.string.message_search_action_back),
                )
            }
        },
        trailingIcon = {
            if (query.isNotEmpty()) {
                IconButton(onClick = { onQueryChange("") }) {
                    Icon(
                        Icons.Default.Close,
                        contentDescription = stringResource(R.string.message_search_action_clear),
                    )
                }
            }
        },
    )

    LaunchedEffect(focusRequester) {
        focusRequester.requestFocus()
    }
}

@Composable
private fun SubscriptionChipsRow(
    subscriptions: List<SelfSubscription>,
    selectedSubIds: Set<Int>,
    onToggle: (Int) -> Unit,
) {
    LazyRow(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("message_search_subscriptions"),
        horizontalArrangement = Arrangement.spacedBy(MessagingSpacing.s),
        contentPadding = PaddingValues(horizontal = MessagingSpacing.xl),
    ) {
        items(subscriptions, key = { it.subId }) { sub ->
            FilterChip(
                selected = sub.subId in selectedSubIds,
                onClick = { onToggle(sub.subId) },
                label = {
                    Text(
                        sub.displayName
                            ?: stringResource(R.string.message_search_sim_fallback, sub.subId),
                    )
                },
                modifier = Modifier.testTag("message_search_sub_${sub.subId}"),
            )
        }
    }
}

@Composable
private fun ResultArea(
    results: LazyPagingItems<MessageSearchResult>,
    keyword: String,
    onOpenResult: (conversationId: String, messageId: String) -> Unit,
) {
    val refreshLoading = results.loadState.refresh is LoadState.Loading
    when {
        results.itemCount == 0 && refreshLoading -> CenteredHint(
            text = stringResource(R.string.message_search_searching),
            tag = "message_search_searching",
        )

        results.itemCount == 0 -> CenteredHint(
            text = stringResource(R.string.message_search_no_results),
            tag = "message_search_no_results",
        )

        else -> {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .testTag("message_search_results"),
            ) {
                items(
                    count = results.itemCount,
                    key = results.itemKey { "search-${it.messageId}" },
                ) { index ->
                    // 占位符关闭,行瞬时空窗(refresh 代际切换)时跳过渲染。
                    val result = results[index] ?: return@items
                    MessageSearchResultRow(
                        result = result,
                        keyword = keyword,
                        onOpenResult = onOpenResult,
                    )
                }
            }
        }
    }
}

@Composable
private fun MessageSearchResultRow(
    result: MessageSearchResult,
    keyword: String,
    onOpenResult: (conversationId: String, messageId: String) -> Unit,
) {
    ChatListRow(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("message_search_result_${result.messageId}"),
        // U7-b:点击携带锚消息 id(会话页定位滚动的输入)。
        onClick = { onOpenResult(result.conversationId, result.messageId) },
        headlineContent = {
            Text(
                text = result.conversationTitle?.takeIf { it.isNotBlank() }
                    ?: stringResource(R.string.message_search_no_title),
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
        leadingContent = {
            ChatAvatar(
                name = result.conversationTitle
                    ?: stringResource(R.string.message_search_no_title),
                photoUri = null,
                size = MessagingAvatarSize.list,
            )
        },
        supportingContent = {
            Text(
                text = highlightedText(
                    text = result.text,
                    keyword = keyword,
                    // U7-b:高亮从提重升级为主色 + 提重(m3 primary = 「强调」语义位。
                    // 于 onSurfaceVariant 正文上以彩色命中段直接可见)。
                    highlightColor = MaterialTheme.colorScheme.primary,
                ),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        },
        trailingContent = {
            Text(
                text = DateUtils.getRelativeTimeSpanString(result.receivedTimestamp).toString(),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        },
    )
}

@Composable
private fun HintArea() {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .testTag("message_search_hint"),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = stringResource(R.string.message_search_empty_hint),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun CenteredHint(text: String, tag: String) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .testTag(tag),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/**
 * 关键词高亮的纯展示层工具[U7-b(2026-11-09)](命中段 = [highlightColor] 主色 + 加重):
 * 大小写折叠与数据层 LIKE 的 ASCII 折叠口径一致;无关键词 / 空文本原样返回。
 *
 * Unicode 折叠可能改变字符串长度(如土耳其 İ 折成两码位),长度不再对位就整体放弃
 * 高亮(纯文本回落),禁止用折叠后的索引切原文。
 */
private fun highlightedText(
    text: String?,
    keyword: String,
    highlightColor: Color,
): AnnotatedString {
    if (text.isNullOrEmpty()) return AnnotatedString("")
    val needle = keyword.trim().lowercase()
    if (needle.isEmpty()) return AnnotatedString(text)
    val hay = text.lowercase()
    if (hay.length != text.length) return AnnotatedString(text)

    return buildAnnotatedString {
        var cursor = 0
        while (true) {
            val hit = hay.indexOf(needle, cursor)
            if (hit < 0) {
                append(text.substring(cursor))
                break
            }
            append(text.substring(cursor, hit))
            withStyle(SpanStyle(color = highlightColor, fontWeight = FontWeight.Bold)) {
                append(text.substring(hit, hit + needle.length))
            }
            cursor = hit + needle.length
        }
    }
}
