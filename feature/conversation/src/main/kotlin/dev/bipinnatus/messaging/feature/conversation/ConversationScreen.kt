package dev.bipinnatus.messaging.feature.conversation

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Description
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.paging.LoadState
import androidx.paging.compose.LazyPagingItems
import androidx.paging.compose.collectAsLazyPagingItems
import androidx.paging.compose.itemKey
import dev.bipinnatus.messaging.core.chatui.ChatComposerAttachment
import dev.bipinnatus.messaging.core.chatui.ChatComposerBar
import dev.bipinnatus.messaging.core.chatui.ChatComposerSim
import dev.bipinnatus.messaging.core.designsystem.MessagingBubble
import dev.bipinnatus.messaging.core.designsystem.MessagingDateSeparator
import dev.bipinnatus.messaging.core.designsystem.MessagingSpacing
import dev.bipinnatus.messaging.core.domain.Message
import dev.bipinnatus.messaging.core.domain.Participant
import dev.bipinnatus.messaging.core.domain.SelfSubscription
import dev.bipinnatus.messaging.core.util.rememberKeyboardVisibleState
import io.github.oikvpqya.compose.fastscroller.VerticalScrollbar
import io.github.oikvpqya.compose.fastscroller.material3.defaultMaterialScrollbarStyle
import kotlinx.coroutines.launch

/** 测试锚点:值与测试文件里的字面量成对,改值视为契约变更。 */
internal object ConversationTestTags {
    const val MessageBubble = "message_bubble"
    const val MessagesPlaceholder = "conversation_messages_empty"
    const val AppendErrorFooter = "conversation_append_error"
    const val DateSeparator = "conversation_date_separator"
    const val PreviewSelectionContainer = "message_preview_selection_container"
    const val TopBarOverflow = "conversation_top_bar_overflow"
    const val MessageActionShare = "message_action_share"
    const val MessageActionCopy = "message_action_copy"
    const val MessageActionDelete = "message_action_delete"
    const val MessageActionOverflow = "message_action_overflow"
}

/** SIM 选择器「自动」项的语义 id:chatui 不解释 subId,选项按 id 归还。 */
private const val AUTO_SIM_ID = "auto"

private const val APPEND_ERROR_KEY = "conversation_append_error_footer"

private fun subscriptionIdOrNull(choiceId: String): Int? =
    if (choiceId == AUTO_SIM_ID) null else choiceId.toIntOrNull()

/**
 * 会话页:消息流 + 发送栏。
 *
 * 行为锚点(实现委托给 ViewModel 与各子件):
 *  - 进入即标记已读,离开持久化草稿(ON_RESUME/ON_PAUSE);
 *  - 消息流 DB 新→旧直喂,`reverseLayout` 把 index 0 停在视觉底部(= 最新在底);
 *  - 多选集合、三态面板与三个对话框的状态都归本页,子件只报告事件。
 */
@Composable
fun ConversationScreen(
    viewModel: ConversationViewModel,
    onBack: () -> Unit,
    mediaPickerPanel: MediaPickerPanelSlot,
    modifier: Modifier = Modifier,
    onOpenAttachment: (uri: String, contentType: String) -> Unit = { _, _ -> },
    onOpenPeopleAndOptions: () -> Unit = {},
    onDial: (destination: String) -> Unit = {},
    onAddContact: (destination: String) -> Unit = {},
    onForwardMessage: (message: Message) -> Unit = {},
) {
    val title by viewModel.title.collectAsStateWithLifecycle()
    val selfSubscriptions by viewModel.selfSubscriptions.collectAsStateWithLifecycle()
    val options by viewModel.options.collectAsStateWithLifecycle()
    val otherParticipant by viewModel.otherParticipant.collectAsStateWithLifecycle()
    val participants by viewModel.participants.collectAsStateWithLifecycle()
    val selfParticipants by viewModel.selfParticipants.collectAsStateWithLifecycle()
    val rows = viewModel.pagedRows.collectAsLazyPagingItems()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var selectedIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    val inSelectionMode = selectedIds.isNotEmpty()
    // 选中集从分页快照派生(多选必然先长按可见气泡,选中集 ⊆ 已装载页)。
    val selectedMessages = remember(selectedIds, rows.itemSnapshotList.items) {
        rows.itemSnapshotList.items
            .filterIsInstance<ConversationRow.MessageRow>()
            .map { it.message }
            .filter { it.id in selectedIds }
    }
    val singleSelected = selectedMessages.singleOrNull()

    var detailsMessage by remember { mutableStateOf<Message?>(null) }
    var deleteCandidates by remember { mutableStateOf<Set<String>?>(null) }
    var showDeleteConversationDialog by remember { mutableStateOf(false) }

    fun toggleSelection(id: String) {
        selectedIds = if (id in selectedIds) selectedIds - id else selectedIds + id
    }

    fun clearSelection() {
        selectedIds = emptySet()
    }

    /** 单条动作的统一收尾:动作完成后退出选择态。 */
    fun consumeSingleSelection(action: (Message) -> Unit) {
        singleSelected?.let(action)
        clearSelection()
    }

    // 选择态按返回 = 先清选中;非选择态返回由系统/Activity 承担。
    BackHandler(enabled = inSelectionMode) { clearSelection() }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { viewModel.onResumedUi() }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { viewModel.onPausedUi() }

    Scaffold(
        modifier = modifier,
        topBar = {
            if (inSelectionMode) {
                MessageSelectionTopBar(
                    selectedCount = selectedIds.size,
                    single = singleSelected,
                    selectionHasAttachments = selectedMessages.any { it.attachments.isNotEmpty() },
                    actions = SelectionActions(
                        onClear = ::clearSelection,
                        onShare = { consumeSingleSelection { shareMessage(context, it) } },
                        onForward = { consumeSingleSelection(onForwardMessage) },
                        onSaveAttachments = {
                            val toSave = selectedMessages.flatMap { it.attachments }
                            scope.launch {
                                showAttachmentSaveToast(
                                    context,
                                    saveAttachmentsToStorage(context, toSave),
                                )
                            }
                            clearSelection()
                        },
                        onCopy = {
                            consumeSingleSelection { copyMessageText(context, it.text.orEmpty()) }
                        },
                        onViewDetails = { consumeSingleSelection { detailsMessage = it } },
                        onResend = { consumeSingleSelection { viewModel.resendMessage(it.id) } },
                        onDownload = { consumeSingleSelection { viewModel.redownloadMms(it.id) } },
                        onDelete = {
                            deleteCandidates = selectedIds
                            clearSelection()
                        },
                    ),
                )
            } else {
                ConversationTopBar(
                    title = title,
                    archived = options?.archived == true,
                    otherParticipant = otherParticipant,
                    onBack = onBack,
                    onOpenPeopleAndOptions = onOpenPeopleAndOptions,
                    onDial = onDial,
                    onAddContact = onAddContact,
                    onArchive = {
                        viewModel.archiveConversation()
                        onBack()
                    },
                    onUnarchive = viewModel::unarchiveConversation,
                    onRequestDeleteConversation = { showDeleteConversationDialog = true },
                )
            }
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .padding(padding)
                .fillMaxSize(),
        ) {
            MessageListSection(
                rows = rows,
                selectedIds = selectedIds,
                inSelectionMode = inSelectionMode,
                multiSubscription = selfSubscriptions.size >= 2,
                selfParticipants = selfParticipants,
                onOpenAttachment = onOpenAttachment,
                onToggleSelection = ::toggleSelection,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
            )
            ComposerSection(
                viewModel = viewModel,
                subscriptions = selfSubscriptions,
                mediaPickerPanel = mediaPickerPanel,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }

    deleteCandidates?.let { ids ->
        DeleteMessagesDialog(
            onDismiss = { deleteCandidates = null },
            onConfirm = {
                deleteCandidates = null
                viewModel.deleteMessages(ids)
            },
        )
    }
    detailsMessage?.let { message ->
        MessageDetailsDialog(
            message = message,
            participants = participants,
            selfParticipants = selfParticipants,
            activeSubCount = selfSubscriptions.size,
            onDismiss = { detailsMessage = null },
        )
    }
    if (showDeleteConversationDialog) {
        DeleteConversationDialog(
            onDismiss = { showDeleteConversationDialog = false },
            onConfirm = {
                showDeleteConversationDialog = false
                viewModel.deleteConversation()
                onBack()
            },
        )
    }
}

/**
 * 消息流区:分页列表 + 空/载/错位 + 快滚条。
 *
 * 「现在」在消息集变化时刷新(`itemCount` 变化 = 新到或删除);占位符开启后翻页不改
 * `itemCount`,滚动不会刷新时间。时间标签因此冻结到下一次消息集变化。
 */
@Composable
private fun MessageListSection(
    rows: LazyPagingItems<ConversationRow>,
    selectedIds: Set<String>,
    inSelectionMode: Boolean,
    multiSubscription: Boolean,
    selfParticipants: List<Participant>,
    onOpenAttachment: (uri: String, contentType: String) -> Unit,
    onToggleSelection: (id: String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val nowMillis = remember(rows.itemCount) { System.currentTimeMillis() }
    val listState = rememberLazyListState()

    Box(modifier = modifier) {
        if (rows.itemCount == 0) {
            MessagesPlaceholder(
                loading = rows.loadState.refresh is LoadState.Loading,
                failed = rows.loadState.refresh is LoadState.Error,
                onRetry = { rows.retry() },
                modifier = Modifier.matchParentSize(),
            )
        } else {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                // 分页数据契约是 DESC 新→旧:index 0 停靠视觉底部 = 最新在底。
                // 快滚条用反向适配器对齐方向(ReverseScrollbarAdapter),列表方向不动。
                reverseLayout = true,
                // 行距由行自带顶距表达(按聚簇派生),列表级等距不设。
                contentPadding = PaddingValues(MessagingSpacing.s),
            ) {
                items(
                    count = rows.itemCount,
                    key = rows.itemKey { it.key },
                    // 消息行/分隔行分档复用;未装载占位(null)自成一档,固定高度保持几何。
                    contentType = { index ->
                        when (rows[index]) {
                            is ConversationRow.MessageRow -> "message"
                            is ConversationRow.DateSeparator -> "separator"
                            null -> null
                        }
                    },
                ) { index ->
                    when (val row = rows[index]) {
                        null -> Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(MessagingBubble.placeholderRowHeight),
                        )

                        is ConversationRow.MessageRow -> MessageBubbleRow(
                            message = row.message,
                            onOpenAttachment = onOpenAttachment,
                            simName = simSubscriptionName(
                                message = row.message,
                                multiSubscription = multiSubscription,
                                selfParticipants = selfParticipants,
                            ),
                            cluster = clusterOf(
                                older = rows.messageRowAt(index + 1),
                                current = row.message,
                                newer = rows.messageRowAt(index - 1),
                            ),
                            selected = row.message.id in selectedIds,
                            selectionMode = inSelectionMode,
                            onToggleSelection = { onToggleSelection(row.message.id) },
                            nowMillis = nowMillis,
                        )

                        is ConversationRow.DateSeparator -> DateSeparatorLabel(
                            dateTimestamp = row.dateTimestamp,
                            nowMillis = nowMillis,
                        )
                    }
                }
                // append 失败 = 已到最旧端却没有更多数据;reverseLayout 下该页脚渲染在顶部。
                if (rows.loadState.append is LoadState.Error) {
                    item(key = APPEND_ERROR_KEY) {
                        AppendErrorFooter(onRetry = { rows.retry() })
                    }
                }
            }
            VerticalScrollbar(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .fillMaxHeight(),
                adapter = rememberReverseScrollbarAdapter(listState),
                style = defaultMaterialScrollbarStyle(),
            )
        }
    }
}

/** 取 index 处的消息行;越界、未装载占位、日期分隔行一律返回 null(即不同簇)。 */
private fun LazyPagingItems<ConversationRow>.messageRowAt(index: Int): Message? {
    if (index !in 0 until itemCount) return null
    return (this[index] as? ConversationRow.MessageRow)?.message
}

/**
 * 空态/加载位/错误位。分页代际切换(refresh Loading)期间旧行持续可见,只在"无行可画"
 * 时才落这里;refresh 失败且无行 = 错误文案 + 重试。
 */
@Composable
private fun MessagesPlaceholder(
    loading: Boolean,
    failed: Boolean,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.testTag(ConversationTestTags.MessagesPlaceholder),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (failed) {
            Text(
                text = stringResource(R.string.conversation_messages_error_text),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.error,
            )
            TextButton(onClick = onRetry) {
                Text(stringResource(R.string.conversation_messages_retry))
            }
        } else {
            Text(
                text = stringResource(
                    if (loading) {
                        R.string.conversation_messages_loading_text
                    } else {
                        R.string.conversation_empty_text
                    },
                ),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** append 失败页脚:滚到最旧端仍无更多数据时给出重试入口。 */
@Composable
private fun AppendErrorFooter(onRetry: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(MessagingSpacing.s)
            .testTag(ConversationTestTags.AppendErrorFooter),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = stringResource(R.string.conversation_messages_error_text),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.error,
        )
        TextButton(onClick = onRetry) {
            Text(stringResource(R.string.conversation_messages_retry))
        }
    }
}

/** 居中日期分隔行。 */
@Composable
private fun DateSeparatorLabel(dateTimestamp: Long, nowMillis: Long) {
    val context = LocalContext.current
    Text(
        text = dateSeparatorLabel(context, dateTimestamp, nowMillis),
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = MessagingDateSeparator.verticalPadding)
            .testTag(ConversationTestTags.DateSeparator),
        textAlign = TextAlign.Center,
    )
}

/**
 * 底部输入区:composer 胶囊 + 附件面板 + 键盘/面板互斥。三态展开状态归本段所有
 * (`rememberSaveable`),面板组合与否由它唯一决定。
 *
 * `draftText` 只在这里读取——键击的失效范围因此收在本段,不会惊动消息列表;
 * 待发附件的展示映射按 `attachments` 键控,避免每次键击重建列表。
 */
@Composable
private fun ComposerSection(
    viewModel: ConversationViewModel,
    subscriptions: List<SelfSubscription>,
    mediaPickerPanel: MediaPickerPanelSlot,
    modifier: Modifier = Modifier,
) {
    val draftText by viewModel.draftText.collectAsStateWithLifecycle()
    val attachments by viewModel.attachments.collectAsStateWithLifecycle()
    val sendAllowed by viewModel.sendAllowed.collectAsStateWithLifecycle()
    val selectedSubId by viewModel.selectedSubId.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var expansion by rememberSaveable { mutableStateOf(ComposerPanelExpansion.COLLAPSED) }
    val panelExpanded = expansion != ComposerPanelExpansion.COLLAPSED

    val multiSubscription = subscriptions.size >= 2
    val autoLabel = stringResource(R.string.conversation_compose_account_auto)
    val slotLabelOf: (Int) -> String = { ordinal ->
        context.getString(R.string.conversation_compose_account_slot, ordinal)
    }
    // 订阅选项只在订阅集/选中项/文案变化时重建,不随键击重组重复分配。
    val simChoices = remember(subscriptions, selectedSubId, autoLabel) {
        if (multiSubscription) {
            listOf(ChatComposerSim(id = AUTO_SIM_ID, label = autoLabel)) +
                subscriptions.mapIndexed { index, subscription ->
                    ChatComposerSim(
                        id = subscription.subId.toString(),
                        label = accountSlotLabel(subscription, index, slotLabelOf),
                    )
                }
        } else {
            emptyList()
        }
    }
    val simSelectionLabel = if (multiSubscription) {
        selectedAccountLabel(selectedSubId, subscriptions, autoLabel, slotLabelOf)
    } else {
        null
    }
    val attachmentChips = remember(attachments) {
        attachments.map { attachment ->
            val image = isImageContentType(attachment.contentType)
            ChatComposerAttachment(
                id = attachment.uri,
                imageUri = attachment.uri.takeIf { image },
                label = if (image) {
                    context.getString(R.string.conversation_attachment_image)
                } else {
                    attachmentTypeLabel(attachment.contentType)
                },
            )
        }
    }

    Column(modifier = modifier.imePadding()) {
        ChatComposerBar(
            text = draftText,
            onTextChange = viewModel::onDraftTextChange,
            onSend = viewModel::send,
            // 附件键 = 切换请求:面板开时收、关时开(判向在本段,它是 expansion 的所有者)。
            onAttach = {
                expansion = if (panelExpanded) {
                    ComposerPanelExpansion.COLLAPSED
                } else {
                    ComposerPanelExpansion.HALF
                }
            },
            // 附件键的加号→叉观感跟随真实面板态,组件内不再自揣。
            panelExpanded = panelExpanded,
            // 禁发态下输入框保持禁用(非默认短信应用)。
            enabled = sendAllowed,
            // 纯附件消息也可发送:按钮合法性 = 有文本或有附件(且允许发送)。
            sendEnabled = sendAllowed && (draftText.isNotBlank() || attachments.isNotEmpty()),
            placeholder = if (sendAllowed) {
                stringResource(R.string.conversation_compose_placeholder)
            } else {
                stringResource(R.string.conversation_send_disabled_not_default)
            },
            attachLabel = stringResource(R.string.conversation_compose_attach),
            sendLabel = stringResource(R.string.conversation_compose_send),
            attachIcon = Icons.Filled.Add,
            sendIcon = Icons.AutoMirrored.Filled.Send,
            attachments = attachmentChips,
            onRemoveAttachment = viewModel::removeAttachment,
            removeAttachmentLabel = stringResource(R.string.conversation_compose_remove_attachment),
            attachmentRemoveIcon = Icons.Filled.Close,
            attachmentTypeIcon = Icons.Filled.Description,
            // SIM 尾部按钮与选择器:单卡/零卡时整件不组合。
            sims = simChoices,
            selectedSimLabel = simSelectionLabel,
            onSimSelect = { sim -> viewModel.selectSubId(subscriptionIdOrNull(sim.id)) },
        )

        // 面板展开即收键盘。
        val focusManager = LocalFocusManager.current
        LaunchedEffect(panelExpanded) {
            if (panelExpanded) {
                focusManager.clearFocus()
            }
        }

        // 键盘一弹出就收面板。
        val isKeyboardVisible by rememberKeyboardVisibleState()
        LaunchedEffect(isKeyboardVisible) {
            if (isKeyboardVisible) {
                expansion = ComposerPanelExpansion.COLLAPSED
            }
        }

        // 面板缝(MediaPickerPanelSlot):选择即时回调入 VM 待发集;
        // 收面 = 附件键切换请求 / 返回 / 拖拽(onDismiss)。
        AnimatedVisibility(
            visible = panelExpanded,
            enter = expandVertically(expandFrom = Alignment.Top),
            exit = shrinkVertically(shrinkTowards = Alignment.Top),
            label = "attachment_panel",
        ) {
            mediaPickerPanel(
                attachments.map { MediaPick(it.uri, it.contentType) },
                { pick -> viewModel.addAttachment(pick.uri, pick.contentType) },
                viewModel::removeAttachment,
                { expansion = ComposerPanelExpansion.COLLAPSED },
                expansion,
                { reported -> expansion = reducePanelExpansion(expansion, reported) },
            )
        }
    }
}

@Composable
private fun DeleteMessagesDialog(onDismiss: () -> Unit, onConfirm: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.message_delete_confirmation_title)) },
        text = { Text(stringResource(R.string.message_delete_confirmation_text)) },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text(stringResource(R.string.message_action_delete_message))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(android.R.string.cancel))
            }
        },
    )
}

@Composable
private fun DeleteConversationDialog(onDismiss: () -> Unit, onConfirm: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.people_options_delete_confirmation_title)) },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text(stringResource(R.string.people_options_delete_confirm))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.people_options_delete_cancel))
            }
        },
    )
}
