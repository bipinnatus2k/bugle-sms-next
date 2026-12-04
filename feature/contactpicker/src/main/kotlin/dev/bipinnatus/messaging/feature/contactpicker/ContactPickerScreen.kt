package dev.bipinnatus.messaging.feature.contactpicker

import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.paging.compose.LazyPagingItems
import androidx.paging.compose.collectAsLazyPagingItems
import androidx.paging.compose.itemKey
import com.dokar.chiptextfield.Chip
import com.dokar.chiptextfield.m3.ChipTextField
import com.dokar.chiptextfield.rememberChipTextFieldState
import dev.bipinnatus.messaging.core.chatui.ChatAvatar
import dev.bipinnatus.messaging.core.designsystem.MessagingAvatarSize
import dev.bipinnatus.messaging.core.designsystem.MessagingContactPicker
import dev.bipinnatus.messaging.core.designsystem.MessagingSpacing
import dev.bipinnatus.messaging.core.domain.ContactEntry
import io.github.oikvpqya.compose.fastscroller.VerticalScrollbar
import io.github.oikvpqya.compose.fastscroller.material3.defaultMaterialScrollbarStyle

/**
 * 选人屏(S2/U3 新建会话;S7a P4 加参与者模式)。chips + 搜索/原始号码输入 +
 * 常联系人/全联系人列表。
 *
 * S7a P4:可选 [title] / [confirmText] 供加参与者模式改写文案(旧
 * compose_menu.xml 的 add_more_participants / confirm_participants 语义);默认值
 * 保持 S2 的新建会话文案,既有调用点零改动。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ContactPickerScreen(
    viewModel: ContactPickerViewModel,
    onConversationCreated: (String) -> Unit,
    onBack: () -> Unit,
    title: String? = null,
    confirmText: String? = null,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    // S10/T10.3:联系人行分页读面(全表/搜索随 query 分流,VM 承载)。
    val contactRows = viewModel.contactRows.collectAsLazyPagingItems()
    val context = LocalContext.current
    val resource = LocalResources.current

    // S7a.5 用户裁决:TooManyParticipants 不用 Toast → Snackbar(挂本 Scaffold 宿主)。
    val snackbarHostState = remember { SnackbarHostState() }
    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            when (event) {
                ContactPickerEvent.TooManyParticipants ->
                    snackbarHostState.showSnackbar(resource.getString(R.string.too_many_participants))

                is ContactPickerEvent.InvalidDestination ->
                    Toast.makeText(
                        context,
                        resource.getString(R.string.invalid_destination, event.raw),
                        Toast.LENGTH_SHORT,
                    ).show()

                ContactPickerEvent.CreateFailed ->
                    Toast.makeText(
                        context,
                        resource.getString(R.string.create_failed),
                        Toast.LENGTH_SHORT,
                    ).show()

                is ContactPickerEvent.ConversationCreated -> onConversationCreated(event.conversationId)
            }
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = {
                    Text(title ?: stringResource(R.string.new_conversation_title))
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.contact_picker_action_back),
                        )
                    }
                },
            )
        },
    ) { padding ->
        Column(modifier = Modifier.padding(padding).fillMaxSize()) {
            // S10/T10.4:收件人输入 = chiptextfield(弃用 ChipsRow + 裸输入框合并为一体
            // 的 chips 输入框)。VM 仍是唯一事实源:chips 由 UiState 单向同步进输入框,
            // × 移除与 IME 提交都经 VM 校验回流(去重/上限/无效目的地语义不变)。
            RecipientChipField(
                chips = state.chips,
                query = state.query,
                onQueryChange = viewModel::onQueryChange,
                onConfirm = viewModel::onQueryConfirm,
                onRemove = viewModel::removeChip,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = MessagingSpacing.l, vertical = MessagingSpacing.xs),
            )
            ContactList(
                state = state,
                contactItems = contactRows,
                onPick = viewModel::addContact,
                modifier = Modifier.weight(1f),
            )
            Button(
                onClick = viewModel::confirmCreate,
                enabled = state.chips.isNotEmpty() && !state.creating,
                modifier = Modifier.fillMaxWidth().padding(MessagingSpacing.l),
            ) {
                Icon(Icons.AutoMirrored.Filled.Send, contentDescription = null)
                Text(
                    text = confirmText ?: stringResource(
                        if (state.creating) R.string.creating_conversation
                        else R.string.start_conversation,
                    ),
                    modifier = Modifier.padding(start = MessagingSpacing.s),
                )
            }
        }
    }
}

/**
 * VM 收件人 chip → chiptextfield Chip 适配(S10/T10.4):带 recipient(移除按
 * destination 回流 VM,输入框内的增删一律走 UiState 单向同步,避免双事实源漂移)。
 */
private class RecipientChipItem(val recipient: RecipientChip) : Chip(recipient.displayName)

/**
 * 收件人 chips 输入框(S10/T10.4,chiptextfield m3):chips 展示 + 文本输入一体,
 * 替换弃用的 ChipsRow(take(3) 截断)+ OutlinedTextField 组合。语义对照旧两件套:
 * 文本 = query(驱动联系人搜索),IME Done/回车 = onQueryConfirm(校验在 VM,
 * onSubmit 恒返回 null——不自动入 chip,避免绕过去重/上限/有效性门),chip × =
 * removeChip(destination)。头像 = `:core:chatui` 的 ChatAvatar(旧 FilterChip leadingIcon 同源)。
 */
@Composable
private fun RecipientChipField(
    chips: List<RecipientChip>,
    query: String,
    onQueryChange: (String) -> Unit,
    onConfirm: () -> Unit,
    onRemove: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val state = rememberChipTextFieldState<RecipientChipItem>()
    // UiState.chips → 输入框单向同步(LaunchedEffect 键 = chips):VM 加/删 chip 后
    // 此处镜像;输入框自身不产生/不删除 chip(提交与 × 都回流 VM)。
    LaunchedEffect(chips) {
        val current = state.chips.filterIsInstance<RecipientChipItem>()
        current
            .filter { item -> chips.none { it.destination == item.recipient.destination } }
            .forEach { state.removeChip(it) }
        chips
            .filter { chip -> current.none { it.recipient.destination == chip.destination } }
            .forEach { state.addChip(RecipientChipItem(it)) }
    }
    ChipTextField(
        state = state,
        value = query,
        onValueChange = onQueryChange,
        onSubmit = { _: String ->
            onConfirm()
            null
        },
        placeholder = { Text(stringResource(R.string.recipient_hint)) },
        keyboardOptions = KeyboardOptions(
            imeAction = ImeAction.Done,
        ),
        leadingIcon = { Icon(Icons.Default.PersonAdd, contentDescription = null) },
        chipLeadingIcon = { chip ->
            chip.let {
                ChatAvatar(
                    name = it.recipient.displayName,
                    photoUri = it.recipient.photoUri,
                    size = MessagingAvatarSize.chip,
                )
            }
        },
        chipTrailingIcon = { chip ->
            // 自绘 ×(库默认 CloseButton 直删 state,会绕过 VM 的去重/回流语义)。
            IconButton(onClick = {
                (chip as? RecipientChipItem)?.let { onRemove(it.recipient.destination) }
            }) {
                Icon(
                    Icons.Default.Close,
                    contentDescription = null,
                    modifier = Modifier.size(MessagingContactPicker.closeIconSize),
                )
            }
        },
        modifier = modifier,
    )
}

@Composable
private fun ContactList(
    state: ContactPickerUiState,
    contactItems: LazyPagingItems<ContactEntry>,
    onPick: (ContactEntry) -> Unit,
    modifier: Modifier = Modifier,
) {
    // S10/T10.3:列表行走分页读面(query 空白 = 全表 / 非空 = 搜索,VM 已分流);
    // frequent 仍是全量小节;FastScroll 快滚条挂同列表状态(fastscroller 0.3.x)。
    Box(modifier = modifier) {
        val listState = rememberLazyListState()
        LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
            val searching = state.query.isNotBlank()
            if (searching) {
                items(
                    count = contactItems.itemCount,
                    key = contactItems.itemKey { "search-${it.contactId}-${it.destination}" },
                ) { index ->
                    val entry = contactItems[index]
                    // 快滚条适配:enablePlaceholders 下未装载行取 null——渲染固定高度
                    // 占位维持滚动几何(空行使快滚条按平均行高估算的全量高度塌缩)。
                    if (entry == null) {
                        Box(modifier = Modifier.fillMaxWidth().height(MessagingContactPicker.placeholderRowHeight))
                    } else {
                        ContactRow(entry = entry, onPick = onPick)
                    }
                }
            } else {
                if (state.frequent.isNotEmpty()) {
                    item { SectionHeader(stringResource(R.string.frequent_contacts)) }
                    items(state.frequent, key = { "freq-${it.contactId}-${it.destination}" }) {
                        ContactRow(entry = it, onPick = onPick)
                    }
                }
                item { SectionHeader(stringResource(R.string.all_contacts)) }
                items(
                    count = contactItems.itemCount,
                    key = contactItems.itemKey { "all-${it.contactId}-${it.destination}" },
                ) { index ->
                    val entry = contactItems[index]
                    if (entry == null) {
                        Box(modifier = Modifier.fillMaxWidth().height(MessagingContactPicker.placeholderRowHeight))
                    } else {
                        ContactRow(entry = entry, onPick = onPick)
                    }
                }
            }
        }
        VerticalScrollbar(
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .fillMaxHeight(),
            // 行号比例制适配器(2026-10-10 漂移修复):库默认适配器的"可见行平均高度"
            // 估算在分节标题 + 变高行下反复重算导致 thumb 漂移;索引制三输入全为整数
            // 计数,零漂移(见 IndexScrollbarAdapter KDoc)。
            adapter = rememberIndexScrollbarAdapter(listState),
            style = defaultMaterialScrollbarStyle(),
        )
    }
}

@Composable
private fun SectionHeader(title: String) {
    Text(
        text = title,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(
            start = MessagingSpacing.l,
            top = MessagingSpacing.m,
            bottom = MessagingSpacing.xs,
        ),
    )
}

@Composable
private fun ContactRow(entry: ContactEntry, onPick: (ContactEntry) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().clickable { onPick(entry) }
            .padding(
                horizontal = MessagingSpacing.l,
                vertical = MessagingContactPicker.contactRowVerticalPadding,
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ChatAvatar(
            name = entry.displayName,
            photoUri = entry.photoUri,
            size = MessagingAvatarSize.picker,
        )
        Column(modifier = Modifier.padding(start = MessagingSpacing.m)) {
        Text(text = entry.displayName, style = MaterialTheme.typography.bodyLarge)
        Text(
            text = entry.destination,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        }
    }
}
