/*
 * Copyright (C) 2026 The Android Open Source Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package dev.bipinnatus.messaging.feature.spambox

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.rememberTooltipState
import androidx.compose.material3.PlainTooltip
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.style.TextOverflow
import dev.bipinnatus.messaging.core.designsystem.MessagingRow
import dev.bipinnatus.messaging.core.designsystem.MessagingSpacing
import dev.bipinnatus.messaging.core.domain.SpamMessage
import dev.bipinnatus.messaging.core.domain.SpamSource
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 已拦截屏(原垃圾箱,u9 T4;2026-12-12 改名以与用户主动删除的回收站区分):
 * 被拦截消息的隔离列表(系统自动隔离,非用户删除)。行面补「拦截依据」(置信度
 * 徽标+进度条,由 [SpamMessage.score] 呈现)+ 置信度分档筛选 + 搜索 + 长按多选
 * 批量恢复/删除 + 删除二次确认 + 加载骨架/错误可重试。非 Stream 面:m3 组件
 * (Scaffold/TopAppBar/Card/SegmentedButton),间距全走 :core:designsystem 令牌。
 *
 * 状态由 [SpamboxViewModel.uiState] 驱动(全回调形态;测试直接喂 [SpamboxUiState]
 * + 记录器回调,不再有旧 List 形态重载)。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SpamboxScreen(
    state: SpamboxUiState,
    onQueryChange: (String) -> Unit,
    onTierChange: (SpamTierFilter) -> Unit,
    onRowLongPress: (String) -> Unit,
    onToggleSelected: (String) -> Unit,
    onSelectAll: () -> Unit,
    onExitSelection: () -> Unit,
    onMarkNotSpam: (messageId: String, allowSender: Boolean) -> Unit,
    onDelete: (String) -> Unit,
    onBatchRestore: (Collection<String>) -> Unit,
    onBatchDelete: (Collection<String>) -> Unit,
    onRetry: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val visible = remember(state.messages, state.query, state.tier) { filteredMessages(state) }
    var pendingDeleteId by remember { mutableStateOf<String?>(null) }
    var pendingDeleteIds by remember { mutableStateOf<List<String>?>(null) }
    // semantics contentDescription 在非组合 lambda 内赋值:字符串须在组合期取好。
    val exitSelectionDesc = stringResource(R.string.spambox_exit_selection_content_desc)
    val batchRestoredSnack = stringResource(R.string.spambox_batch_restored_snack)
    val deletedSnack = stringResource(R.string.spambox_deleted_snack)
    val batchDeletedSnack = stringResource(R.string.spambox_batch_deleted_snack)

    Scaffold(
        modifier = modifier,
        topBar = {
            if (state.selectionMode) {
                TopAppBar(
                    title = {
                        Text(stringResource(R.string.spambox_selected, state.selectedIds.size))
                    },
                    navigationIcon = {
                        IconButton(
                            onClick = onExitSelection,
                            modifier = Modifier.semantics {
                                contentDescription = exitSelectionDesc
                            },
                        ) {
                            Icon(Icons.Filled.Close, contentDescription = null)
                        }
                    },
                    actions = {
                        TextButton(onClick = onSelectAll) {
                            Text(stringResource(R.string.spambox_select_all))
                        }
                    },
                )
            } else {
                TopAppBar(
                    title = {
                        Column {
                            Text(stringResource(R.string.spambox_title))
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = stringResource(R.string.spambox_subtitle, state.messages.size),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                RetentionInfoButton()
                            }
                        }
                    },
                    navigationIcon = {
                        IconButton(
                            onClick = onBack,
                            modifier = Modifier.semantics {
                                contentDescription = BACK_CONTENT_DESCRIPTION
                            },
                        ) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null)
                        }
                    },
                    // 搜索条常驻在内容区顶部(无展开页),顶栏不再放空转图标
                    // (原搜索图标 onClick 为空操作,点击无反馈——撤,批次二处置)。
                )
            }
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
        bottomBar = {
            if (state.selectionMode && state.selectedIds.isNotEmpty()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.surfaceContainer)
                        .padding(horizontal = MessagingSpacing.l, vertical = MessagingSpacing.m),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(onClick = {
                        val ids = state.selectedIds.toList()
                        onBatchRestore(ids)
                        onExitSelection()
                        scope.launch {
                            snackbarHostState.showSnackbar(
                                message = batchRestoredSnack.format(ids.size),
                            )
                        }
                    }) {
                        Text(stringResource(R.string.spambox_batch_restore))
                    }
                    TextButton(onClick = { pendingDeleteIds = state.selectedIds.toList() }) {
                        Text(
                            text = stringResource(R.string.spambox_action_delete),
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                }
            }
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            if (!state.selectionMode) {
                SearchAndFilterBar(
                    query = state.query,
                    onQueryChange = onQueryChange,
                    tier = state.tier,
                    onTierChange = onTierChange,
                    counts = TierCounts(
                        all = state.messages.size,
                        suspect = state.messages.count { !it.isConfirmedSpam() },
                        confirmed = state.messages.count { it.isConfirmedSpam() },
                    ),
                )
            }
            when {
                state.loading -> SkeletonList(modifier = Modifier.weight(1f))
                state.error -> ErrorState(
                    onRetry = onRetry,
                    modifier = Modifier.weight(1f),
                )
                state.messages.isEmpty() -> EmptyState(
                    onBack = onBack,
                    modifier = Modifier.weight(1f),
                )
                visible.isEmpty() -> NoResultState(
                    query = state.query,
                    onClearSearch = { onQueryChange("") },
                    modifier = Modifier.weight(1f),
                )
                else -> LazyColumn(
                    modifier = Modifier
                        .weight(1f)
                        .testTag(SPAMBOX_LIST_TAG),
                ) {
                    items(visible, key = { it.messageId }) { message ->
                        SpamRow(
                            message = message,
                            selectionMode = state.selectionMode,
                            selected = message.messageId in state.selectedIds,
                            onMarkNotSpam = { allow -> onMarkNotSpam(message.messageId, allow) },
                            onDelete = { pendingDeleteId = message.messageId },
                            onLongPress = { onRowLongPress(message.messageId) },
                            onToggle = { onToggleSelected(message.messageId) },
                            onShowSnack = { text, actionLabel, onAction ->
                                scope.launch {
                                    val result = snackbarHostState.showSnackbar(
                                        message = text,
                                        actionLabel = actionLabel,
                                        duration = androidx.compose.material3.SnackbarDuration.Long,
                                    )
                                    if (result == SnackbarResult.ActionPerformed) onAction()
                                }
                            },
                        )
                    }
                }
            }
        }
    }

    if (pendingDeleteId != null) {
        DeleteConfirmDialog(
            title = stringResource(R.string.spambox_delete_title),
            body = stringResource(R.string.spambox_delete_body),
            onConfirm = {
                val id = pendingDeleteId
                pendingDeleteId = null
                if (id != null) {
                    onDelete(id)
                    scope.launch { snackbarHostState.showSnackbar(deletedSnack) }
                }
            },
            onDismiss = { pendingDeleteId = null },
        )
    }
    if (pendingDeleteIds != null) {
        DeleteConfirmDialog(
            title = stringResource(R.string.spambox_delete_title),
            body = stringResource(R.string.spambox_delete_body),
            onConfirm = {
                val ids = pendingDeleteIds
                pendingDeleteIds = null
                if (ids != null) {
                    onBatchDelete(ids)
                    onExitSelection()
                    scope.launch {
                        snackbarHostState.showSnackbar(batchDeletedSnack.format(ids.size))
                    }
                }
            },
            onDismiss = { pendingDeleteIds = null },
        )
    }
}

private data class TierCounts(val all: Int, val suspect: Int, val confirmed: Int)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RetentionInfoButton() {
    val tooltipState = rememberTooltipState(isPersistent = true)
    TooltipBox(
        positionProvider = TooltipDefaults.rememberPlainTooltipPositionProvider(),
        tooltip = {
            PlainTooltip {
                Text(stringResource(R.string.spambox_tip_retain_body))
            }
        },
        state = tooltipState,
    ) {
        IconButton(
            onClick = { /* PlainTooltip 点按切换由 TooltipBox 托管 */ },
            modifier = Modifier.size(MessagingSpacing.xl + MessagingSpacing.xs),
        ) {
            Icon(
                Icons.Filled.Info,
                contentDescription = stringResource(R.string.spambox_tip_retain_title),
                modifier = Modifier.size(MessagingSpacing.l),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SearchAndFilterBar(
    query: String,
    onQueryChange: (String) -> Unit,
    tier: SpamTierFilter,
    onTierChange: (SpamTierFilter) -> Unit,
    counts: TierCounts,
) {
    var searchFocused by remember { mutableStateOf(false) }
    val clearSearchDesc = stringResource(R.string.spambox_clear_search_content_desc)
    OutlinedTextField(
        value = query,
        onValueChange = onQueryChange,
        placeholder = { Text(stringResource(R.string.spambox_search_hint)) },
        leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
        trailingIcon = {
            if (query.isNotEmpty()) {
                IconButton(
                    onClick = { onQueryChange("") },
                    modifier = Modifier.semantics {
                        contentDescription = clearSearchDesc
                        this.selected = searchFocused
                    },
                ) {
                    Icon(Icons.Filled.Close, contentDescription = null)
                }
            }
        },
        singleLine = true,
        shape = RoundedCornerShape(50),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = MessagingSpacing.l, vertical = MessagingSpacing.s),
    )
    val options = listOf(
        SpamTierFilter.ALL to stringResource(R.string.spambox_filter_all) + " ${counts.all}",
        SpamTierFilter.SUSPECT to stringResource(R.string.spambox_filter_suspect) + " ${counts.suspect}",
        SpamTierFilter.CONFIRMED to stringResource(R.string.spambox_filter_confirmed) + " ${counts.confirmed}",
    )
    SingleChoiceSegmentedButtonRow(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = MessagingSpacing.l, vertical = MessagingSpacing.xs),
    ) {
        options.forEachIndexed { index, (value, label) ->
            SegmentedButton(
                selected = tier == value,
                onClick = { onTierChange(value) },
                shape = SegmentedButtonDefaults.itemShape(index = index, count = options.size),
                label = { Text(label, maxLines = 1) },
            )
        }
    }
}

@Composable
private fun SkeletonList(modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = MessagingSpacing.l, vertical = MessagingSpacing.m)
            .testTag(SPAMBOX_LOADING_TAG),
        verticalArrangement = Arrangement.spacedBy(MessagingSpacing.m),
    ) {
        repeat(3) {
            Row(horizontalArrangement = Arrangement.spacedBy(MessagingSpacing.m)) {
                Box(
                    Modifier
                        .size(MessagingRow.minHeight)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.surfaceContainerHighest),
                )
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(MessagingSpacing.s),
                ) {
                    SkeletonBar(Modifier.fillMaxWidth(0.45f))
                    SkeletonBar(Modifier.fillMaxWidth(0.9f))
                    SkeletonBar(Modifier.fillMaxWidth(0.6f))
                }
            }
        }
        Text(
            text = stringResource(R.string.spambox_loading),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.align(Alignment.CenterHorizontally),
        )
    }
}

@Composable
private fun SkeletonBar(modifier: Modifier = Modifier) {
    Box(
        modifier
            .height(MessagingSpacing.m)
            .clip(RoundedCornerShape(MessagingSpacing.s))
            .background(MaterialTheme.colorScheme.surfaceContainerHighest),
    )
}

@Composable
private fun ErrorState(onRetry: () -> Unit, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(MessagingSpacing.xl)
            .testTag(SPAMBOX_ERROR_TAG),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(
            text = stringResource(R.string.spambox_load_failed),
            style = MaterialTheme.typography.titleMedium,
        )
        Spacer(Modifier.height(MessagingSpacing.s))
        Text(
            text = stringResource(R.string.spambox_load_failed_hint),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(MessagingSpacing.l))
        TextButton(onClick = onRetry) {
            Text(stringResource(R.string.spambox_retry))
        }
    }
}

@Composable
private fun EmptyState(onBack: () -> Unit, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(MessagingSpacing.xl)
            .testTag(SPAMBOX_EMPTY_TAG),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(
            text = stringResource(R.string.spambox_empty),
            style = MaterialTheme.typography.titleMedium,
        )
        Spacer(Modifier.height(MessagingSpacing.s))
        Text(
            text = stringResource(R.string.spambox_empty_hint),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(MessagingSpacing.l))
        TextButton(onClick = onBack) {
            Text(stringResource(R.string.spambox_back_to_list))
        }
    }
}

@Composable
private fun NoResultState(
    query: String,
    onClearSearch: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(MessagingSpacing.xl)
            .testTag(SPAMBOX_NO_RESULT_TAG),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(
            text = stringResource(R.string.spambox_no_result),
            style = MaterialTheme.typography.titleMedium,
        )
        Spacer(Modifier.height(MessagingSpacing.s))
        Text(
            text = stringResource(R.string.spambox_no_result_hint, query),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(MessagingSpacing.s))
        TextButton(onClick = onClearSearch) {
            Text(stringResource(R.string.spambox_clear_search))
        }
    }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun SpamRow(
    message: SpamMessage,
    selectionMode: Boolean,
    selected: Boolean,
    onMarkNotSpam: (allowSender: Boolean) -> Unit,
    onDelete: () -> Unit,
    onLongPress: () -> Unit,
    onToggle: () -> Unit,
    onShowSnack: (text: String, actionLabel: String, onAction: () -> Unit) -> Unit,
) {
    // u10:翻案确认框行局部状态(勾选「同时放行该发件人」,默认不勾)。
    var confirmNotSpam by remember { mutableStateOf(false) }
    val restoredSnack = stringResource(R.string.spambox_restored_snack)
    val undoLabel = stringResource(R.string.spambox_undo)
    val borderModifier = if (selected) {
        Modifier.border(
            width = MessagingSpacing.xxs,
            color = MaterialTheme.colorScheme.primary,
            shape = RoundedCornerShape(MessagingSpacing.l),
        )
    } else {
        Modifier
    }
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = MessagingSpacing.l, vertical = MessagingSpacing.xs)
            .then(borderModifier)
            .combinedClickable(
                onClick = { if (selectionMode) onToggle() },
                onLongClick = onLongPress,
            )
            .testTag(SPAMBOX_ROW_TAG),
    ) {
        Row(
            modifier = Modifier.padding(MessagingSpacing.m),
            verticalAlignment = Alignment.Top,
        ) {
            if (selectionMode) {
                Checkbox(
                    checked = selected,
                    onCheckedChange = { onToggle() },
                    modifier = Modifier.padding(end = MessagingSpacing.s),
                )
            } else {
                Box(
                    modifier = Modifier
                        .size(MessagingSpacing.xl)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primaryContainer),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = message.senderDestination?.take(1)
                            ?: stringResource(R.string.spambox_unknown_sender).take(1),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                    )
                }
                Spacer(Modifier.size(MessagingSpacing.m))
            }
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = message.senderDestination
                            ?: stringResource(R.string.spambox_unknown_sender),
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.size(MessagingSpacing.s))
                    Text(
                        text = formatReceived(message.receivedTimestamp),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Text(
                    text = message.snippet ?: "",
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = SPAMBOX_SNIPPET_MAX_LINES,
                    overflow = TextOverflow.Ellipsis,
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(MessagingSpacing.s),
                    modifier = Modifier.padding(top = MessagingSpacing.s),
                ) {
                    TierChip(message)
                    ScoreChip(message)
                    ConfidenceBar(
                        score = message.score,
                        modifier = Modifier.weight(1f),
                    )
                }
                if (!selectionMode) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                    ) {
                        TextButton(
                            onClick = { confirmNotSpam = true },
                            modifier = Modifier.testTag(SPAMBOX_NOT_SPAM_TAG),
                        ) {
                            Text(stringResource(R.string.spambox_action_not_spam))
                        }
                        TextButton(
                            onClick = onDelete,
                            modifier = Modifier.testTag(SPAMBOX_DELETE_TAG),
                        ) {
                            Text(
                                text = stringResource(R.string.spambox_action_delete),
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                    }
                }
            }
        }
    }
    if (confirmNotSpam) {
        NotSpamConfirmDialog(
            sender = message.senderDestination ?: stringResource(R.string.spambox_unknown_sender),
            onConfirm = { allowSender ->
                confirmNotSpam = false
                onMarkNotSpam(allowSender)
                onShowSnack(restoredSnack, undoLabel) { /* 翻案无回滚面(会话已补推) */ }
            },
            onDismiss = { confirmNotSpam = false },
        )
    }
}

@Composable
private fun TierChip(message: SpamMessage) {
    val (container, content) = if (message.isConfirmedSpam()) {
        MaterialTheme.colorScheme.errorContainer to MaterialTheme.colorScheme.onErrorContainer
    } else {
        MaterialTheme.colorScheme.tertiaryContainer to MaterialTheme.colorScheme.onTertiaryContainer
    }
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(container)
            .padding(horizontal = MessagingSpacing.s, vertical = MessagingSpacing.xxs),
    ) {
        Text(
            text = stringResource(
                if (message.isConfirmedSpam()) R.string.spambox_tier_confirmed else R.string.spambox_tier_suspect,
            ),
            style = MaterialTheme.typography.labelSmall,
            color = content,
        )
    }
}

@Composable
private fun ScoreChip(message: SpamMessage) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(MaterialTheme.colorScheme.surfaceContainerHighest)
            .padding(horizontal = MessagingSpacing.s, vertical = MessagingSpacing.xxs),
    ) {
        Text(
            text = stringResource(R.string.spambox_score, formatPercent(message.score)),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}

@Composable
private fun ConfidenceBar(score: Float, modifier: Modifier = Modifier) {
    val fraction = score.coerceIn(0f, 1f)
    Box(
        modifier
            .height(MessagingSpacing.xs)
            .clip(RoundedCornerShape(50))
            .background(MaterialTheme.colorScheme.surfaceContainerHighest),
    ) {
        Box(
            Modifier
                .fillMaxHeight()
                .fillMaxWidth(fraction)
                .clip(RoundedCornerShape(50))
                .background(
                    if (fraction >= CONFIRMED_THRESHOLD_FOR_BAR) {
                        MaterialTheme.colorScheme.error
                    } else {
                        MaterialTheme.colorScheme.primary
                    },
                ),
        )
    }
}

private const val CONFIRMED_THRESHOLD_FOR_BAR = 0.8f

private fun formatPercent(score: Float): String =
    "${(score.coerceIn(0f, 1f) * 100).toInt()}%"

/** 判定来源文案(None/未知行回退「来源未知」;手动标记行 score=1 呈现)。 */
@Composable
private fun basisLabel(source: SpamSource): String = stringResource(
    when (source) {
        SpamSource.MODEL -> R.string.spambox_basis_model
        SpamSource.RULES -> R.string.spambox_basis_rules
        SpamSource.NONE -> R.string.spambox_basis_manual
    },
)

/** u10:「不是垃圾」确认框(勾选「同时放行该发件人」→ 发件人放行名单;默认不勾)。 */
@Composable
private fun NotSpamConfirmDialog(
    sender: String,
    onConfirm: (allowSender: Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    var allowSender by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = {
            Icon(Icons.Filled.Check, contentDescription = null)
        },
        title = { Text(stringResource(R.string.spambox_action_not_spam) + "?") },
        text = {
            Column {
                Text(stringResource(R.string.spambox_not_spam_confirm))
                Text(
                    text = sender,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(
                        checked = allowSender,
                        onCheckedChange = { allowSender = it },
                    )
                    Text(stringResource(R.string.spambox_not_spam_allow_sender))
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onConfirm(allowSender) },
                modifier = Modifier.testTag(SPAMBOX_CONFIRM_TAG),
            ) {
                Text(stringResource(R.string.spambox_confirm))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.spambox_cancel))
            }
        },
    )
}

@Composable
private fun DeleteConfirmDialog(
    title: String,
    body: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(body) },
        confirmButton = {
            TextButton(
                onClick = onConfirm,
                modifier = Modifier.testTag(SPAMBOX_DELETE_CONFIRM_TAG),
            ) {
                Text(
                    text = stringResource(R.string.spambox_action_delete),
                    color = MaterialTheme.colorScheme.error,
                )
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.spambox_cancel))
            }
        },
    )
}

/** 接收时间简式(MM-dd HH:mm;已拦截低频浏览面,不做日历聚合)。 */
internal fun formatReceived(timestampMillis: Long): String =
    SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(timestampMillis))

// testTag 面(冒烟测试的语义节点锚;R6 惯例——非文本断言走 tag)。
internal const val SPAMBOX_EMPTY_TAG = "spambox_empty"
internal const val SPAMBOX_LIST_TAG = "spambox_list"
internal const val SPAMBOX_ROW_TAG = "spambox_row"
internal const val SPAMBOX_NOT_SPAM_TAG = "spambox_row_not_spam"
internal const val SPAMBOX_DELETE_TAG = "spambox_row_delete"
internal const val SPAMBOX_LOADING_TAG = "spambox_loading"
internal const val SPAMBOX_ERROR_TAG = "spambox_error"
internal const val SPAMBOX_NO_RESULT_TAG = "spambox_no_result"
internal const val BACK_CONTENT_DESCRIPTION = "spambox_back"
internal const val SPAMBOX_CONFIRM_TAG = "spambox_confirm"
internal const val SPAMBOX_DELETE_CONFIRM_TAG = "spambox_delete_confirm"

private const val SPAMBOX_SNIPPET_MAX_LINES = 2
