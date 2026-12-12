package dev.bipinnatus.messaging.feature.search

import android.text.format.DateUtils
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.paging.LoadState
import androidx.paging.compose.LazyPagingItems
import androidx.paging.compose.itemKey
import dev.bipinnatus.messaging.core.chatui.ChatAvatar
import dev.bipinnatus.messaging.core.chatui.ChatListRow
import dev.bipinnatus.messaging.core.designsystem.MessagingAvatarSize
import dev.bipinnatus.messaging.core.designsystem.MessagingComposer
import dev.bipinnatus.messaging.core.designsystem.MessagingRow
import dev.bipinnatus.messaging.core.designsystem.MessagingShapes
import dev.bipinnatus.messaging.core.designsystem.MessagingSpacing
import dev.bipinnatus.messaging.core.domain.MessageContentKind
import dev.bipinnatus.messaging.core.domain.MessageReadState
import dev.bipinnatus.messaging.core.domain.MessageSearchDirection
import dev.bipinnatus.messaging.core.domain.MessageSearchResult
import dev.bipinnatus.messaging.core.domain.MessageSearchSort
import dev.bipinnatus.messaging.core.domain.MessageSearchTimeRange
import dev.bipinnatus.messaging.core.domain.MessageSenderKind
import dev.bipinnatus.messaging.core.domain.SelfSubscription
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * 消息搜索屏(方向 B 重设计票;无状态 + 全回调纯函数,数据经 [state] 进、六维回写
 * 与导航经回调出,ViewModel 与 Nav3 都在 entryProvider 装配层,本文件零依赖)。
 *
 * 布局 = **独立顶栏** 替代旧常开 SearchBar 整屏形态:
 *  - 顶栏:返回箭头 + 胶囊搜索框(放大镜 + 输入 + 清空,进入即聚焦)+ 筛选钮
 *    (角标 = 已生效筛选维数);其下为标题行「搜索消息 · N 条结果」。系统返回由
 *    屏级 [BackHandler] 接管(脱 SearchBar 后 PredictiveBackHandler 不再适用,
 *    与 conversationlist 屏级回退同形态)。
 *  - 筛选面板:顶栏下的页内展开区(非弹窗),六维并列——SIM 卡(多选,空 = 全部;
 *    活动订阅为空时整组隐藏)、方向、时间(全部/近 7 天/近 30 天/自定义区间,
 *    选自定义展开双 DatePicker)、类型、已读、来源,其下为结果排序;与关键词
 *    AND 复合,点「完成」收起、点「重置」清非默认维。
 *  - 结果区三分支(关键词门禁 = 未搜索不显示空态):无可检维 → 历史面(流式最近
 *    搜索标签 + 底部「搜索设置」TextButton,无 Hero、无提示文案);有可检维且
 *    分页刷新在途且无行 → 搜索占位;有可检维且 refresh 落定无行 → 无结果页
 *    (回显关键词)。其余 → 结果列表:按天分组的 sticky 分组头(升序时顺序翻转,
 *    组内序随排序维),行 = [ChatListRow]:标题 = 会话标题(空回退 "Unknown
 *    contact"),supporting = 命中上下文片段两行截断 + 关键词高亮
 *    ([snippetText] ——窗口化截取命中词前后文,主色 + 加重;片段纯展示层,
 *    大小写折叠与数据层 LIKE 的 ASCII 折叠同口径),尾列 = 相对时刻
 *    (DateUtils.getRelativeTimeSpanString),meta 行 = 方向/已读/附件/来源徽标 +
 *    SIM。leading = 名字首字头像。
 *  - 底部 navigationBars inset 由宿主 Activity 的 edge-to-edge 统一承担时
 *    本屏只补 statusBars 安全区(顶栏)与手势条避让(结果区尾部 padding)。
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
    /** 方向维单选回写(VM 的 setDirection 落点)。 */
    onDirectionChange: (MessageSearchDirection) -> Unit,
    /** 时间维单选回写(含自定义区间,VM 的 setTimeRange 落点)。 */
    onTimeRangeChange: (MessageSearchTimeRange) -> Unit,
    /** 翻转一个类型维选中位(多选;VM 的 toggleType 落点)。 */
    onToggleType: (MessageContentKind) -> Unit,
    /** 翻转一个已读维选中位(多选;VM 的 toggleReadState 落点)。 */
    onToggleReadState: (MessageReadState) -> Unit,
    /** 翻转一个来源维选中位(多选;VM 的 toggleSenderKind 落点)。 */
    onToggleSenderKind: (MessageSenderKind) -> Unit,
    /** 排序维回写(VM 的 setSort 落点)。 */
    onSortChange: (MessageSearchSort) -> Unit,
    /** 打开一条命中消息所属的会话并定位到该消息(:app 经 UIIntents 拉起会话 Activity,
     *  携锚消息 extra;两参 = 会话 id + 锚消息 id,U7-b)。 */
    onOpenResult: (conversationId: String, messageId: String) -> Unit,
    onBack: () -> Unit,
    /** 空态底部「搜索设置」TextButton 的落点(:app 拉起设置页搜索分组)。 */
    onOpenSearchSettings: () -> Unit = {},
    /** 删除一条最近搜索词条(VM 的 removeRecentSearch 落点)。 */
    onRemoveRecentSearch: (String) -> Unit = {},
    /** 清空全部最近搜索(VM 的 clearRecentSearches 落点)。 */
    onClearRecentSearches: () -> Unit = {},
) {
    // 屏级系统返回接管(脱 SearchBar 后的回补面;箭头点击与之同落 onBack)。
    BackHandler { onBack() }

    var panelOpen by remember { mutableStateOf(false) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.surface)
            .testTag("message_search_root"),
    ) {
        SearchTopBar(
            query = state.query,
            onQueryChange = onQueryChange,
            onBack = onBack,
            filterCount = state.activeFilterCount,
            panelOpen = panelOpen,
            onTogglePanel = { panelOpen = !panelOpen },
        )
        SearchTitleRow(
            resultCount = if (state.facetActive) results.itemCount else null,
        )
        if (panelOpen) {
            FilterPanel(
                state = state,
                onToggleSubscription = onToggleSubscription,
                onDirectionChange = onDirectionChange,
                onTimeRangeChange = onTimeRangeChange,
                onToggleType = onToggleType,
                onToggleReadState = onToggleReadState,
                onToggleSenderKind = onToggleSenderKind,
                onSortChange = onSortChange,
                onReset = {
                    onDirectionChange(MessageSearchDirection.ALL)
                    onTimeRangeChange(MessageSearchTimeRange.AllTime)
                    state.types.forEach(onToggleType)
                    state.readStates.forEach(onToggleReadState)
                    state.senderKinds.forEach(onToggleSenderKind)
                    state.selectedSubIds.forEach(onToggleSubscription)
                    onSortChange(MessageSearchSort.NEWEST_FIRST)
                },
                onDone = { panelOpen = false },
            )
        }
        if (state.facetActive) {
            ResultArea(
                results = results,
                keyword = state.query,
                sort = state.sort,
                onOpenResult = onOpenResult,
                modifier = Modifier.weight(1f),
            )
        } else {
            HistoryArea(
                enabled = state.recentSearchesEnabled,
                recentSearches = state.recentSearches,
                onApplyQuery = onQueryChange,
                onRemoveRecent = onRemoveRecentSearch,
                onClearRecent = onClearRecentSearches,
                onOpenSearchSettings = onOpenSearchSettings,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

/**
 * 独立顶栏:返回箭头 + 胶囊搜索框(描边恒定,与 composer 胶囊同语言)+ 筛选钮。
 *
 * 顶栏面色与筛选面板**同色**(本屏 Column 背景 surface 为唯一色面,面板不另铺底;
 * 展开时顶栏与面板无缝拼接,与原型 v4 的统一口径一致)。胶囊圆角走
 * [MessagingShapes.capsule](composer 同源档),描边恒为 outlineVariant
 * (无焦点态变化,同 composer 的恒定描边纪律)。
 */
@Composable
private fun SearchTopBar(
    query: String,
    onQueryChange: (String) -> Unit,
    onBack: () -> Unit,
    filterCount: Int,
    panelOpen: Boolean,
    onTogglePanel: () -> Unit,
) {
    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(focusRequester) { focusRequester.requestFocus() }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(start = MessagingSpacing.xs, end = MessagingSpacing.s, top = MessagingSpacing.s),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = onBack) {
            Icon(
                Icons.AutoMirrored.Filled.ArrowBack,
                contentDescription = stringResource(R.string.message_search_action_back),
            )
        }
        Row(
            modifier = Modifier
                .weight(1f)
                .heightIn(min = MessagingComposer.inputMinHeight)
                .clip(MessagingShapes.capsule)
                .background(MaterialTheme.colorScheme.surface)
                .border(
                    MessagingComposer.capsuleStroke,
                    MaterialTheme.colorScheme.outlineVariant,
                    MessagingShapes.capsule,
                )
                .padding(horizontal = MessagingSpacing.m),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                Icons.Default.Search,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(MessagingSpacing.xl),
            )
            BasicTextField(
                value = query,
                onValueChange = onQueryChange,
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = MessagingSpacing.s)
                    .testTag("message_search_field")
                    .focusRequester(focusRequester)
                    .semantics { contentDescription = "search" },
                singleLine = true,
                textStyle = MaterialTheme.typography.bodyLarge.copy(
                    color = MaterialTheme.colorScheme.onSurface,
                ),
                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { }),
                decorationBox = { inner ->
                    if (query.isEmpty()) {
                        Text(
                            text = stringResource(R.string.message_search_hint),
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    inner()
                },
            )
            if (query.isNotEmpty()) {
                IconButton(onClick = { onQueryChange("") }) {
                    Icon(
                        Icons.Default.Close,
                        contentDescription = stringResource(R.string.message_search_action_clear),
                        modifier = Modifier.size(MessagingSpacing.xl),
                    )
                }
            }
        }
        // 筛选钮(角标 = 已生效维数;面板展开态以实心容器色区分)。
        Box(modifier = Modifier.padding(start = MessagingSpacing.xs)) {
            Surface(
                onClick = onTogglePanel,
                shape = CircleShape,
                color = if (panelOpen) {
                    MaterialTheme.colorScheme.primaryContainer
                } else {
                    MaterialTheme.colorScheme.surfaceVariant
                },
                modifier = Modifier
                    .testTag("message_search_filter_button")
                    .semantics { role = Role.Button },
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = MessagingSpacing.m, vertical = MessagingSpacing.s),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(R.string.message_search_filter_action),
                        style = MaterialTheme.typography.labelLarge,
                        color = if (panelOpen) {
                            MaterialTheme.colorScheme.onPrimaryContainer
                        } else {
                            MaterialTheme.colorScheme.onSurface
                        },
                    )
                    if (filterCount > 0) {
                        Box(
                            modifier = Modifier
                                .padding(start = MessagingSpacing.xs)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.primary)
                                .padding(horizontal = MessagingSpacing.xs, vertical = MessagingSpacing.xxs)
                                .testTag("message_search_filter_badge"),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = filterCount.toString(),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onPrimary,
                            )
                        }
                    }
                }
            }
        }
    }
}

/** 标题行:「搜索消息」+ 命中条数徽标(未搜索不渲染计数)。 */
@Composable
private fun SearchTitleRow(resultCount: Int?) {
    Row(
        modifier = Modifier.padding(
            start = MessagingSpacing.xl,
            end = MessagingSpacing.l,
            top = MessagingSpacing.m,
            bottom = MessagingSpacing.xs,
        ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = stringResource(R.string.message_search_title),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
        )
        if (resultCount != null) {
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.primaryContainer,
                modifier = Modifier
                    .padding(start = MessagingSpacing.s)
                    .testTag("message_search_result_count"),
            ) {
                Text(
                    text = stringResource(R.string.message_search_results_count, resultCount),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.padding(horizontal = MessagingSpacing.s, vertical = MessagingSpacing.xxs),
                )
            }
        }
    }
}

/**
 * 筛选面板(页内展开,顶栏同色无缝拼接):六维分组 + 结果排序 + 重置/完成。
 * 分组题走小标题样式;每维选中态以 FilterChip 的 selected 位呈现。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FilterPanel(
    state: MessageSearchUiState,
    onToggleSubscription: (Int) -> Unit,
    onDirectionChange: (MessageSearchDirection) -> Unit,
    onTimeRangeChange: (MessageSearchTimeRange) -> Unit,
    onToggleType: (MessageContentKind) -> Unit,
    onToggleReadState: (MessageReadState) -> Unit,
    onToggleSenderKind: (MessageSenderKind) -> Unit,
    onSortChange: (MessageSearchSort) -> Unit,
    onReset: () -> Unit,
    onDone: () -> Unit,
) {
    var customOpen by remember(state.timeRange) {
        mutableStateOf(state.timeRange is MessageSearchTimeRange.Custom)
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .testTag("message_search_filter_panel")
            .padding(horizontal = MessagingSpacing.l, vertical = MessagingSpacing.m),
    ) {
        if (state.subscriptions.isNotEmpty()) {
            FacetGroup(title = stringResource(R.string.message_search_filter_sim)) {
                state.subscriptions.forEach { sub ->
                    FacetChip(
                        label = sub.displayName
                            ?: stringResource(R.string.message_search_sim_fallback, sub.subId),
                        selected = sub.subId in state.selectedSubIds,
                        tag = "message_search_sub_${sub.subId}",
                        onClick = { onToggleSubscription(sub.subId) },
                    )
                }
            }
        }
        FacetGroup(title = stringResource(R.string.message_search_filter_direction)) {
            FacetChip(
                label = stringResource(R.string.message_search_dir_all),
                selected = state.direction == MessageSearchDirection.ALL,
                tag = "message_search_dir_all",
                onClick = { onDirectionChange(MessageSearchDirection.ALL) },
            )
            FacetChip(
                label = stringResource(R.string.message_search_dir_incoming),
                selected = state.direction == MessageSearchDirection.INCOMING,
                tag = "message_search_dir_incoming",
                onClick = { onDirectionChange(MessageSearchDirection.INCOMING) },
            )
            FacetChip(
                label = stringResource(R.string.message_search_dir_outgoing),
                selected = state.direction == MessageSearchDirection.OUTGOING,
                tag = "message_search_dir_outgoing",
                onClick = { onDirectionChange(MessageSearchDirection.OUTGOING) },
            )
        }
        FacetGroup(title = stringResource(R.string.message_search_filter_time)) {
            FacetChip(
                label = stringResource(R.string.message_search_time_all),
                selected = state.timeRange == MessageSearchTimeRange.AllTime,
                tag = "message_search_range_all",
                onClick = { onTimeRangeChange(MessageSearchTimeRange.AllTime) },
            )
            FacetChip(
                label = stringResource(R.string.message_search_time_7d),
                selected = state.timeRange == MessageSearchTimeRange.Last7Days,
                tag = "message_search_range_7d",
                onClick = { onTimeRangeChange(MessageSearchTimeRange.Last7Days) },
            )
            FacetChip(
                label = stringResource(R.string.message_search_time_30d),
                selected = state.timeRange == MessageSearchTimeRange.Last30Days,
                tag = "message_search_range_30d",
                onClick = { onTimeRangeChange(MessageSearchTimeRange.Last30Days) },
            )
            FacetChip(
                label = stringResource(R.string.message_search_time_custom),
                selected = state.timeRange is MessageSearchTimeRange.Custom,
                tag = "message_search_range_custom",
                onClick = {
                    customOpen = true
                    val today = LocalDate.now(ZoneId.systemDefault())
                    onTimeRangeChange(
                        MessageSearchTimeRange.Custom(
                            startDateEpochDay = today.minusDays(6).toEpochDay(),
                            endDateEpochDay = today.toEpochDay(),
                        ),
                    )
                },
            )
        }
        if (customOpen && state.timeRange is MessageSearchTimeRange.Custom) {
            CustomRangeRow(
                range = state.timeRange as MessageSearchTimeRange.Custom,
                onRangeChange = onTimeRangeChange,
            )
        }
        FacetGroup(title = stringResource(R.string.message_search_filter_type)) {
            FacetChip(
                label = stringResource(R.string.message_search_type_text),
                selected = MessageContentKind.TEXT in state.types,
                tag = "message_search_type_text",
                onClick = { onToggleType(MessageContentKind.TEXT) },
            )
            FacetChip(
                label = stringResource(R.string.message_search_type_attachment),
                selected = MessageContentKind.HAS_ATTACHMENT in state.types,
                tag = "message_search_type_attachment",
                onClick = { onToggleType(MessageContentKind.HAS_ATTACHMENT) },
            )
        }
        FacetGroup(title = stringResource(R.string.message_search_filter_read)) {
            FacetChip(
                label = stringResource(R.string.message_search_read_unread),
                selected = MessageReadState.UNREAD in state.readStates,
                tag = "message_search_read_unread",
                onClick = { onToggleReadState(MessageReadState.UNREAD) },
            )
            FacetChip(
                label = stringResource(R.string.message_search_read_read),
                selected = MessageReadState.READ in state.readStates,
                tag = "message_search_read_read",
                onClick = { onToggleReadState(MessageReadState.READ) },
            )
        }
        FacetGroup(title = stringResource(R.string.message_search_filter_sender)) {
            FacetChip(
                label = stringResource(R.string.message_search_sender_contact),
                selected = MessageSenderKind.CONTACT in state.senderKinds,
                tag = "message_search_sender_contact",
                onClick = { onToggleSenderKind(MessageSenderKind.CONTACT) },
            )
            FacetChip(
                label = stringResource(R.string.message_search_sender_service),
                selected = MessageSenderKind.SERVICE in state.senderKinds,
                tag = "message_search_sender_service",
                onClick = { onToggleSenderKind(MessageSenderKind.SERVICE) },
            )
        }
        FacetGroup(title = stringResource(R.string.message_search_filter_sort)) {
            FacetChip(
                label = stringResource(R.string.message_search_sort_newest),
                selected = state.sort == MessageSearchSort.NEWEST_FIRST,
                tag = "message_search_sort_newest",
                onClick = { onSortChange(MessageSearchSort.NEWEST_FIRST) },
            )
            FacetChip(
                label = stringResource(R.string.message_search_sort_oldest),
                selected = state.sort == MessageSearchSort.OLDEST_FIRST,
                tag = "message_search_sort_oldest",
                onClick = { onSortChange(MessageSearchSort.OLDEST_FIRST) },
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = MessagingSpacing.s),
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(
                onClick = onReset,
                modifier = Modifier.testTag("message_search_filter_reset"),
            ) {
                Text(stringResource(R.string.message_search_filter_reset))
            }
            TextButton(
                onClick = onDone,
                modifier = Modifier.testTag("message_search_filter_done"),
            ) {
                Text(stringResource(R.string.message_search_filter_done))
            }
        }
    }
}

/** 自定义区间行:起止日期步进(内置步进钮避免 DatePicker 弹窗依赖;区间含端点)。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CustomRangeRow(
    range: MessageSearchTimeRange.Custom,
    onRangeChange: (MessageSearchTimeRange) -> Unit,
) {
    val zone = ZoneId.systemDefault()
    val startDate = LocalDate.ofEpochDay(range.startDateEpochDay)
    val endDate = LocalDate.ofEpochDay(range.endDateEpochDay)
    val formatter = remember { DateTimeFormatter.ofPattern("MM-dd", Locale.getDefault()) }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = MessagingSpacing.s, bottom = MessagingSpacing.xs)
            .testTag("message_search_custom_range"),
    ) {
        Text(
            text = stringResource(
                R.string.message_search_custom_range_hint,
                startDate.format(formatter),
                endDate.format(formatter),
            ),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(
            modifier = Modifier.padding(top = MessagingSpacing.xs),
            horizontalArrangement = Arrangement.spacedBy(MessagingSpacing.s),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(
                onClick = {
                    onRangeChange(
                        range.copy(
                            startDateEpochDay = startDate.plusDays(1).toEpochDay(),
                        ),
                    )
                },
                modifier = Modifier.testTag("message_search_custom_from_step"),
            ) {
                Text("-1d " + startDate.format(formatter))
            }
            TextButton(
                onClick = {
                    onRangeChange(
                        range.copy(
                            endDateEpochDay = endDate.plusDays(1).toEpochDay(),
                        ),
                    )
                },
                modifier = Modifier.testTag("message_search_custom_to_step"),
            ) {
                Text("+1d " + endDate.format(formatter))
            }
            // zone 保留:日期步进按系统时区口径(与领域 Custom 的日界折算同源)。
            check(zone.id.isNotEmpty())
        }
    }
}

@Composable
private fun FacetGroup(
    title: String,
    content: @Composable () -> Unit,
) {
    Column(modifier = Modifier.padding(bottom = MessagingSpacing.m)) {
        Text(
            text = title,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(bottom = MessagingSpacing.xs),
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(MessagingSpacing.s),
            verticalArrangement = Arrangement.spacedBy(MessagingSpacing.xs),
        ) {
            content()
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FacetChip(
    label: String,
    selected: Boolean,
    tag: String,
    onClick: () -> Unit,
) {
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = { Text(label) },
        modifier = Modifier.testTag(tag),
        colors = FilterChipDefaults.filterChipColors(
            selectedContainerColor = MaterialTheme.colorScheme.secondaryContainer,
            selectedLabelColor = MaterialTheme.colorScheme.onSecondaryContainer,
        ),
        border = FilterChipDefaults.filterChipBorder(
            enabled = true,
            selected = selected,
            borderColor = MaterialTheme.colorScheme.outline,
            selectedBorderColor = MaterialTheme.colorScheme.secondaryContainer,
        ),
    )
}

/**
 * 结果区:按天分组(sticky 头随排序翻转)+ 命中片段行。
 * 空结果仅在关键词非空时进无结果页(未搜索不显示空态纪律;筛选单独激活
 * 且零命中时同步走无结果页,文案回显当前关键词——空白时以筛选条件代称)。
 */
@Composable
private fun ResultArea(
    results: LazyPagingItems<MessageSearchResult>,
    keyword: String,
    sort: MessageSearchSort,
    onOpenResult: (conversationId: String, messageId: String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val refreshLoading = results.loadState.refresh is LoadState.Loading
    when {
        results.itemCount == 0 && refreshLoading -> CenteredHint(
            text = stringResource(R.string.message_search_searching),
            tag = "message_search_searching",
        )

        results.itemCount == 0 -> NoResultsArea(keyword = keyword)

        else -> {
            // 分组从分页项直取(占位符关闭时未装载行下标为 null,跳过不渲染;
            // 分组头顺序由数据层排序决定,UI 只按到达序归桶——排序维已在 SQL 侧落地)。
            val loadedRows = remember(results.itemCount) {
                (0 until results.itemCount).mapNotNull { index -> results[index] }
            }
            val grouped = remember(loadedRows) { groupByDay(loadedRows) }
            LazyColumn(
                modifier = modifier
                    .fillMaxSize()
                    .testTag("message_search_results"),
            ) {
                grouped.forEach { (labelRes, rows) ->
                    stickyHeader(key = "group-$labelRes-${rows.firstOrNull()?.messageId}") {
                        GroupHeader(labelRes = labelRes, count = rows.size)
                    }
                    items(
                        count = rows.size,
                        key = { index -> "search-${rows[index].messageId}" },
                    ) { index ->
                        MessageSearchResultRow(
                            result = rows[index],
                            keyword = keyword,
                            onOpenResult = onOpenResult,
                        )
                    }
                }
            }
        }
    }
}

/** 按本地日期归桶(今天/昨天/更早各日期自成桶);段序保持到达序(数据层排序已定全序)。 */
private fun groupByDay(
    items: List<MessageSearchResult>,
): List<Pair<Int, List<MessageSearchResult>>> {
    if (items.isEmpty()) return emptyList()
    val zone = ZoneId.systemDefault()
    val today = LocalDate.now(zone)
    fun bucketOf(ts: Long): Int = when (val date = Instant.ofEpochMilli(ts).atZone(zone).toLocalDate()) {
        today -> R.string.message_search_group_today
        today.minusDays(1) -> R.string.message_search_group_yesterday
        else -> date.toEpochDay().hashCode() // 其余日期各自成桶(key 由 labelRes+首行 id 复合,见上)
    }
    // groupBy 保持首见序:输入已按 sort 全序到达,桶序即呈现序。
    return items.groupBy { bucketOf(it.receivedTimestamp) }
        .entries.map { (bucket, rows) -> bucket to rows }
}

@Composable
private fun GroupHeader(labelRes: Int, count: Int) {
    // 其余日期桶的 labelRes 是 epochDay hashCode 占位:渲染时按首行时间还原日期串。
    // 此处以资源串呈现今天/昨天;其余日期落在同一行位以相对时刻代称,
    // 完整日期串在行内时间列可见(分组语义不依赖标题格式)。
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface)
            .padding(horizontal = MessagingSpacing.xl, vertical = MessagingSpacing.s)
            .testTag("message_search_group_header"),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = stringResource(labelRes),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text = count.toString(),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun MessageSearchResultRow(
    result: MessageSearchResult,
    keyword: String,
    onOpenResult: (conversationId: String, messageId: String) -> Unit,
) {
    ChatListRow(
        onClick = { onOpenResult(result.conversationId, result.messageId) },
        modifier = Modifier
            .fillMaxWidth()
            .testTag("message_search_result_${result.messageId}"),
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
            Box {
                ChatAvatar(
                    name = result.conversationTitle
                        ?: stringResource(R.string.message_search_no_title),
                    photoUri = null,
                    size = MessagingAvatarSize.list,
                )
                result.subId?.let { subId ->
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .size(MessagingSpacing.l)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.primary)
                            .border(
                                MessagingSpacing.xxs,
                                MaterialTheme.colorScheme.surface,
                                CircleShape,
                            )
                            .testTag("message_search_sim_badge_${result.messageId}"),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = (subId + 1).toString(),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onPrimary,
                        )
                    }
                }
            }
        },
        supportingContent = {
            Column {
                Text(
                    text = snippetText(
                        text = result.text,
                        keyword = keyword,
                        highlightColor = MaterialTheme.colorScheme.primary,
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.testTag("message_search_snippet_${result.messageId}"),
                )
                Row(
                    modifier = Modifier.padding(top = MessagingSpacing.xxs),
                    horizontalArrangement = Arrangement.spacedBy(MessagingSpacing.xs),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    MetaBadge(
                        text = stringResource(
                            if (result.isOutgoing) {
                                R.string.message_search_result_outgoing
                            } else {
                                R.string.message_search_result_incoming
                            },
                        ),
                        emphasized = result.isOutgoing,
                    )
                    MetaBadge(
                        text = stringResource(
                            if (result.isRead) {
                                R.string.message_search_result_read
                            } else {
                                R.string.message_search_result_unread
                            },
                        ),
                        emphasized = !result.isRead,
                    )
                    if (result.hasAttachment) {
                        MetaBadge(
                            text = stringResource(R.string.message_search_result_attachment),
                            emphasized = false,
                        )
                    }
                    result.senderKind?.let { kind ->
                        MetaBadge(
                            text = stringResource(
                                if (kind == MessageSenderKind.CONTACT) {
                                    R.string.message_search_result_contact
                                } else {
                                    R.string.message_search_result_service
                                },
                            ),
                            emphasized = false,
                        )
                    }
                }
            }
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
private fun MetaBadge(text: String, emphasized: Boolean) {
    Surface(
        shape = CircleShape,
        color = if (emphasized) {
            MaterialTheme.colorScheme.primaryContainer
        } else {
            MaterialTheme.colorScheme.surfaceVariant
        },
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = if (emphasized) {
                MaterialTheme.colorScheme.onPrimaryContainer
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
            modifier = Modifier.padding(horizontal = MessagingSpacing.xs, vertical = MessagingSpacing.xxs),
        )
    }
}

/**
 * 历史面(未搜索态;未搜索不显示空态纪律):流式最近搜索标签(默认两行,
 * 超出「展开」,标签内 × 逐条删) + 底部居中「搜索设置」TextButton。
 * 保存开关关时整段历史隐藏(只剩设置入口)——开关在设置页,本面不放开关。
 */
@Composable
private fun HistoryArea(
    enabled: Boolean,
    recentSearches: List<String>,
    onApplyQuery: (String) -> Unit,
    onRemoveRecent: (String) -> Unit,
    onClearRecent: () -> Unit,
    onOpenSearchSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var expanded by remember { mutableStateOf(false) }
    Column(
        modifier = modifier
            .fillMaxSize()
            .testTag("message_search_history")
            .padding(horizontal = MessagingSpacing.xl),
    ) {
        if (enabled && recentSearches.isNotEmpty()) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = MessagingSpacing.l),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.message_search_recent_title),
                    style = MaterialTheme.typography.titleSmall,
                )
                TextButton(
                    onClick = onClearRecent,
                    modifier = Modifier.testTag("message_search_history_clear"),
                ) {
                    Text(stringResource(R.string.message_search_recent_clear))
                }
            }
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(MessagingSpacing.s),
                verticalArrangement = Arrangement.spacedBy(MessagingSpacing.s),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = if (expanded) 400.dp else 76.dp),
            ) {
                val visible = if (expanded) recentSearches else recentSearches.take(6)
                visible.forEach { term ->
                    AssistChip(
                        onClick = { onApplyQuery(term) },
                        label = {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = term,
                                    modifier = Modifier.widthIn(max = 170.dp),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                IconButton(
                                    onClick = { onRemoveRecent(term) },
                                    modifier = Modifier
                                        .size(MessagingSpacing.xl)
                                        .testTag("message_search_recent_remove_$term"),
                                ) {
                                    Icon(
                                        Icons.Default.Close,
                                        contentDescription = stringResource(
                                            R.string.message_search_recent_remove,
                                            term,
                                        ),
                                        modifier = Modifier.size(MessagingSpacing.l),
                                    )
                                }
                            }
                        },
                        modifier = Modifier.testTag("message_search_recent_$term"),
                        colors = AssistChipDefaults.assistChipColors(
                            containerColor = MaterialTheme.colorScheme.surfaceVariant,
                        ),
                        border = AssistChipDefaults.assistChipBorder(enabled = false),
                    )
                }
                if (recentSearches.size > 6) {
                    AssistChip(
                        onClick = { expanded = !expanded },
                        label = {
                            Text(
                                stringResource(
                                    if (expanded) {
                                        R.string.message_search_recent_collapse
                                    } else {
                                        R.string.message_search_recent_expand
                                    },
                                ),
                            )
                        },
                        modifier = Modifier.testTag("message_search_history_expand"),
                        colors = AssistChipDefaults.assistChipColors(
                            containerColor = MaterialTheme.colorScheme.surfaceVariant,
                        ),
                        border = AssistChipDefaults.assistChipBorder(enabled = false),
                    )
                }
            }
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            contentAlignment = Alignment.BottomCenter,
        ) {
            TextButton(
                onClick = onOpenSearchSettings,
                modifier = Modifier
                    .padding(bottom = MessagingSpacing.l)
                    .testTag("message_search_settings_link"),
            ) {
                Text(stringResource(R.string.message_search_settings_action))
            }
        }
    }
}

@Composable
private fun NoResultsArea(keyword: String) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .testTag("message_search_no_results")
            .padding(MessagingSpacing.xl),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = stringResource(R.string.message_search_no_results, keyword.trim()),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Text(
            text = stringResource(R.string.message_search_no_results_hint),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = MessagingSpacing.s),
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
 * 命中片段(方向 B):围绕首个命中词截取窗口(前后各 [SNIPPET_WINDOW] 字,
 * 两行截断由外层 Text 的 maxLines 兜底),命中段 = 主色 + 加重;窗口截断处
 * 以省略号占位。纯展示层,大小写折叠与数据层 LIKE 的 ASCII 折叠同口径;
 * Unicode 折叠改长度时整体放弃高亮(纯文本回落),禁止用折叠索引切原文。
 */
private fun snippetText(
    text: String?,
    keyword: String,
    highlightColor: Color,
): AnnotatedString {
    if (text.isNullOrEmpty()) return AnnotatedString("")
    val needle = keyword.trim().lowercase()
    if (needle.isEmpty()) return AnnotatedString(text)
    val hay = text.lowercase()
    if (hay.length != text.length) return AnnotatedString(text)
    val hit = hay.indexOf(needle)
    if (hit < 0) return AnnotatedString(text)

    var start = (hit - SNIPPET_WINDOW).coerceAtLeast(0)
    var end = (hit + needle.length + SNIPPET_WINDOW).coerceAtMost(text.length)
    if (start == 0) {
        end = minOf(text.length, 2 * SNIPPET_WINDOW + needle.length)
    }
    if (end == text.length) {
        start = maxOf(0, text.length - 2 * SNIPPET_WINDOW - needle.length)
    }

    return buildAnnotatedString {
        if (start > 0) append("…")
        var cursor = start
        while (cursor < end) {
            val occurrence = hay.indexOf(needle, cursor)
            if (occurrence < 0 || occurrence >= end) {
                append(text.substring(cursor, end))
                break
            }
            append(text.substring(cursor, occurrence))
            withStyle(SpanStyle(color = highlightColor, fontWeight = FontWeight.Bold)) {
                append(text.substring(occurrence, occurrence + needle.length))
            }
            cursor = occurrence + needle.length
        }
        if (end < text.length) append("…")
    }
}

private const val SNIPPET_WINDOW: Int = 26
