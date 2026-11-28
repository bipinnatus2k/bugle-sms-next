package dev.bipinnatus.messaging.feature.conversation

import android.content.Context
import android.content.pm.PackageManager
import android.util.Log
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.automirrored.filled.Shortcut
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Report
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.paging.LoadState
import androidx.paging.compose.collectAsLazyPagingItems
import androidx.paging.compose.itemKey
import coil3.compose.AsyncImage
import dev.bipinnatus.messaging.core.chatui.ChatBubble
import dev.bipinnatus.messaging.core.chatui.ChatBubbleAction
import dev.bipinnatus.messaging.core.chatui.ChatBubbleActionOverlay
import dev.bipinnatus.messaging.core.chatui.ChatBubbleCluster
import dev.bipinnatus.messaging.core.chatui.ChatComposerAttachment
import dev.bipinnatus.messaging.core.chatui.ChatComposerBar
import dev.bipinnatus.messaging.core.chatui.ChatComposerSim
import dev.bipinnatus.messaging.core.chatui.showsMeta
import dev.bipinnatus.messaging.core.designsystem.MessagingBubble
import dev.bipinnatus.messaging.core.designsystem.MessagingDateSeparator
import dev.bipinnatus.messaging.core.designsystem.MessagingShapes
import dev.bipinnatus.messaging.core.designsystem.MessagingSpacing
import dev.bipinnatus.messaging.core.domain.ConversationOptions
import dev.bipinnatus.messaging.core.domain.Message
import dev.bipinnatus.messaging.core.domain.Participant
import dev.bipinnatus.messaging.core.domain.SelfSubscription
import dev.bipinnatus.messaging.core.util.rememberKeyboardVisibleState
import io.github.oikvpqya.compose.fastscroller.VerticalScrollbar
import io.github.oikvpqya.compose.fastscroller.material3.defaultMaterialScrollbarStyle
import kotlinx.coroutines.launch
import kotlin.math.abs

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
    // u8:批量化——浮层转发传单条(listOf),选择顶栏转发传时间正序的选中集,桥侧
    // (startForward)合并为一份转发草稿。
    onForwardMessages: (messages: List<Message>) -> Unit = {},
    // U4 面板缝(hygiene T2.2):附件选择器 UI 由 :app 注入(见 MediaPickerPanelSlot)。
    mediaPickerPanel: MediaPickerPanelSlot,
    // 真机反馈缓解桩(临时,量完移除):分页首载完成时回调一次——:app 侧据此放行
    // 进场同步(SyncAccess 单连接串行化,见 immediateSync KDoc)。
    onFirstPagePresented: () -> Unit = {},
) {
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
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    // S7a.5 P-B(用户裁决改版)→ ③ 改版:长按气泡 = 弹操作浮层,浮层首项「多选」才进多选
    // (①§9.1 的契约;旧单消息 ActionMode 的语义仍由选择模式顶栏承载,
    // ConversationFragment.java:270-362)——顶栏换选中工具条,点击翻选,支持多选;单条动作
    // 仅对恰好选中一条时可见,删除对任意选中集生效。
    var selectedIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    val inSelectionMode = selectedIds.isNotEmpty()
    // S10/T10.2:消息流分页读面(LazyPagingItems)——数据契约不变(DESC 新→旧,
    // reverseLayout 承载视觉翻转),跨日分隔行在 VM 的 insertSeparators 派生;
    // FastScroll 快滚条挂同列表状态(见下方消息流 Box)。
    val rows = viewModel.pagedRows.collectAsLazyPagingItems()
    // U7-b:列表状态上移到框外声明(纯 hoist,语义不变)——锚跳转 effect(下方)要
    // 在空/非空分支之外也持有同一只状态。
    val listState = rememberLazyListState()
    // U7-b:搜索跳转锚 → 定位滚动(一次性):锚行位到岗(VM 换算完成)+ 分页行数覆盖
    // 该行位后,scrollToItem 钉行(reverseLayout 下该行停靠视觉底部),随即消费锚位,
    // 防止之后的分页失效刷新回跳。锚不可解析(null)= 普通打开同路径。
    val jumpTargetRow by viewModel.jumpTargetRow.collectAsStateWithLifecycle()
    LaunchedEffect(jumpTargetRow, rows.itemCount) {
        val target = jumpTargetRow ?: return@LaunchedEffect
        if (rows.itemCount > target) {
            listState.scrollToItem(target)
            viewModel.jumpApplied()
        }
    }
    // 真机测量桩(临时,量完移除):首帧 + 分页状态迁移(进 Loading / 出 Loading 的
    // 次数与时刻 = "加载中"窗口与失效重启的直接读数)。logcat -s ConvEntryPerf。
    SideEffect { Log.i(PERF_TAG, "screen.firstComposition") }
    LaunchedEffect(Unit) {
        var firstPageReported = false
        snapshotFlow { rows.loadState.refresh to rows.itemCount }
            .collect { (refresh, count) ->
                Log.i(
                    PERF_TAG,
                    "pager.state refresh=${refresh::class.simpleName} count=$count",
                )
                if (!firstPageReported && refresh !is LoadState.Loading) {
                    // 首载完成(空会话也算):放行进场同步(缓解桩,量完移除)。
                    firstPageReported = true
                    onFirstPagePresented()
                }
            }
    }
    // S15 T15.7:「现在」读一次沉进组合(原两处 `System.currentTimeMillis()` 直读组合:
    // 时间标签冻结到下次重组是既有产品行为;下沉后冻结到本屏组合,读数语义不变)。
    val nowMillis = remember { System.currentTimeMillis() }
    // S15 T15.1:选中消息从分页快照取(多选必然先长按可见气泡,选中集 ⊆ 已装载页;跨页
    // id 集)。remember(选中集, 快照列表) 包裹——否则每次键击 draftText 变化都对全量
    // 分页快照重跑 filterIsInstance+map+filter(票面 T15.1)。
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

    // R9(2026-10-26 真机反馈修订,③草案 §11):选择态按返回 = **先清选中**,再按才退出
    // (非选择态返回照旧由系统承担 → Activity 桥的 onBack)。选择态顶栏的 Close 钮
    // ([MessageSelectionTopBar] 的 onClear)本就是"退出选择态"语义,两处一致。
    BackHandler(enabled = inSelectionMode) {
        clearSelection()
    }

    // 规格 ⑤:附件入口 = :feature:mediapicker 面板,但接缝从布尔换成**三态**且状态归本页
    // 所有(D5/W7——布尔只能表达两态,而面板已经能到三态)。COLLAPSED 时下面根本不组合
    // 面板;面板把手/惯性手势的收档经 mediaPickerPanel 的上行形参回到这里。
    var expansion by rememberSaveable { mutableStateOf(ComposerPanelExpansion.COLLAPSED) }
    // 规格 ⑤ §9.3:三处文案改为资源串(原字面是硬编码中文,en 侧此前没有回退)。
    // SIM 选择器的序号经 `context.getString` 取词——它为**非 composable** 的 `(Int) -> String`
    // 缝供词(纯函数本身不能调 `stringResource`),同时跟随当前 locale 的数字形态。
    val accountAutoLabel = stringResource(R.string.conversation_compose_account_auto)
    val accountSlotLabelOf: (Int) -> String = { ordinal ->
        context.getString(R.string.conversation_compose_account_slot, ordinal)
    }
    // 规格 ⑤ D8:多卡可见门——SIM 尾部按钮、选择器与气泡卡号行共用**一处**判定,
    // 规则本身一字不改(仍 `>= 2`)。
    val multiSim = selfSubs.size >= 2
    // ⑤草案 §9 R3(2026-10-26 真机反馈):SIM 选择器 = 胶囊内尾部按钮 + 锚定小卡;
    // 数据 = 「自动」+ 各 self 订阅(取词规则 = ⑤ D8 的 selectedAccountLabel/
    // accountSlotLabel 照旧,只是呈现位置从 leading 账号位 + DropdownMenu 移进来)。
    val simOptions = if (multiSim) {
        listOf(ChatComposerSim(id = SIM_OPTION_AUTO, label = accountAutoLabel)) +
            selfSubs.mapIndexed { index, sub ->
                ChatComposerSim(
                    id = sub.subId.toString(),
                    label = accountSlotLabel(sub, index, accountSlotLabelOf),
                )
            }
    } else {
        emptyList()
    }
    val selectedSimLabel = if (multiSim) {
        selectedAccountLabel(
            selectedSubId = selectedSubId,
            subscriptions = selfSubs,
            autoLabel = accountAutoLabel,
            slotLabel = accountSlotLabelOf,
        )
    } else {
        null
    }

    // 聚焦生命周期(旧 onWindowFocus/onPause 语义):重入重标已读;离开存草稿+解除聚焦。
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        viewModel.onResumedUi()
    }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) {
        viewModel.onPausedUi()
    }

    Scaffold(
        modifier = modifier,
        topBar = {
            if (inSelectionMode) {
                MessageSelectionTopBar(
                    selectedCount = selectedIds.size,
                    selected = selectedMessages,
                    selectionHasAttachments = selectedMessages.any { it.attachments.isNotEmpty() },
                    onClear = { clearSelection() },
                    onShare = {
                        singleSelected?.let { shareMessage(context, it) }
                        clearSelection()
                    },
                    // u8:批量转发 = 时间正序的选中集整体交给桥侧合并;批量复制 = 可复制
                    // 条目按时间正序拼接(无文本条目跳过——复制是"拷走可拷的",转发是
                    // "整批带走",门控不对称的语义根源)。
                    onForward = {
                        onForwardMessages(selectedMessages.sortedBy { it.receivedTimestamp })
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
                        selectedMessages
                            .filter { it.canCopyToClipboard() }
                            .sortedBy { it.receivedTimestamp }
                            .mapNotNull { it.text }
                            .joinToString("\n")
                            .takeIf { it.isNotEmpty() }
                            ?.let { copyMessageText(context, it) }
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
        Column(
            modifier = Modifier
                .padding(padding)
                .fillMaxSize(),
        ) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
            ) {
                // ⑤草案 §9 R3:SIM 选择从 composer 左端账号位(D6/C7,已被真机反馈推翻)
                // 改成胶囊内尾部按钮 + 锚定小卡选择器(见底部 ChatComposerBar 的 sims 面)。
                // (listState 已 hoist 到框外,U7-b 锚跳转 effect 在那里声明同一只状态。)
                // S15 T15.6:分页空态/加载位(抄 ConversationListScreen 的 EmptyList 同款:
                // 分页代际切换(refresh Loading)期间旧行持续可见,只在"无行可画"时才落
                // 空态/加载位,避免每次库写闪空)。
                if (rows.itemCount == 0) {
                    EmptyMessageList(
                        loading = rows.loadState.refresh is LoadState.Loading,
                        modifier = Modifier.matchParentSize(),
                    )
                } else {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxSize(),
                        // reverseLayout 必须保留:分页数据契约是 DESC 新→旧,index 0 停靠
                        // 视觉底部 = 最新在底(旧码游标翻转语义由 reverseLayout 承载)。此前为对齐快滚
                        // 条方向去掉它,最新消息跑到顶部、显示错乱;正确解是快滚条适配器
                        // 反向(ReverseScrollbarAdapter),列表方向不动。
                        reverseLayout = true,
                        // ③草案 §3.3「组内行距 2dp / 组外 8dp」:间距改由**行自带顶距**表达
                        // (MessageBubbleRow 的 rowTopGap,按聚簇派生),列表级等距 spacedBy 退役。
                        contentPadding = PaddingValues(MessagingSpacing.s),
                    ) {
                        // S7a.5 P-D:跨日插居中日期分隔行(S10/T10.2 起由 VM 的
                        // insertSeparators 派生,判定与 deriveConversationRows 同源)。
                        // 快滚条适配:enablePlaceholders=true 后行数 = 全量,未装载行取到
                        // null——渲染固定高度占位保持几何(滚动条按平均行高估算全量高度,
                        // 空行会使其塌缩);远跳由 jumpThreshold 环绕落点装载。
                        items(
                            count = rows.itemCount,
                            key = rows.itemKey { it.key },
                            // S15 T15.6:contentType 行型分档——消息行/分隔行各一档复用组合,
                            // 未装载占位(null 行)= null 档(固定高度占位,自成一族)。
                            contentType = { index ->
                                when (rows[index]) {
                                    is ConversationRow.MessageRow -> "message"
                                    is ConversationRow.DateSeparator -> "separator"
                                    null -> null
                                }
                            },
                        ) { index ->
                            val row = rows[index]
                            if (row == null) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(MessagingBubble.placeholderRowHeight),
                                )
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
                                    val older =
                                        (if (index + 1 < rows.itemCount) rows[index + 1] else null)
                                            as? ConversationRow.MessageRow
                                    val newer = (if (index > 0) rows[index - 1] else null)
                                        as? ConversationRow.MessageRow
                                    MessageBubbleRow(
                                        message = row.message,
                                        onOpenAttachment = onOpenAttachment,
                                        simName = simSubscriptionName(
                                            message = row.message,
                                            multiSim = multiSim,
                                            selfParticipants = selfParticipants,
                                        ),
                                        cluster = clusterOf(
                                            older?.message,
                                            row.message,
                                            newer?.message,
                                        ),
                                        selected = row.message.id in selectedIds,
                                        selectionMode = inSelectionMode,
                                        onToggleSelection = { toggleSelection(row.message.id) },
                                        now = nowMillis,
                                        // u8:浮层转发/详情/删除落回屏级状态(与选择顶栏同源)。
                                        onForwardMessage = { onForwardMessages(listOf(it)) },
                                        onViewDetails = { detailsMessage = it },
                                        onDeleteRequest = { deleteCandidates = setOf(it.id) },
                                        onMarkAsSpamRequest = { messageId, blockSender ->
                                            viewModel.markAsSpam(messageId, blockSender)
                                        },
                                    )
                                }

                                is ConversationRow.DateSeparator -> DateSeparatorLabel(
                                    row.dateTimestamp,
                                    now = nowMillis,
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
            }
            // D14(规格 ⑤):`.imePadding()` 只挂这一处(Activity 已是 adjustResize,键盘由
            // 窗口 resize 承担)。S15 T15.3:其上待发 chips 行的注释停用块(ChatChipRow 调用 +
            // 函数类型具名实参注记)在此清点删除——chips 行的宿主面已被 composer 胶囊取代
            // (F-bubble/F-composer 重写后的现状),git 留底。
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .imePadding(),
            ) {
                Box {
                    ChatComposerBar(
                        text = draftText,
                        onTextChange = viewModel::onDraftTextChange,
                        onSend = viewModel::send,
                        // ⑤草案 §9 R2(2026-10-26 真机反馈):onAttach = 切换请求——面板
                        // 开时收、关时开,判向在本页(expansion 状态的所有者)。
                        onAttach = {
                            expansion = if (expansion == ComposerPanelExpansion.COLLAPSED) {
                                ComposerPanelExpansion.HALF
                            } else {
                                ComposerPanelExpansion.COLLAPSED
                            }
                        },
                        // 真实面板态下行:附件键的加号→叉观感跟随它(组件内不再自揣)。
                        panelExpanded = expansion != ComposerPanelExpansion.COLLAPSED,
                        // 用户 2026-10-23 追加裁定:禁发态下输入框保持禁用(与今天一字不差),
                        // 所以 `enabled` 回到原语签名上。
                        enabled = sendAllowed,
                        // 规格 ⑤ D9/E3+E4:纯附件消息此前发不出去(按钮只看文本,而 VM 允许
                        // 纯附件)——这是本票要修的现网缺陷。
                        sendEnabled = sendAllowed &&
                            (draftText.isNotBlank() || attachments.isNotEmpty()),
                        placeholder = if (sendAllowed) {
                            stringResource(R.string.conversation_compose_placeholder)
                        } else {
                            stringResource(R.string.conversation_send_disabled_not_default)
                        },
                        attachLabel = stringResource(R.string.conversation_compose_attach),
                        sendLabel = stringResource(R.string.conversation_compose_send),
                        attachIcon = Icons.Default.Add,
                        sendIcon = Icons.AutoMirrored.Filled.Send,
                        // ⑤草案 §9 R4:待发附件即选即入框——面板只管选择,展示在这里
                        // (chips 行维持停用,4ff2fb01;附件块走既有 removeAttachment 链)。
                        attachments = attachments.map { att ->
                            val isImage = att.contentType.startsWith("image/")
                            ChatComposerAttachment(
                                id = att.uri,
                                imageUri = att.uri.takeIf { isImage },
                                label = if (isImage) {
                                    context.getString(R.string.conversation_attachment_image)
                                } else {
                                    attachmentChipLabel(att.contentType)
                                },
                            )
                        },
                        onRemoveAttachment = viewModel::removeAttachment,
                        removeAttachmentLabel = stringResource(R.string.conversation_compose_remove_attachment),
                        attachmentRemoveIcon = Icons.Default.Close,
                        attachmentTypeIcon = Icons.Filled.Description,
                        // ⑤草案 §9 R3:SIM 选择器 = 胶囊内尾部按钮 + 锚定小卡;可见门
                        // 一字不改(仍 `>= 2` 才有数据,单卡含零卡时整件不组合)。
                        sims = simOptions,
                        selectedSimLabel = selectedSimLabel,
                        onSimSelect = { sim ->
                            viewModel.selectSubId(
                                if (sim.id == SIM_OPTION_AUTO) null else sim.id.toInt(),
                            )
                        },
                    )
                }

                // 附件面板展开即收键盘(S4 交互面;原 Stream 注释句已按 ADR-0005 净室门改写)。
                val focusManager = LocalFocusManager.current
                LaunchedEffect(expansion != ComposerPanelExpansion.COLLAPSED) {
                    if (expansion != ComposerPanelExpansion.COLLAPSED) {
                        focusManager.clearFocus()
                    }
                }

                // 键盘一弹出就收附件面板。
                val isKeyboardVisible by rememberKeyboardVisibleState()
                LaunchedEffect(isKeyboardVisible) {
                    if (isKeyboardVisible) {
                        expansion = ComposerPanelExpansion.COLLAPSED
                    }
                }

                // ⑤草案 §9 R4:面板缝 7→6 参(onConfirm 移除)——选择即时回调入 VM
                // 待发集,收面 = 附件键切换请求/返回/拖拽(onDismiss)。
                AnimatedVisibility(
                    expansion != ComposerPanelExpansion.COLLAPSED,
                    enter = expandVertically(expandFrom = Alignment.Top),
                    exit = shrinkVertically(shrinkTowards = Alignment.Top),
                ) {
                    mediaPickerPanel(
                        attachments.map { MediaPick(it.uri, it.contentType) },
                        { pick -> viewModel.addAttachment(pick.uri, pick.contentType) },
                        viewModel::removeAttachment,
                        { expansion = ComposerPanelExpansion.COLLAPSED },
                        expansion,
                        { reported ->
                            expansion = reducePanelExpansion(expansion, reported)
                        },
                    )
                }
            }
        }
    }

    // S7a.5 P-B(选择模式版):删除选中消息确认框(旧 deleteMessage 确认,
    // ConversationFragment.java:1112-1128)+ 删除会话确认框(P-A)。
    deleteCandidates?.let { ids ->
        AlertDialog(
            onDismissRequest = { deleteCandidates = null },
            title = {
                Text(stringResource(R.string.message_delete_confirmation_title))
            },
            text = {
                Text(stringResource(R.string.message_delete_confirmation_text))
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        deleteCandidates = null
                        viewModel.deleteMessages(ids)
                    },
                ) {
                    Text(stringResource(R.string.message_action_delete_message))
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { deleteCandidates = null },
                ) { Text(stringResource(android.R.string.cancel)) }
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
        AlertDialog(
            onDismissRequest = { showDeleteConversationDialog = false },
            title = {
                Text(stringResource(R.string.people_options_delete_confirmation_title))
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showDeleteConversationDialog = false
                        viewModel.deleteConversation()
                        onBack()
                    },
                ) {
                    Text(stringResource(R.string.people_options_delete_confirm))
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { showDeleteConversationDialog = false },
                ) {
                    Text(stringResource(R.string.people_options_delete_cancel))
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
    options: ConversationOptions?,
    otherParticipant: Participant?,
    context: Context,
    onOpenPeopleAndOptions: () -> Unit,
    onDial: (destination: String) -> Unit,
    onAddContact: (destination: String) -> Unit,
    onRequestDeleteConversation: () -> Unit,
) {
    TopAppBar(
        title = { Text(text = title) },
        navigationIcon = {
            IconButton(onClick = onBack) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = stringResource(R.string.conversation_action_back),
                )
            }
        },
        actions = {
            var menuOpen by remember { mutableStateOf(false) }
            IconButton(onClick = { menuOpen = true }, modifier = Modifier.testTag("conversation_top_bar_overflow")) {
                Icon(
                    imageVector = Icons.Default.MoreVert,
                    contentDescription = stringResource(R.string.conversation_action_more_options),
                )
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
                    PackageManager.FEATURE_TELEPHONY,
                )
                val peerPhone = otherParticipant?.sendDestination
                    ?.takeUnless { it.isBlank() || !isDialableNumber(it) }
                if (voiceCapable && peerPhone != null) {
                    DropdownMenuItem(
                        text = {
                            Text(
                                stringResource(R.string.conversation_action_call),
                            )
                        },
                        onClick = {
                            menuOpen = false
                            onDial(peerPhone)
                        },
                    )
                }
                // 添加联系人(旧 action_add_contact:804-810):一对一且对方未关联
                // 联系人(旧 lookupKey 为空的 contactId == null 投影)时显示。
                val addContactTarget = otherParticipant?.takeIf { it.contactId == null }
                if (addContactTarget != null) {
                    DropdownMenuItem(
                        text = {
                            Text(
                                stringResource(R.string.conversation_action_add_contact),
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
                        Text(
                            stringResource(R.string.people_and_options_title),
                        )
                    },
                    onClick = {
                        menuOpen = false
                        onOpenPeopleAndOptions()
                    },
                )
                // 归档/取消归档(旧 action_archive/unarchive:802-808,按当前态二选一;
                // 归档后关屏 = 旧 closeConversation 语义)。
                DropdownMenuItem(
                    text = {
                        Text(
                            stringResource(
                                if (options?.archived == true) {
                                    R.string.people_options_unarchive
                                } else {
                                    R.string.people_options_archive
                                },
                            ),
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
                        Text(
                            stringResource(R.string.conversation_action_delete),
                        )
                    },
                    onClick = {
                        menuOpen = false
                        onRequestDeleteConversation()
                    },
                )
            }
        },
    )
}

/**
 * 消息选择模式顶栏(S7a.5 P-B 用户裁决版,③ 之后仍是**多动作唯一真相**:分享/转发/保存/
 * 详情/重发/下载/删除都活在这里;u8(2026-11-22 用户裁定)起长按浮层扩为
 * 「多选/复制文字/转发/查看详情/删除」五条,浮层与顶栏的转发/删除/详情语义同源。
 * 长按浮层在本票回来了:早期"sheet 形态做不了多选、手势也让系统复制抢掉"的裁决已作废——
 * 多选改由浮层首项进入,自由复制活在浮层自带的选择容器里,而气泡正文的选择容器摘掉之后
 * 长按才送达指针栈(③ D1 + §3.1 实测)。本顶栏即旧单消息 ActionMode
 * (res/menu/conversation_fragment_select_menu.xml 的会话列表屏同款承载:
 * Close 退出 + 计数标题 + 动作图标 + 溢出菜单)。动作可见性:
 *  - 分享/详情/重发/下载保持旧版单条门控(仅恰好选中一条且满足旧可见性条件,
 *    见 [Message] 扩展);
 *  - u8 批量化(旧版无,新能力):复制对"任一可复制"生效(拷走可拷的,无文本条目
 *    跳过),转发对"整批均可转发"生效(不静默丢弃不可转发条目——两条门控不对称
 *    的语义根源,见屏侧 onCopy/onForward 装配);
 *  - 删除对任意选中集生效(多选批量删除 = 逐条入队)。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MessageSelectionTopBar(
    selectedCount: Int,
    selected: List<Message>,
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
    // 单条动作的门控基准(分享/详情/重发/下载保持旧版单条语义)。
    val single = selected.singleOrNull()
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
            // u8 批量化:复制对"任一可复制"生效;转发对"整批均可转发"生效(单选时
            // 与旧版单条门控等价)。分享/详情/重发/下载保持旧版单条门控不动。
            if (selected.any { it.canCopyToClipboard() }) {
                IconButton(onClick = onCopy, modifier = Modifier.testTag("message_action_copy")) {
                    Icon(
                        Icons.Filled.ContentCopy,
                        contentDescription = stringResource(R.string.message_action_copy_text),
                    )
                }
            }
            var menuOpen by remember { mutableStateOf(false) }
            IconButton(
                onClick = { menuOpen = true },
                modifier = Modifier.testTag("message_action_overflow"),
            ) {
                Icon(
                    imageVector = Icons.Default.MoreVert,
                    contentDescription = stringResource(R.string.conversation_action_more_actions),
                )
            }
            DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                if (selected.isNotEmpty() && selected.all { it.canForwardMessage }) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.message_action_forward)) },
                        onClick = {
                            menuOpen = false
                            onForward()
                        },
                    )
                }
                if (selectionHasAttachments) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.message_action_save_attachment)) },
                        onClick = {
                            menuOpen = false
                            onSaveAttachments()
                        },
                    )
                }
                if (single != null) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.message_action_view_details)) },
                        onClick = {
                            menuOpen = false
                            onViewDetails()
                        },
                    )
                }
                if (single?.showResend == true) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.message_action_resend)) },
                        onClick = {
                            menuOpen = false
                            onResend()
                        },
                    )
                }
                if (single?.showDownload == true) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.message_action_download)) },
                        onClick = {
                            menuOpen = false
                            onDownload()
                        },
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
 * 气泡卡号名解析(S7a.5 P-C):多卡(活动 self ≥ 2)时按 message.selfId 取所用订阅名
 * (旧 ConversationMessageView.java:429-450 的 sim_name 行取数);未解析返回 null
 * (旧同:displayName 为空不显)。详情对话框 SIM 行同源共用。
 */
internal fun simSubscriptionName(
    message: Message,
    multiSim: Boolean,
    selfParticipants: List<Participant>,
): String? {
    if (!multiSim) return null
    return selfParticipants
        .firstOrNull { it.id == message.selfId }
        ?.subscriptionName
        ?.takeUnless { it.isEmpty() }
}

/** 聚簇时间窗(旧 DateUtils.MINUTE_IN_MILLIS,ConversationMessageData.java:151 同值)。 */

/** 真机测量桩 tag(临时:进场加载链路计时,量完连桩移除)。 */
private const val PERF_TAG = "ConvEntryPerf"

private const val CLUSTER_WINDOW_MILLIS = 60_000L

/**
 * SIM 选择器「自动」项的语义 id(⑤草案 §9 R3):chatui 不解释 subId,选项按 id 归还,
 * 本页把这一项映射回 `selectSubId(null)`;其余项的 id = subId 串。
 */
private const val SIM_OPTION_AUTO = "auto"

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
        abs(a.receivedTimestamp - b.receivedTimestamp) <= CLUSTER_WINDOW_MILLIS

/**
 * 由两侧邻居窥视推出聚簇位置。视觉轴:reverseLayout 下 index 越大越靠上,
 * 故 [older] = index + 1(上方), [newer] = index - 1(下方);任一侧取到 null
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
 * 会话页的一行气泡(规格 ③ §8.2 + ③草案 §3/§4):气泡本体是 [ChatBubble],本函数只拥有
 * **手势归口**、**锚点快照**与**浮层装配**。手势矩阵(③ §8.1 + §16.7.5)的全部实现就是
 * 下面三个 lambda,格子不再就地发挥:
 *  - 单击正文/内边距/状态行/meta:非多选态**无动作**,多选态翻选;
 *  - 长按:非多选态**打开浮层**(①§9.1 —— 长按不再直接进多选),多选态翻选;
 *  - 附件槽(图片与非图片)单击:多选态翻选,否则开大图(D6 修掉"多选态点缩略图跑出选择模式");
 *  - 附件槽长按:转传同一个 [onBubbleLongPress](D6;否则嵌套 clickable 把父级长按吞成自己的
 *    点击,③ §3.5-g2)。
 *
 * 长按归口在打开浮层**之前**取行容器的窗口坐标矩形为**值**(③草案 §4.2:布局回调挂行容器,
 * 快照随打开事件上交;浮层开着期间列表滚动不追随——预览是复制品)。R5 真机反馈修订:
 * 浮层以该快照为摆放锚(预览顶对齐快照顶、方向侧内缩、窗内 clamp),不再垂直居中。
 *
 * 行自带顶距(③草案 §3.3):与上方邻居同簇让 [MessagingBubble.clusterRowGap](组内 2dp),
 * 否则 [MessagingBubble.rowGap](组外 8dp;组首顶 8dp、组末底 8dp 由相邻行各出一次)。
 * 列表行正文不包 `SelectionContainer`(D1)——容器在场时长按永远到不了指针栈(③ §3.1);
 * 预览正文带容器(R6 真机反馈修订),自由复制的菜单 provider 面(③-r2 D21)登记另段实施。
 * meta(R7):时间 + 卡号经 footer 槽渲染在气泡下方([BubbleMetaCaption]),
 * 聚簇抑制判断仍在本调用点(`cluster.showsMeta`,D7);meta 在手势层内(整行命中照旧)。
 */
@OptIn(ExperimentalFoundationApi::class)
@Suppress("CyclomaticComplexMethod", "LongMethod")
// 浮层动作集 = u8 用户裁定的五条 + u10 第六条,每条一个可见性/分支条件;
// ③ §8.2 约束(stringResource 不出组合体)使动作集不能拆出函数——复杂度与
// 长度是动作集规模与行局部状态(details/delete/spam 三确认面)的忠实映射,
// suppress + 理由登记,不扭曲结构。
@Composable
private fun MessageBubbleRow(
    message: Message,
    onOpenAttachment: (uri: String, contentType: String) -> Unit,
    simName: String?,
    cluster: ChatBubbleCluster,
    selected: Boolean,
    selectionMode: Boolean,
    onToggleSelection: () -> Unit,
    now: Long,
    // u8:浮层动作补回(转发/详情/删除)的回调面——语义与选择顶栏同源,均由屏级
    // 状态承载(detailsMessage / deleteCandidates / onForwardMessages)。
    onForwardMessage: (Message) -> Unit = {},
    onViewDetails: (Message) -> Unit = {},
    onDeleteRequest: (Message) -> Unit = {},
    /** u10:「标为垃圾」确认后回调(messageId + 勾选拉黑);Screen 层接 viewModel。 */
    onMarkAsSpamRequest: (messageId: String, blockSender: Boolean) -> Unit = { _, _ -> },
) {
    var overlayOpen by remember { mutableStateOf(false) } // D5:行局部
    // 行容器的窗口坐标矩形(布局回调持续刷新)与长按瞬间的**快照**(值,③草案 §4.2)。
    var rowRect by remember { mutableStateOf<Rect?>(null) }
    var anchor by remember { mutableStateOf<Rect?>(null) }
    val context = LocalContext.current
    val onBubbleTap: () -> Unit = { if (selectionMode) onToggleSelection() }
    val onBubbleLongPress: () -> Unit = {
        if (selectionMode) {
            onToggleSelection()
        } else {
            anchor = rowRect
            overlayOpen = true
        }
    }

    fun onAttachmentTap(uri: String, contentType: String) {
        if (selectionMode) onToggleSelection() else onOpenAttachment(uri, contentType)
    }

    // ③草案 §3.3:与上方邻居同簇(Middle/Bottom 的上方是同簇较旧一条)= 组内 2dp;否则组外 8dp。
    val rowTopGap =
        if (cluster == ChatBubbleCluster.Middle || cluster == ChatBubbleCluster.Bottom) {
            MessagingBubble.clusterRowGap
        } else {
            MessagingBubble.rowGap
        }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = rowTopGap)
            .onGloballyPositioned { rowRect = it.boundsInWindow() },
    ) {
        ChatBubble(
            outgoing = message.state.isOutgoing,
            onLongClick = onBubbleLongPress,
            onClick = onBubbleTap,
            modifier = Modifier.testTag("message_bubble"),
            selected = selected,
            cluster = cluster,
            // R7(2026-10-26 真机反馈修订,③草案 §11):meta(时间 + 卡号)移出气泡,
            // 外部底部小字说明件;聚簇抑制判断(D7)仍在本调用点 = `cluster.showsMeta`。
            footer = if (cluster.showsMeta) {
                {
                    BubbleMetaCaption(message = message, simName = simName, now = now)
                }
            } else {
                null
            },
        ) {
            BubbleMessageSections(
                message = message,
                showStatus = true,
                interactive = true,
                onAttachmentTap = ::onAttachmentTap,
                onBubbleLongPress = onBubbleLongPress,
                now = now,
            )
        }
    }

    // 不能写成 buildList { add(ChatBubbleAction(label = stringResource(…), …)) }:
    // stringResource 是 @Composable,非 composable 的 lambda 里调不到(③ §8.2)——
    // 动作条目的构造须落在组合体内文(listOfNotNull 的实参表达式即为组合体内文)。
    // 动作 onClick **不再关 expanded**:关闭由浮层相位机承担,出窗动画播完才回调
    // onDismissRequest(③草案 §4.2;在这里直落会绕过出窗动画)。
    //
    // u8(2026-11-22 用户裁定):动作集从「多选 + 复制文字」扩为五条——转发/查看详情/
    // 删除补回,可见性门控与选择顶栏同源(canForwardMessage / canCopyToClipboard,
    // 详情与删除常驻,删除为破坏性观感)。③ D10(浮层只放两条)自此推翻。
    val selectAction = ChatBubbleAction(
        label = stringResource(R.string.message_action_select),
        onClick = { onToggleSelection() },
        // ③草案 §4.3/§4.4:动作项 = 图标 + 文字;D20 图标由调用点交(chatui 不引用具名图标)。
        // 2026-11-19 截图复核:此前两项都不带图标,菜单成了裸文本行,与参照结构不符。
        icon = Icons.Filled.CheckCircle,
    )
    // u10:浮层第六条「标为垃圾」(仅入向;出向消息无垃圾语义)——onClick 置屏级
    // 目标状态,确认框(勾选「同时拉黑发件人」,默认不勾)在组合体尾部承载。
    var spamTarget by remember { mutableStateOf<Message?>(null) }
    var blockSpamSender by remember { mutableStateOf(false) }
    val markSpamAction = if (!message.state.isOutgoing) {
        ChatBubbleAction(
            label = stringResource(R.string.message_action_mark_spam),
            onClick = { spamTarget = message },
            icon = Icons.Filled.Report,
        )
    } else {
        null
    }
    val actions = listOfNotNull(
        selectAction,
        if (message.canCopyToClipboard()) {
            ChatBubbleAction(
                label = stringResource(R.string.message_action_copy_text),
                onClick = { copyMessageText(context, message.text.orEmpty()) },
                icon = Icons.Filled.ContentCopy,
            )
        } else {
            null
        },
        if (message.canForwardMessage) {
            ChatBubbleAction(
                label = stringResource(R.string.message_action_forward),
                onClick = { onForwardMessage(message) },
                icon = Icons.AutoMirrored.Filled.Shortcut,
            )
        } else {
            null
        },
        ChatBubbleAction(
            label = stringResource(R.string.message_action_view_details),
            onClick = { onViewDetails(message) },
            icon = Icons.Filled.Info,
        ),
        markSpamAction,
        ChatBubbleAction(
            label = stringResource(R.string.message_action_delete_message),
            onClick = { onDeleteRequest(message) },
            icon = Icons.Filled.DeleteOutline,
            destructive = true,
        ),
    )
    // C10-A 收场面:经浮层「多选」进入选择态时把行局部开关落回——否则选择态
    // 退出(清选/删除/分享等)后这一行的浮层会被陈旧的 true 原样重开。
    LaunchedEffect(selectionMode) {
        if (selectionMode) {
            overlayOpen = false
        }
    }
    ChatBubbleActionOverlay(
        expanded = overlayOpen && !selectionMode,
        onDismissRequest = { overlayOpen = false },
        actions = actions,
        outgoing = message.state.isOutgoing,
        cluster = cluster,
        anchor = anchor,
        paneTitle = stringResource(R.string.message_action_overlay_pane_title),
        // R7:预览侧与列表行同款的外部说明件(同一个小件,样式必然一致);
        // 聚簇抑制同源(cluster.showsMeta)。
        previewFooter = if (cluster.showsMeta) {
            {
                BubbleMetaCaption(message = message, simName = simName, now = now)
            }
        } else {
            null
        },
        preview = {
            // 预览(③草案 §4.1;R6 真机反馈修订):无状态行、无手势;正文包
            // SelectionContainer(自由选择;系统菜单 provider 面仍是登记后续)。
            BubbleMessageSections(
                message = message,
                showStatus = false,
                interactive = false,
                selectableBody = true,
                onAttachmentTap = { _, _ -> },
                onBubbleLongPress = {},
                now = now,
            )
        },
    )
    // u10:「标为垃圾」确认框(行浮层 onClick 置 spamTarget;勾选「同时拉黑该发件人」
    // 默认不勾——防误伤,烤问裁定)。确认后经 viewModel.markAsSpam 落手动拦截
    // (verdict=SPAM+intercepted=1 → 消息从会话流/通知消失,移入垃圾箱)。
    spamTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { spamTarget = null },
            title = { Text(stringResource(R.string.message_action_mark_spam)) },
            text = {
                Column {
                    Text(stringResource(R.string.mark_spam_confirm))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(
                            checked = blockSpamSender,
                            onCheckedChange = { blockSpamSender = it },
                        )
                        Text(stringResource(R.string.mark_spam_block_sender))
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        spamTarget = null
                        onMarkAsSpamRequest(target.id, blockSpamSender)
                        blockSpamSender = false
                    },
                ) {
                    Text(stringResource(R.string.mark_spam_confirm_action))
                }
            },
            dismissButton = {
                TextButton(onClick = { spamTarget = null }) {
                    Text(stringResource(R.string.mark_spam_cancel))
                }
            },
        )
    }
}

/**
 * 气泡内容列的分区装配(列表行与浮层预览共用,③草案 §3.1/§4.1;R7 真机反馈修订):
 * 图片附件位 → 非图片附件行 → 正文 → 状态行(可选)。**meta(时间 + 卡号)不在这里**——
 * R7 后它由调用点经 [ChatBubble] 的 footer 槽 / 浮层的 previewFooter 渲染在气泡**下方**
 * ([BubbleMetaCaption],两处共用同一个小件)。
 *
 * 分区间隙归**分区顶距**(首个分区贴内容区,其余 [MessagingBubble.sectionGap];
 * ③草案 §3.1:内容列无 verticalArrangement,间隙由分区自带,避免双算);正文左右
 * [MessagingBubble.bodyPaddingH]。
 *
 * @param interactive 列表行 = true:附件槽带单击/长按转传(D6);浮层预览 = false:无手势。
 * @param showStatus 失败/待发状态行(预览态关闭——预览没有 meta 聚簇推导以外的状态,
 *   ③草案 §4.1);行内右对齐(③草案 §3.1 层级树)。
 * @param selectableBody 正文包 `SelectionContainer`(R6 真机反馈修订,③草案 §11:
 *   预览正文可自由选择;系统菜单 provider 面仍是登记后续)。**只在预览侧开**——列表行
 *   正文必须留裸(③ D1:选择容器在场时长按永远到不了指针栈)。
 * @param now 时间标签的「现在」(S15 T15.7:由调用点从组合外层下沉的 [remember] 读数传入,
 *   不在行内直读时钟——读数语义 = 冻结到本屏组合,与既有产品行为同族)。
 */
@Composable
private fun ColumnScope.BubbleMessageSections(
    message: Message,
    showStatus: Boolean,
    interactive: Boolean,
    selectableBody: Boolean = false,
    onAttachmentTap: (uri: String, contentType: String) -> Unit,
    onBubbleLongPress: () -> Unit,
    now: Long,
) {
    var firstSection = true

    // 分区顶距:首个分区贴内容区,其余 sectionGap(③草案 §3.3「分区间距 8dp」)。
    fun sectionTop(): Modifier =
        if (firstSection) {
            firstSection = false
            Modifier
        } else {
            Modifier.padding(top = MessagingBubble.sectionGap)
        }

    message.attachments
        .filter { it.contentType.startsWith("image/") }
        .forEach { attachment ->
            AsyncImage(
                model = attachment.uri,
                contentDescription = stringResource(R.string.conversation_attachment_image),
                contentScale = ContentScale.Crop,
                modifier = sectionTop()
                    .sizeIn(
                        maxWidth = MessagingBubble.attachmentMaxWidth,
                        maxHeight = MessagingBubble.attachmentMaxHeight,
                    )
                    .clip(MessagingShapes.attachment)
                    .then(
                        if (interactive) {
                            Modifier.combinedClickable(
                                onClick = { onAttachmentTap(attachment.uri, attachment.contentType) },
                                onLongClick = onBubbleLongPress,
                            )
                        } else {
                            Modifier
                        },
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
                modifier = sectionTop()
                    .clip(MessagingShapes.thumbnail)
                    .then(
                        if (interactive) {
                            Modifier.combinedClickable(
                                onClick = { onAttachmentTap(attachment.uri, attachment.contentType) },
                                onLongClick = onBubbleLongPress,
                            )
                        } else {
                            Modifier
                        },
                    )
                    // 与 ③ §8.2 的有意偏差(用户裁决保留):标签文字不贴着裁切边的 4dp 内呼吸。
                    .padding(MessagingSpacing.xs),
            )
        }
    if (message.text != null) {
        val bodyModifier = sectionTop().padding(horizontal = MessagingBubble.bodyPaddingH)
        if (selectableBody) {
            // R6(③草案 §11):预览正文自由选择。长按被选择手势消费 ⇒ 预览的「点预览关闭」
            // 透明面等不到未消费的 up,不会误关(AGENTS 坑:Robolectric 里长按选择会触发
            // magnifier 原生炸——测试只走语义面,真机复核条款登记)。
            // 容器挂 tag 作测试面:foundation 1.12.1 的 SelectionContainer 不往语义树写
            // SetSelection 动作(源码核对),tag 是它唯一便宜的观测脸。
            SelectionContainer(
                modifier = Modifier.testTag("message_preview_selection_container"),
            ) {
                Text(
                    text = message.text.orEmpty(),
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = bodyModifier,
                )
            }
        } else {
            Text(
                text = message.text.orEmpty(),
                style = MaterialTheme.typography.bodyMedium,
                modifier = bodyModifier,
            )
        }
    }
    if (showStatus && message.state.isFailed) {
        Text(
            text = stringResource(R.string.conversation_message_failed),
            color = MaterialTheme.colorScheme.error,
            style = MaterialTheme.typography.labelSmall,
            modifier = sectionTop().align(Alignment.End),
        )
    } else if (showStatus && message.state.isPending) {
        Text(
            text = stringResource(R.string.conversation_message_pending),
            style = MaterialTheme.typography.labelSmall,
            modifier = sectionTop().align(Alignment.End),
        )
    }
}

/**
 * 气泡外部的 meta 说明件(R7 真机反馈修订,③草案 §11):时间 + 卡号的小字,渲染在
 * 气泡**下方**——列表行(ChatBubble 的 footer 槽)与浮层预览(previewFooter)**共用
 * 这同一个小件**,保证两类气泡的说明件样式一致。S7a.5 P-C 的「气泡元信息行」取数与
 * 文案规则一个字不改(D12):多卡才显卡号、入向带 `to ` 前缀、空名不显;聚簇抑制
 * (与更新一条同簇则整段不显,D7)的判断在调用点 = `cluster.showsMeta`。
 *
 * 水平对齐不在这里写:方向对齐(出向贴右、入向贴左)由 footer 槽宿主的
 * `horizontalAlignment` 承担(ChatBubble/ChatBubbleCore 按方向派生)。字号 = 三级文本档
 * (labelSmall);内容色走 `LocalContentColor`——列表侧由 ChatBubbleCore 提供默认
 * `onSurfaceVariant`,浮层预览在压暗底上换恒定浅色档(③草案 §11 R10),provenance `us`;
 * 与气泡的间距 = 气泡自带的底部垫高档([MessagingBubble.bottomLift]),不另开新档。
 */
@Composable
private fun BubbleMetaCaption(
    message: Message,
    simName: String?,
    now: Long,
) {
    val context = LocalContext.current
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(MessagingSpacing.xs),
        modifier = Modifier.padding(top = MessagingBubble.bottomLift),
    ) {
        if (simName != null) {
            Text(
                text = if (message.state.isIncoming) {
                    stringResource(R.string.conversation_incoming_sim_name, simName)
                } else {
                    simName
                },
                style = MaterialTheme.typography.labelSmall,
                // 列表侧 = ChatBubbleCore 提供的默认 onSurfaceVariant;浮层预览侧由
                // ChatBubbleCore(footerContentColor = previewFooterContentColor)换成恒浅色档。
                color = LocalContentColor.current,
            )
        }
        Text(
            text = messageTimeString(
                context,
                message.receivedTimestamp,
                now,
            ),
            style = MaterialTheme.typography.labelSmall,
            color = LocalContentColor.current,
        )
    }
}

/** 居中日期分隔行(S7a.5 P-D;文案见 [dateSeparatorLabel])。 */
@Composable
private fun DateSeparatorLabel(dateTimestamp: Long, now: Long) {
    val context = LocalContext.current
    Text(
        text = dateSeparatorLabel(context, dateTimestamp, now),
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = MessagingDateSeparator.verticalPadding)
            .testTag("conversation_date_separator"),
        textAlign = TextAlign.Center,
    )
}

/**
 * 消息流空态/加载位(S15 T15.6,抄 ConversationListScreen 的 EmptyList 同款):
 * 居中一行说明文字。分页 refresh Loading 且无行 = 加载位;装载完仍无行 = 空态文案。
 */
@Composable
private fun EmptyMessageList(
    loading: Boolean,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.testTag("conversation_messages_empty"),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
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

/**
 * 待发附件 chip 的文本档(规格 ⑤ T13,`internal` 纯函数以便脱离 Compose 单测)。
 *
 * 与旧实现 `contentType.substringBefore('/')` 的**可观察差别**:
 *  - `image/png`:旧值 `image`(整条前缀,占位语义),新值 **空**(图片的身份交给 leading 缩略图,
 *    规格 ⑤ D12/W3——chip 不再是带 MIME 前缀的文本标签);
 *  - `application/pdf`:旧值 `application`(前缀),新值 `pdf`(子类型);
 *  - 没有 `/` 的类型:两条都是整串。
 */
internal fun attachmentChipLabel(contentType: String): String =
    if (contentType.substringBefore('/') == IMAGE_CONTENT_TYPE) {
        ""
    } else {
        contentType.substringAfter('/', contentType)
    }

private const val IMAGE_CONTENT_TYPE = "image"

/**
 * 单张卡的显示名:订阅名,空缺时回退 `SIM n`(规格 ⑤ D8)。序号是**列表内序号**
 * (今天的 `index + 1`),不是 subId——别顺手改成 subId。
 */
internal fun accountSlotLabel(
    subscription: SelfSubscription,
    index: Int,
    slotLabel: (Int) -> String,
): String = subscription.displayName ?: slotLabel(index + 1)

/**
 * 账号位当前文案(规格 ⑤ D8):未锁定(`selectedSubId == null`)或该 subId 不在活动列表里
 * 即回退「自动」,否则是该卡的显示名。可见门(`selfSubs.size >= 2`)由调用点负责——本函数
 * 只管文案,不改判定。呈现位置随 ⑤草案 §9 R3 从 leading 账号位移到胶囊内 SIM 尾部按钮,
 * 取词规则一字不改。
 */
internal fun selectedAccountLabel(
    selectedSubId: Int?,
    subscriptions: List<SelfSubscription>,
    autoLabel: String,
    slotLabel: (Int) -> String,
): String {
    val index = subscriptions.indexOfFirst { it.subId == selectedSubId }
    if (index < 0) return autoLabel
    return accountSlotLabel(subscriptions[index], index, slotLabel)
}
