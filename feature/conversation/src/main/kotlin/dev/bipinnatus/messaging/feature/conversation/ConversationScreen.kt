package dev.bipinnatus.messaging.feature.conversation

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.Close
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
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import dev.bipinnatus.messaging.core.domain.Message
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
) {
    //TODO: 这里应该做paging懒加载+FastScroll
    val messages by viewModel.messages.collectAsStateWithLifecycle()
    val draftText by viewModel.draftText.collectAsStateWithLifecycle()
    val attachments by viewModel.attachments.collectAsStateWithLifecycle()
    val title by viewModel.title.collectAsStateWithLifecycle()
    val selfSubs by viewModel.selfSubscriptions.collectAsStateWithLifecycle()
    val selectedSubId by viewModel.selectedSubId.collectAsStateWithLifecycle()
    val options by viewModel.options.collectAsStateWithLifecycle()
    val otherParticipant by viewModel.otherParticipant.collectAsStateWithLifecycle()
    val participants by viewModel.participants.collectAsStateWithLifecycle()
    val selfParticipants by viewModel.selfParticipants.collectAsStateWithLifecycle()
    val context = androidx.compose.ui.platform.LocalContext.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()

    // S7a.5 P-B:长按选中的消息(动作条/详情框/删除确认三态共用一个选中项)。
    var actionMessage by androidx.compose.runtime.remember {
        androidx.compose.runtime.mutableStateOf<Message?>(null)
    }
    var detailsMessage by androidx.compose.runtime.remember {
        androidx.compose.runtime.mutableStateOf<Message?>(null)
    }
    var deleteMessageCandidate by androidx.compose.runtime.remember {
        androidx.compose.runtime.mutableStateOf<Message?>(null)
    }

    // U4-lite:图片/视频走系统 Photo Picker,其余类型走 OpenDocument。
    val photoPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.PickMultipleVisualMedia(10),
    ) { uris ->
        val resolver = context.contentResolver
        uris.forEach { uri ->
            viewModel.addAttachment(
                uri.toString(),
                resolver.getType(uri) ?: "application/octet-stream",
            )
        }
    }
    val documentPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments(),
    ) { uris ->
        uris.forEach { viewModel.addAttachment(it.toString(), "application/octet-stream") }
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
            TopAppBar(
                title = { Text(text = title) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(imageVector = Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
                actions = {
                    var menuOpen by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
                    var showDeleteDialog by androidx.compose.runtime.remember {
                        androidx.compose.runtime.mutableStateOf(false)
                    }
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
                            onClick = { menuOpen = false; showDeleteDialog = true },
                        )
                    }
                    if (showDeleteDialog) {
                        androidx.compose.material3.AlertDialog(
                            onDismissRequest = { showDeleteDialog = false },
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
                                        showDeleteDialog = false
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
                                    onClick = { showDeleteDialog = false },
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
                },
            )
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
            //TODO：缺少选中功能：res/menu/conversation_fragment_select_menu.xml
            LazyColumn(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                reverseLayout = true,
                contentPadding = androidx.compose.foundation.layout.PaddingValues(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                // S7a.5 P-D:跨日插居中日期分隔行(纯派生 ConversationRows;legacy 无
                // 分隔行,用户 TODO 驱动的新增)。
                val rows = deriveConversationRows(messages)
                itemsIndexed(rows, key = { _, row -> row.key }) { index, row ->
                    when (row) {
                        is ConversationRow.MessageRow -> MessageBubble(
                            row.message,
                            onOpenAttachment,
                            simName = simSubscriptionName(
                                message = row.message,
                                multiSim = selfSubs.size >= 2,
                                selfParticipants = selfParticipants,
                            ),
                            // S7a.5 P-C:聚簇抑制(旧 getCanClusterWithNextMessage,
                            // ConversationMessageData.java:142-165)——与展示序下一条
                            // (更新一条,即 DESC 列表的前一位)同发件人/同方向/同卡且
                            // 相差 ≤1 分钟时,时间行与卡号行都不显示(旧同)。
                            showMeta = !clustersWithNext(rows, index),
                            onLongPress = { actionMessage = row.message },
                        )
                        is ConversationRow.DateSeparator -> DateSeparatorLabel(
                            row.dateTimestamp,
                            now = System.currentTimeMillis(),
                        )
                    }
                }
            }
            if (attachments.isNotEmpty()) {
                AttachmentChipsRow(
                    attachments = attachments,
                    onRemove = viewModel::removeAttachment,
                )
            }
            //TODO:缺少audio(录一段音频)/vcard(选择联系人) picker
            ComposeBar(
                text = draftText,
                onTextChange = viewModel::onDraftTextChange,
                onSend = viewModel::send,
                onAttachImage = {
                    photoPicker.launch(
                        PickVisualMediaRequest(
                            ActivityResultContracts.PickVisualMedia.ImageAndVideo,
                        ),
                    )
                },
                onAttachFile = {
                    documentPicker.launch(arrayOf("*/*"))
                },
            )
        }
    }

    // S7a.5 P-B:长按动作条(ModalBottomSheet 承载旧 select-menu 八项)+ 两个后续对话框。
    actionMessage?.let { selected ->
        MessageActionsSheet(
            message = selected,
            onDismiss = { actionMessage = null },
            onShare = { shareMessage(context, it) },
            onForward = onForwardMessage,
            onSaveAttachments = { message ->
                scope.launch {
                    showAttachmentSaveToast(
                        context,
                        saveAttachmentsToStorage(context, message.attachments),
                    )
                }
            },
            onCopyText = { message ->
                message.text?.let { copyMessageText(context, it) }
            },
            onViewDetails = { detailsMessage = it },
            onResend = { viewModel.resendMessage(it.id) },
            onDownload = { viewModel.redownloadMms(it.id) },
            onDelete = { deleteMessageCandidate = it },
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
    deleteMessageCandidate?.let { message ->
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { deleteMessageCandidate = null },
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
                        deleteMessageCandidate = null
                        viewModel.deleteMessage(message.id)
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
                    onClick = { deleteMessageCandidate = null },
                ) { Text(androidx.compose.ui.res.stringResource(android.R.string.cancel)) }
            },
        )
    }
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

/**
 * 聚簇判定(S7a.5 P-C;旧 ConversationMessageData.canClusterWithMessage:142-165 的
 * 判定面):与展示序下一条消息(更新一条,DESC 列表前一位)同发件人、同方向、同
 * selfId 且 received_timestamp 相差 ≤ 1 分钟则聚簇——聚簇时不显示时间行/卡号行
 * (旧 ConversationMessageView.java:372/435-437 的抑制语义)。
 */
private fun clustersWithNext(rows: List<ConversationRow>, index: Int): Boolean {
    val current = rows[index] as? ConversationRow.MessageRow ?: return false
    val next = rows.getOrNull(index - 1) as? ConversationRow.MessageRow ?: return false
    val a = current.message
    val b = next.message
    return a.senderParticipantId == b.senderParticipantId &&
        a.state.isIncoming == b.state.isIncoming &&
        a.selfId == b.selfId &&
        kotlin.math.abs(a.receivedTimestamp - b.receivedTimestamp) <= CLUSTER_WINDOW_MILLIS
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MessageBubble(
    message: Message,
    onOpenAttachment: (uri: String, contentType: String) -> Unit,
    simName: String? = null,
    showMeta: Boolean = true,
    onLongPress: () -> Unit = {},
) {    val outgoing = message.state.isOutgoing
    val context = androidx.compose.ui.platform.LocalContext.current
    Column {
        Box(modifier = Modifier.fillMaxWidth()) {
            Surface(
                color = if (outgoing) MaterialTheme.colorScheme.primaryContainer
                else MaterialTheme.colorScheme.surfaceVariant,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .align(if (outgoing) Alignment.CenterEnd else Alignment.CenterStart)
                    .testTag("message_bubble"),
            ) {
                Column(
                    modifier = Modifier
                        .padding(8.dp)
                        // S7a.5 P-B:长按弹消息动作条(旧单消息 ActionMode 的 M3 形态)。
                        // 放在 SelectionContainer 外层:文本区的长按仍归文字选择(用户
                        // 手选语义),附件行/状态行/内边距区的长按弹动作条,两手势不打架。
                        .combinedClickable(onClick = {}, onLongClick = onLongPress),
                ) {
                    message.attachments
                        .filter { it.contentType.startsWith("image/") }
                        .forEach { attachment ->
                            AsyncImage(
                                model = attachment.uri,
                                contentDescription = "图片附件",
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .padding(bottom = 4.dp)
                                    .sizeIn(maxWidth = 200.dp, maxHeight = 240.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable {
                                        onOpenAttachment(attachment.uri, attachment.contentType)
                                    },
                            )
                        }
                    message.attachments
                        .filter { !it.contentType.startsWith("image/") }
                        .forEach { attachment ->
                            Text(
                                text = "附件:" + attachment.contentType,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier
                                    .padding(bottom = 2.dp)
                                    .clip(RoundedCornerShape(6.dp))
                                    .clickable {
                                        onOpenAttachment(attachment.uri, attachment.contentType)
                                    }
                                    .padding(4.dp),
                            )
                        }
                    SelectionContainer {
                        Text(text = message.text ?: "", style = MaterialTheme.typography.bodyMedium)
                    }
                    if (message.state.isFailed) {
                        Text(
                            text = "发送失败",
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.labelSmall,
                        )
                    } else if (message.state.isPending) {
                        Text(
                            text = "发送中…",
                            style = MaterialTheme.typography.labelSmall,
                            modifier = Modifier.align(Alignment.End),
                        )
                    }
                    // S7a.5 P-C:元信息行(时间 + 卡号;旧 ConversationMessageView 的
                    // message_status/sim_name 行,双向都取 received_timestamp;聚簇时
                    // 整行抑制,showMeta=false,与旧 :372/435-437 同)。
                    if (showMeta) {
                        Row(
                            modifier = Modifier.align(Alignment.End),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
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
                                text = messageTimeString(
                                    context,
                                    message.receivedTimestamp,
                                    System.currentTimeMillis(),
                                ),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }
    }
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
    onAttachImage: () -> Unit,
    onAttachFile: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .imePadding()
            .padding(8.dp),
        verticalAlignment = Alignment.Bottom,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        IconButton(onClick = onAttachImage) {
            Icon(Icons.Default.Add, contentDescription = "添加图片或视频")
        }
        IconButton(onClick = onAttachFile) {
            Icon(Icons.Default.AttachFile, contentDescription = "添加文件")
        }
        OutlinedTextField(
            value = text,
            onValueChange = onTextChange,
            modifier = Modifier.weight(1f),
            placeholder = { Text("输入消息") },
            maxLines = 4,
        )
        IconButton(onClick = onSend, enabled = text.isNotBlank()) {
            Icon(imageVector = Icons.AutoMirrored.Filled.Send, contentDescription = "发送")
        }
    }
}
