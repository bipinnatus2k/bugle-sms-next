package dev.bipinnatus.messaging.feature.conversation

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Text as M3Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.paging.compose.collectAsLazyPagingItems
import androidx.paging.compose.itemKey
import coil3.compose.AsyncImage
import dev.bipinnatus.messaging.core.chatui.ChatBubble
import dev.bipinnatus.messaging.core.chatui.ChatBubbleAction
import dev.bipinnatus.messaging.core.chatui.ChatBubbleActionOverlay
import dev.bipinnatus.messaging.core.chatui.ChatBubbleCluster
import dev.bipinnatus.messaging.core.chatui.showsMeta
import dev.bipinnatus.messaging.core.designsystem.MessagingBubble
import dev.bipinnatus.messaging.core.designsystem.MessagingShapes
import dev.bipinnatus.messaging.core.designsystem.MessagingSpacing
import dev.bipinnatus.messaging.core.domain.Message
import io.github.oikvpqya.compose.fastscroller.VerticalScrollbar
import io.github.oikvpqya.compose.fastscroller.material3.defaultMaterialScrollbarStyle
import kotlinx.coroutines.launch

/**
 * 会话页(U2,phase-5):消息流 + 发送栏,Compose 化的 ConversationActivity 内容。
 *
 * 行为锚点(全部零漂移,委托层负责):
 *  - 进入即标记已读(旧 setConversationFocus → MarkAsReadAction 链);
 *  - 草稿:进入加载、编辑跟随、离开持久化(VM 的 DisposableEffect);
 *  - 消息流:DB 新→旧直喂(B1:reverseLayout 的 index 0 停靠底部 = 最新在底;
 *    旧码的游标翻转语义由 reverseLayout 承载)。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConversationScreen(
    viewModel: ConversationViewModel,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    onOpenAttachment: (uri: String, contentType: String) -> Unit = { _, _ -> },
    onOpenPeopleAndOptions: () -> Unit = {},
    onDial: (destination: String) -> Unit = {},
    onAddContact: (destination: String) -> Unit = {},
    onForwardMessage: (message: Message) -> Unit = {},
    // U4 面板缝(hygiene T2.2):附件选择器 UI 由 :app 注入(见 MediaPickerPanelSlot)。
    mediaPickerPanel: MediaPickerPanelSlot,
) {
    // S10/T10.2:消息流分页读面(LazyPagingItems)——数据契约不变(DESC 新→旧,
    // reverseLayout 承载视觉翻转),跨日分隔行在 VM 的 insertSeparators 派生;
    // FastScroll 快滚条挂同列表状态(见下方消息流 Box)。
    val rows = viewModel.pagedRows.collectAsLazyPagingItems()
    val draftText by viewModel.draftText.collectAsStateWithLifecycle()
    val attachments by viewModel.attachments.collectAsStateWithLifecycle()
    val title by viewModel.title.collectAsStateWithLifecycle()
    val selfSubs by viewModel.selfSubscriptions.collectAsStateWithLifecycle()
    val selectedSubId by viewModel.selectedSubId.collectAsStateWithLifecycle()
    val options by viewModel.options.collectAsStateWithLifecycle()
    // S11/T11.3:发送面可用性(非默认短信应用禁发)。
    val sendAllowed by viewModel.sendAllowed.collectAsStateWithLifecycle()
    val otherParticipant by viewModel.otherParticipant.collectAsStateWithLifecycle()
    val participants by viewModel.participants.collectAsStateWithLifecycle()
    val selfParticipants by viewModel.selfParticipants.collectAsStateWithLifecycle()
    val context = androidx.compose.ui.platform.LocalContext.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()

    // S7a.5 P-B(用户裁决改版)→ ③ 改版:长按气泡 = 弹操作浮层,浮层首项「多选」才进多选
    // (①§9.1 的契约;旧单消息 ActionMode 的语义仍由选择模式顶栏承载,
    // ConversationFragment.java:270-362)——顶栏换选中工具条,点击翻选,支持多选;单条动作
    // 仅对恰好选中一条时可见,删除对任意选中集生效。
    var selectedIds by androidx.compose.runtime.remember {
        androidx.compose.runtime.mutableStateOf<Set<String>>(emptySet())
    }
    val inSelectionMode = selectedIds.isNotEmpty()
    // 选中消息从分页快照取(多选必然先长按可见气泡,选中集 ⊆ 已装载页;跨页 id 集)。
    val selectedMessages = rows.itemSnapshotList.items
        .filterIsInstance<ConversationRow.MessageRow>()
        .map { it.message }
        .filter { it.id in selectedIds }
    val singleSelected = selectedMessages.singleOrNull()
    var detailsMessage by androidx.compose.runtime.remember {
        androidx.compose.runtime.mutableStateOf<Message?>(null)
    }
    var deleteCandidates by androidx.compose.runtime.remember {
        androidx.compose.runtime.mutableStateOf<Set<String>?>(null)
    }
    var showDeleteConversationDialog by androidx.compose.runtime.remember {
        androidx.compose.runtime.mutableStateOf(false)
    }
    fun toggleSelection(id: String) {
        selectedIds = if (id in selectedIds) selectedIds - id else selectedIds + id
    }
    fun clearSelection() {
        selectedIds = emptySet()
    }

    // U4:附件入口 = :feature:mediapicker 面板(legacy ConversationInputManager 的
    // ConversationMediaPicker 承载方式:面板开 → 附件 chips/输入区被面板替换;选中即
    // 入待发集,确认/收起回输入区)。U4-lite 的系统 Photo Picker/OpenDocument 启动器
    // 已删(文档口并入面板文档页签)。
    var showMediaPicker by androidx.compose.runtime.saveable.rememberSaveable {
        androidx.compose.runtime.mutableStateOf(false)
    }

    // 聚焦生命周期(旧 onWindowFocus/onPause 语义):重入重标已读;离开存草稿+解除聚焦。
    androidx.lifecycle.compose.LifecycleEventEffect(androidx.lifecycle.Lifecycle.Event.ON_RESUME) {
        viewModel.onResumedUi()
    }
    androidx.lifecycle.compose.LifecycleEventEffect(androidx.lifecycle.Lifecycle.Event.ON_PAUSE) {
        viewModel.onPausedUi()
    }

    Scaffold(
        modifier = modifier,
        topBar = {
            if (inSelectionMode) {
                MessageSelectionTopBar(
                    selectedCount = selectedIds.size,
                    single = singleSelected,
                    selectionHasAttachments = selectedMessages.any { it.attachments.isNotEmpty() },
                    onClear = { clearSelection() },
                    onShare = {
                        singleSelected?.let { shareMessage(context, it) }
                        clearSelection()
                    },
                    onForward = {
                        singleSelected?.let(onForwardMessage)
                        clearSelection()
                    },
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
                        singleSelected?.text?.let { copyMessageText(context, it) }
                        clearSelection()
                    },
                    onViewDetails = {
                        detailsMessage = singleSelected
                        clearSelection()
                    },
                    onResend = {
                        singleSelected?.let { viewModel.resendMessage(it.id) }
                        clearSelection()
                    },
                    onDownload = {
                        singleSelected?.let { viewModel.redownloadMms(it.id) }
                        clearSelection()
                    },
                    onDelete = {
                        deleteCandidates = selectedIds
                        clearSelection()
                    },
                )
            } else {
                ConversationTopBar(
                    title = title,
                    onBack = onBack,
                    viewModel = viewModel,
                    options = options,
                    otherParticipant = otherParticipant,
                    context = context,
                    onOpenPeopleAndOptions = onOpenPeopleAndOptions,
                    onDial = onDial,
                    onAddContact = onAddContact,
                    onRequestDeleteConversation = { showDeleteConversationDialog = true },
                )
            }
        },
    ) { padding ->
        Column(modifier = Modifier
            .padding(padding)
            .fillMaxSize()) {
            if (selfSubs.size >= 2) {
                SimSelectorRow(
                    subscriptions = selfSubs,
                    selectedSubId = selectedSubId,
                    onSelect = viewModel::selectSubId,
                )
            }
            val listState = rememberLazyListState()
            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    // reverseLayout 必须保留:分页数据契约是 DESC 新→旧,index 0 停靠
                    // 视觉底部 = 最新在底(旧码游标翻转语义由它承载)。此前为对齐快滚
                    // 条方向去掉它,最新消息跑到顶部、显示错乱;正确解是快滚条适配器
                    // 反向(ReverseScrollbarAdapter),列表方向不动。
                    reverseLayout = true,
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    // S7a.5 P-D:跨日插居中日期分隔行(S10/T10.2 起由 VM 的
                    // insertSeparators 派生,判定与 deriveConversationRows 同源)。
                    // 快滚条适配:enablePlaceholders=true 后行数 = 全量,未装载行取到
                    // null——渲染固定高度占位保持几何(滚动条按平均行高估算全量高度,
                    // 空行会使其塌缩);远跳由 jumpThreshold 环绕落点装载。
                    items(count = rows.itemCount, key = rows.itemKey { it.key }) { index ->
                        val row = rows[index]
                        if (row == null) {
                            Box(modifier = Modifier.fillMaxWidth().height(MessagingBubble.placeholderRowHeight))
                            return@items
                        }
                        when (row) {
                            is ConversationRow.MessageRow -> {
                                // ③ §8.5:reverseLayout 下 index 越大越靠上,所以 older = index + 1
                                // (上方)、newer = index - 1(下方);任一侧取到 null(流首、占位未
                                // 装载、日期分隔行)即不同簇。越界(含 index = 0 时的 -1)先在
                                // 外层挡住:`LazyPagingItems` 没有 `getOrNull`(编译器原文见
                                // 交付报告),而裸 `rows[-1]` 不在它的契约里;`rows[i]` 本身
                                // 对占位/未装载返回 null。
                                val older = (if (index + 1 < rows.itemCount) rows[index + 1] else null)
                                    as? ConversationRow.MessageRow
                                val newer = (if (index > 0) rows[index - 1] else null)
                                    as? ConversationRow.MessageRow
                                MessageBubbleRow(
                                    message = row.message,
                                    onOpenAttachment = onOpenAttachment,
                                    simName = simSubscriptionName(
                                        message = row.message,
                                        multiSim = selfSubs.size >= 2,
                                        selfParticipants = selfParticipants,
                                    ),
                                    cluster = clusterOf(older?.message, row.message, newer?.message),
                                    selected = row.message.id in selectedIds,
                                    selectionMode = inSelectionMode,
                                    onToggleSelection = { toggleSelection(row.message.id) },
                                )
                            }
                            is ConversationRow.DateSeparator -> DateSeparatorLabel(
                                row.dateTimestamp,
                                now = System.currentTimeMillis(),
                            )
                        }
                    }
                }
                // S10/T10.2:FastScroll 快滚条(fastscroller 0.3.x;拖拽滚动,无
                // press-to-scroll 跳转语义)。reverseLayout 列表用反向适配器:进度轴
                // 从顶(最旧端)度量,与视觉一致(见 ReverseScrollbarAdapter KDoc)。
                VerticalScrollbar(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .fillMaxHeight(),
                    adapter = rememberReverseScrollbarAdapter(listState),
                    style = defaultMaterialScrollbarStyle(),
                )
            }
            if (showMediaPicker) {
                // U4:附件面板开(面板替位附件 chips/输入区,legacy 输入切换语义);
                // 面板本体经 mediaPickerPanel 缝由 :app 注入(hygiene T2.2)。
                mediaPickerPanel(
                    attachments.map { MediaPick(it.uri, it.contentType) },
                    { pick -> viewModel.addAttachment(pick.uri, pick.contentType) },
                    { uri -> viewModel.removeAttachment(uri) },
                    { showMediaPicker = false },
                    { showMediaPicker = false },
                )
            } else {
                if (attachments.isNotEmpty()) {
                    AttachmentChipsRow(
                        attachments = attachments,
                        onRemove = viewModel::removeAttachment,
                    )
                }
                ComposeBar(
                    text = draftText,
                    onTextChange = viewModel::onDraftTextChange,
                    onSend = viewModel::send,
                    onAttach = { showMediaPicker = true },
                    // S11/T11.3:非默认短信应用禁发(legacy sendEnabledPreferences 同语义)。
                    enabled = sendAllowed,
                    disabledHint = if (!sendAllowed) {
                        stringResource(R.string.conversation_send_disabled_not_default)
                    } else {
                        null
                    },
                )
            }
        }
    }

    // S7a.5 P-B(选择模式版):删除选中消息确认框(旧 deleteMessage 确认,
    // ConversationFragment.java:1112-1128)+ 删除会话确认框(P-A)。
    deleteCandidates?.let { ids ->
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { deleteCandidates = null },
            title = {
                Text(
                    androidx.compose.ui.res.stringResource(
                        R.string.message_delete_confirmation_title,
                    )
                )
            },
            text = {
                Text(
                    androidx.compose.ui.res.stringResource(
                        R.string.message_delete_confirmation_text,
                    )
                )
            },
            confirmButton = {
                androidx.compose.material3.TextButton(
                    onClick = {
                        deleteCandidates = null
                        viewModel.deleteMessages(ids)
                    },
                ) {
                    Text(
                        androidx.compose.ui.res.stringResource(
                            R.string.message_action_delete_message,
                        )
                    )
                }
            },
            dismissButton = {
                androidx.compose.material3.TextButton(
                    onClick = { deleteCandidates = null },
                ) { Text(androidx.compose.ui.res.stringResource(android.R.string.cancel)) }
            },
        )
    }
    detailsMessage?.let { message ->
        MessageDetailsDialog(
            message = message,
            participants = participants,
            selfParticipants = selfParticipants,
            activeSubCount = selfSubs.size,
            onDismiss = { detailsMessage = null },
        )
    }
    if (showDeleteConversationDialog) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { showDeleteConversationDialog = false },
            title = {
                Text(
                    androidx.compose.ui.res.stringResource(
                        R.string.people_options_delete_confirmation_title,
                    )
                )
            },
            confirmButton = {
                androidx.compose.material3.TextButton(
                    onClick = {
                        showDeleteConversationDialog = false
                        viewModel.deleteConversation()
                        onBack()
                    },
                ) {
                    Text(
                        androidx.compose.ui.res.stringResource(
                            R.string.people_options_delete_confirm,
                        )
                    )
                }
            },
            dismissButton = {
                androidx.compose.material3.TextButton(
                    onClick = { showDeleteConversationDialog = false },
                ) {
                    Text(
                        androidx.compose.ui.res.stringResource(
                            R.string.people_options_delete_cancel,
                        )
                    )
                }
            },
        )
    }
}

/**
 * 会话页常规顶栏(P-A;从 ConversationScreen 原位抽出,内容不变——选择模式时整个
 * 被下面的 [MessageSelectionTopBar] 替换,即旧 ActionMode 抢占工具条的语义)。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ConversationTopBar(
    title: String,
    onBack: () -> Unit,
    viewModel: ConversationViewModel,
    options: dev.bipinnatus.messaging.core.domain.ConversationOptions?,
    otherParticipant: dev.bipinnatus.messaging.core.domain.Participant?,
    context: android.content.Context,
    onOpenPeopleAndOptions: () -> Unit,
    onDial: (destination: String) -> Unit,
    onAddContact: (destination: String) -> Unit,
    onRequestDeleteConversation: () -> Unit,
) {
    TopAppBar(
        title = { Text(text = title) },
        navigationIcon = {
            IconButton(onClick = onBack) {
                Icon(imageVector = Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
            }
        },
        actions = {
            var menuOpen by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
            IconButton(onClick = { menuOpen = true }) {
                Icon(imageVector = Icons.Default.MoreVert, contentDescription = "更多选项")
            }
            // S7a.5 P-A:顶栏菜单补全为 legacy 全集(res/menu/conversation_menu.xml;
            // 原先的 设置/已归档会话/屏蔽的联系人 是列表屏入口,回归 ConversationListScreen)。
            DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                // 打电话(旧 action_call,ConversationFragment.java:770-794):仅
                // 一对一且有可拨号码时显示(旧 isVoiceCapable + participantPhoneNumber,
                // 号码面取 sendDestination 且要求是电话号形态——ConversationData
                // .java:654-663 的 isPhoneNumber 门,此处以字符集代理)。
                // 票据裁决用 ACTION_DIAL(桥内组装),无紧急号拦截需求(不直接呼出)。
                val voiceCapable = context.packageManager.hasSystemFeature(
                    android.content.pm.PackageManager.FEATURE_TELEPHONY,
                )
                val peerPhone = otherParticipant?.sendDestination
                    ?.takeUnless { it.isBlank() || !isDialableNumber(it) }
                if (voiceCapable && peerPhone != null) {
                    DropdownMenuItem(
                        text = {
                            M3Text(
                                androidx.compose.ui.res.stringResource(
                                    R.string.conversation_action_call,
                                )
                            )
                        },
                        onClick = { menuOpen = false; onDial(peerPhone) },
                    )
                }
                // 添加联系人(旧 action_add_contact:804-810):一对一且对方未关联
                // 联系人(旧 lookupKey 为空的 contactId == null 投影)时显示。
                val addContactTarget = otherParticipant?.takeIf { it.contactId == null }
                if (addContactTarget != null) {
                    DropdownMenuItem(
                        text = {
                            M3Text(
                                androidx.compose.ui.res.stringResource(
                                    R.string.conversation_action_add_contact,
                                )
                            )
                        },
                        onClick = {
                            menuOpen = false
                            onAddContact(addContactTarget.normalizedDestination)
                        },
                    )
                }
                // S7a P4:People & options 入口恢复(旧 ConversationFragment
                // 菜单 action_people_and_options,ConversationFragment.java:766-769)。
                DropdownMenuItem(
                    text = {
                        M3Text(
                            androidx.compose.ui.res.stringResource(
                                dev.bipinnatus.messaging.feature.conversation
                                    .R.string.people_and_options_title,
                            )
                        )
                    },
                    onClick = { menuOpen = false; onOpenPeopleAndOptions() },
                )
                // 归档/取消归档(旧 action_archive/unarchive:802-808,按当前态二选一;
                // 归档后关屏 = 旧 closeConversation 语义)。
                DropdownMenuItem(
                    text = {
                        M3Text(
                            androidx.compose.ui.res.stringResource(
                                if (options?.archived == true) R.string.people_options_unarchive
                                else R.string.people_options_archive,
                            )
                        )
                    },
                    onClick = {
                        menuOpen = false
                        if (options?.archived == true) {
                            viewModel.unarchiveConversation()
                        } else {
                            viewModel.archiveConversation()
                            onBack()
                        }
                    },
                )
                // 删除会话(旧 action_delete:816-826:确认框 → 入队 → 关屏)。
                DropdownMenuItem(
                    text = {
                        M3Text(
                            androidx.compose.ui.res.stringResource(
                                R.string.conversation_action_delete,
                            )
                        )
                    },
                    onClick = { menuOpen = false; onRequestDeleteConversation() },
                )
            }
        },
    )
}

/**
 * 消息选择模式顶栏(S7a.5 P-B 用户裁决版,③ 之后仍是**多动作唯一真相**:分享/转发/保存/
 * 详情/重发/下载/删除都活在这里,长按浮层只带「多选」+「复制文字」两条(D10)。
 * 长按浮层在本票回来了:早期"sheet 形态做不了多选、手势也让系统复制抢掉"的裁决已作废——
 * 多选改由浮层首项进入,自由复制活在浮层自带的选择容器里,而气泡正文的选择容器摘掉之后
 * 长按才送达指针栈(③ D1 + §3.1 实测)。本顶栏即旧单消息 ActionMode
 * (res/menu/conversation_fragment_select_menu.xml 的会话列表屏同款承载:
 * Close 退出 + 计数标题 + 动作图标 + 溢出菜单)。动作可见性:
 *  - 单条动作(分享/复制图标,转发/保存/详情/重发/下载溢出项)仅恰好选中一条且
 *    满足旧可见性条件(见 [Message] 扩展)时显示;
 *  - 删除对任意选中集生效(多选批量删除 = 逐条入队)。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MessageSelectionTopBar(
    selectedCount: Int,
    single: Message?,
    selectionHasAttachments: Boolean,
    onClear: () -> Unit,
    onShare: () -> Unit,
    onForward: () -> Unit,
    onSaveAttachments: () -> Unit,
    onCopy: () -> Unit,
    onViewDetails: () -> Unit,
    onResend: () -> Unit,
    onDownload: () -> Unit,
    onDelete: () -> Unit,
) {
    TopAppBar(
        title = { Text(stringResource(R.string.message_selection_title, selectedCount)) },
        navigationIcon = {
            IconButton(onClick = onClear) {
                Icon(
                    Icons.Filled.Close,
                    contentDescription = stringResource(R.string.message_selection_clear),
                )
            }
        },
        actions = {
            if (single?.canForwardMessage == true) {
                IconButton(onClick = onShare, modifier = Modifier.testTag("message_action_share")) {
                    Icon(
                        Icons.Filled.Share,
                        contentDescription = stringResource(R.string.message_action_share),
                    )
                }
            }
            if (single?.canCopyToClipboard() == true) {
                IconButton(onClick = onCopy, modifier = Modifier.testTag("message_action_copy")) {
                    Icon(
                        Icons.Filled.ContentCopy,
                        contentDescription = stringResource(R.string.message_action_copy_text),
                    )
                }
            }
            var menuOpen by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
            IconButton(
                onClick = { menuOpen = true },
                modifier = Modifier.testTag("message_action_overflow"),
            ) {
                Icon(imageVector = Icons.Default.MoreVert, contentDescription = "更多动作")
            }
            DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                if (single?.canForwardMessage == true) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.message_action_forward)) },
                        onClick = { menuOpen = false; onForward() },
                    )
                }
                if (selectionHasAttachments) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.message_action_save_attachment)) },
                        onClick = { menuOpen = false; onSaveAttachments() },
                    )
                }
                if (single != null) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.message_action_view_details)) },
                        onClick = { menuOpen = false; onViewDetails() },
                    )
                }
                if (single?.showResend == true) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.message_action_resend)) },
                        onClick = { menuOpen = false; onResend() },
                    )
                }
                if (single?.showDownload == true) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.message_action_download)) },
                        onClick = { menuOpen = false; onDownload() },
                    )
                }
            }
            IconButton(onClick = onDelete, modifier = Modifier.testTag("message_action_delete")) {
                Icon(
                    Icons.Filled.DeleteOutline,
                    contentDescription = stringResource(R.string.message_action_delete_message),
                )
            }
        },
    )
}


/**
 * SIM 选择行(B0 接线、B1 修复数据源):数据 = 全局活动 self 订阅(旧选择器语义,
 * 不按会话过滤);≥2 卡时显示。“自动”= 系统默认订阅(旧 DEFAULT_SELF_SUB_ID 语义),
 * 点选 chip 锁定该订阅发送,再点取消回自动。chip 文案 = 订阅名(SubscriptionInfo
 * displayName),空则回退 "SIM n"。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SimSelectorRow(
    subscriptions: List<dev.bipinnatus.messaging.core.domain.SelfSubscription>,
    selectedSubId: Int?,
    onSelect: (Int?) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        FilterChip(
            selected = selectedSubId == null,
            onClick = { onSelect(null) },
            label = { Text("自动") },
        )
        subscriptions.forEachIndexed { index, sub ->
            FilterChip(
                selected = selectedSubId == sub.subId,
                onClick = { onSelect(sub.subId) },
                label = { Text(sub.displayName ?: "SIM ${index + 1}") },
            )
        }
    }
}

/**
 * 气泡卡号名解析(S7a.5 P-C):多卡(活动 self ≥ 2)时按 message.selfId 取所用订阅名
 * (旧 ConversationMessageView.java:429-450 的 sim_name 行取数);未解析返回 null
 * (旧同:displayName 为空不显)。详情对话框 SIM 行同源共用。
 */
internal fun simSubscriptionName(
    message: Message,
    multiSim: Boolean,
    selfParticipants: List<dev.bipinnatus.messaging.core.domain.Participant>,
): String? {
    if (!multiSim) return null
    return selfParticipants
        .firstOrNull { it.id == message.selfId }
        ?.subscriptionName
        ?.takeUnless { it.isEmpty() }
}

/** 聚簇时间窗(旧 DateUtils.MINUTE_IN_MILLIS,ConversationMessageData.java:151 同值)。 */
private const val CLUSTER_WINDOW_MILLIS = 60_000L

/**
 * 电话号形态代理(旧 MmsSmsUtils.isPhoneNumber 的轻量等价:至少含一个数字,且只含
 * 电话号常见字符——排除邮箱等不可拨目的地,ConversationData.java:654-663 的门)。
 */
private fun isDialableNumber(destination: String): Boolean =
    destination.any { it.isDigit() } &&
        destination.all { it.isDigit() || it in "+()-. " }

/** 两条消息是否同簇(旧 ConversationMessageData.canClusterWithMessage 的判定面,内容零改动)。 */
private fun sameCluster(a: Message?, b: Message?): Boolean =
    a != null && b != null &&
        a.senderParticipantId == b.senderParticipantId &&
        a.state.isIncoming == b.state.isIncoming &&
        a.selfId == b.selfId &&
        kotlin.math.abs(a.receivedTimestamp - b.receivedTimestamp) <= CLUSTER_WINDOW_MILLIS

/**
 * 由两侧邻居窥视推出聚簇位置。视觉轴:reverseLayout 下 index 越大越靠上,
 * 故 [older] = index + 1(上方),[newer] = index - 1(下方);任一侧取到 null
 * (流首、占位未装载、日期分隔行)即不同簇。
 */
private fun clusterOf(older: Message?, current: Message, newer: Message?): ChatBubbleCluster {
    val above = sameCluster(older, current)
    val below = sameCluster(current, newer)
    return when {
        above && below -> ChatBubbleCluster.Middle
        above -> ChatBubbleCluster.Bottom
        below -> ChatBubbleCluster.Top
        else -> ChatBubbleCluster.Isolated
    }
}

/**
 * 会话页的一行气泡(规格 ③ §8.2):气泡本体是 [ChatBubble],本函数只拥有**手势归口**与
 * **浮层装配**。手势矩阵(③ §8.1)的全部实现就是下面三个 lambda,格子不再就地发挥:
 *  - 单击正文/内边距/状态行/meta:非多选态**无动作**,多选态翻选;
 *  - 长按:非多选态**打开浮层**(①§9.1 —— 长按不再直接进多选),多选态翻选;
 *  - 附件槽(图片与非图片)单击:多选态翻选,否则开大图(D6 修掉"多选态点缩略图跑出选择模式");
 *  - 附件槽长按:转传同一个 [onBubbleLongPress](D6;否则嵌套 clickable 把父级长按吞成自己的
 *    点击,③ §3.5-g2)。
 *
 * 正文不再包 `SelectionContainer`(D1)——容器在场时长按永远到不了指针栈(③ §3.1),
 * 自由复制搬进浮层(③ D14)。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MessageBubbleRow(
    message: Message,
    onOpenAttachment: (uri: String, contentType: String) -> Unit,
    simName: String?,
    cluster: ChatBubbleCluster,
    selected: Boolean,
    selectionMode: Boolean,
    onToggleSelection: () -> Unit,
) {
    var overlayOpen by remember { mutableStateOf(false) }        // D5:行局部
    val context = LocalContext.current
    val onBubbleTap: () -> Unit = { if (selectionMode) onToggleSelection() }
    val onBubbleLongPress: () -> Unit = {
        if (selectionMode) onToggleSelection() else overlayOpen = true
    }

    fun onAttachmentTap(uri: String, contentType: String) {
        if (selectionMode) onToggleSelection() else onOpenAttachment(uri, contentType)
    }

    ChatBubble(
        outgoing = message.state.isOutgoing,
        onLongClick = onBubbleLongPress,
        onClick = onBubbleTap,
        modifier = Modifier.testTag("message_bubble"),
        selected = selected,
        cluster = cluster,
    ) {
        message.attachments
            .filter { it.contentType.startsWith("image/") }
            .forEach { attachment ->
                AsyncImage(
                    model = attachment.uri,
                    contentDescription = stringResource(R.string.conversation_attachment_image),
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .padding(bottom = MessagingSpacing.xs)
                        .sizeIn(
                            maxWidth = MessagingBubble.attachmentMaxWidth,
                            maxHeight = MessagingBubble.attachmentMaxHeight,
                        )
                        .clip(MessagingShapes.attachment)
                        .combinedClickable(
                            onClick = { onAttachmentTap(attachment.uri, attachment.contentType) },
                            onLongClick = onBubbleLongPress,
                        ),
                )
            }
        message.attachments
            .filter { !it.contentType.startsWith("image/") }
            .forEach { attachment ->
                Text(
                    text = stringResource(
                        R.string.conversation_attachment_label,
                        attachment.contentType,
                    ),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier
                        .padding(bottom = MessagingBubble.attachmentLabelGap)
                        .clip(MessagingShapes.thumbnail)
                        .combinedClickable(
                            onClick = { onAttachmentTap(attachment.uri, attachment.contentType) },
                            onLongClick = onBubbleLongPress,
                        )
                        // 与 §8.2 代码块的有意偏差:现网这一行末尾还有 4dp 内边距(标签文字
                        // 不贴着裁切边)。删掉它是视觉变更,而 §8.2 自己写着"改就是视觉变更",
                        // 所以保留、只把它令牌化(用户裁决)。
                        .padding(MessagingSpacing.xs),
                )
            }
        Text(text = message.text ?: "", style = MaterialTheme.typography.bodyMedium)
        if (message.state.isFailed) {
            Text(
                text = stringResource(R.string.conversation_message_failed),
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.labelSmall,
            )
        } else if (message.state.isPending) {
            Text(
                text = stringResource(R.string.conversation_message_pending),
                style = MaterialTheme.typography.labelSmall,
                modifier = Modifier.align(Alignment.End),
            )
        }
        if (cluster.showsMeta) {                                  // D7:唯一真相
            Row(
                modifier = Modifier.align(Alignment.End),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(MessagingSpacing.xs),
            ) {
                if (simName != null) {
                    Text(
                        text = if (message.state.isIncoming) {
                            stringResource(R.string.conversation_incoming_sim_name, simName)
                        } else {
                            simName
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Text(
                    text = messageTimeString(context, message.receivedTimestamp, System.currentTimeMillis()),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }

    val selectAction = ChatBubbleAction(
        label = stringResource(R.string.message_action_select),
        onClick = { overlayOpen = false; onToggleSelection() },
    )
    // 不能写成 buildList { add(ChatBubbleAction(label = stringResource(…), …)) }:
    // stringResource 是 @Composable,非 composable 的 lambda 里调不到(③ §8.2)。
    val actions = if (message.canCopyToClipboard()) {
        listOf(
            selectAction,
            ChatBubbleAction(
                label = stringResource(R.string.message_action_copy_text),
                onClick = {
                    overlayOpen = false
                    copyMessageText(context, message.text.orEmpty())
                },
            ),
        )
    } else {
        listOf(selectAction)
    }
    ChatBubbleActionOverlay(
        expanded = overlayOpen && !selectionMode,
        onDismissRequest = { overlayOpen = false },
        actions = actions,
        body = message.text,
    )
}

/** 居中日期分隔行(S7a.5 P-D;文案见 [dateSeparatorLabel])。 */
@Composable
private fun DateSeparatorLabel(dateTimestamp: Long, now: Long) {
    val context = androidx.compose.ui.platform.LocalContext.current
    Text(
        text = dateSeparatorLabel(context, dateTimestamp, now),
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp)
            .testTag("conversation_date_separator"),
        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
    )
}

@Composable
private fun AttachmentChipsRow(
    attachments: List<dev.bipinnatus.messaging.core.domain.OutgoingAttachment>,
    onRemove: (String) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        attachments.forEach { attachment ->
            Surface(shape = RoundedCornerShape(8.dp), color = MaterialTheme.colorScheme.surfaceVariant) {
                Row(modifier = Modifier.padding(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = attachment.contentType.substringBefore('/'),
                        style = MaterialTheme.typography.labelSmall,
                    )
                    IconButton(onClick = { onRemove(attachment.uri) }) {
                        Icon(Icons.Default.Close, contentDescription = "移除附件")
                    }
                }
            }
        }
    }
}

@Composable
private fun ComposeBar(
    text: String,
    onTextChange: (String) -> Unit,
    onSend: () -> Unit,
    onAttach: () -> Unit,
    enabled: Boolean = true,
    disabledHint: String? = null,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .imePadding()
            .padding(8.dp),
        verticalAlignment = Alignment.Bottom,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        // U4:附件入口(旧 ComposeMessageView 的 attach media 按钮;四类型并入面板)。
        IconButton(onClick = onAttach) {
            Icon(Icons.Default.Add, contentDescription = "添加附件")
        }
        OutlinedTextField(
            value = text,
            onValueChange = onTextChange,
            modifier = Modifier.weight(1f),
            placeholder = { Text(disabledHint ?: "输入消息") },
            maxLines = 4,
            enabled = enabled,
        )
        IconButton(onClick = onSend, enabled = enabled && text.isNotBlank()) {
            Icon(imageVector = Icons.AutoMirrored.Filled.Send, contentDescription = "发送")
        }
    }
}
