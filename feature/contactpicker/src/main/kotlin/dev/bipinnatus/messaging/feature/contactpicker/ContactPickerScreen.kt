package dev.bipinnatus.messaging.feature.contactpicker

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.paging.compose.LazyPagingItems
import androidx.paging.compose.collectAsLazyPagingItems
import androidx.paging.compose.itemKey
import dev.bipinnatus.messaging.core.domain.ContactEntry
import io.github.oikvpqya.compose.fastscroller.VerticalScrollbar
import io.github.oikvpqya.compose.fastscroller.material3.defaultMaterialScrollbarStyle
import io.github.oikvpqya.compose.fastscroller.rememberScrollbarAdapter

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

    // S7a.5 用户裁决:TooManyParticipants 不用 Toast → Snackbar(挂本 Scaffold 宿主)。
    val snackbarHostState = androidx.compose.runtime.remember {
        androidx.compose.material3.SnackbarHostState()
    }
    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            when (event) {
                ContactPickerEvent.TooManyParticipants ->
                    snackbarHostState.showSnackbar(context.getString(R.string.too_many_participants))

                is ContactPickerEvent.InvalidDestination ->
                    android.widget.Toast.makeText(
                        context,
                        context.getString(R.string.invalid_destination, event.raw),
                        android.widget.Toast.LENGTH_SHORT,
                    ).show()

                ContactPickerEvent.CreateFailed ->
                    android.widget.Toast.makeText(
                        context, context.getString(R.string.create_failed),
                        android.widget.Toast.LENGTH_SHORT,
                    ).show()

                is ContactPickerEvent.ConversationCreated -> onConversationCreated(event.conversationId)
            }
        }
    }

    Scaffold(
        snackbarHost = { androidx.compose.material3.SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = {
                    Text(title ?: stringResource(R.string.new_conversation_title))
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
            )
        },
    ) { padding ->
        Column(modifier = Modifier.padding(padding).fillMaxSize()) {
            //TODO: 这里用https://github.com/dokar3/ChipTextField
            if (state.chips.isNotEmpty()) {
                ChipsRow(chips = state.chips, onRemove = viewModel::removeChip)
            }
            OutlinedTextField(
                value = state.query,
                onValueChange = viewModel::onQueryChange,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                placeholder = { Text(stringResource(R.string.recipient_hint)) },
                singleLine = true,
                leadingIcon = { Icon(Icons.Default.PersonAdd, contentDescription = null) },
                keyboardActions = androidx.compose.foundation.text.KeyboardActions(
                    onDone = { viewModel.onQueryConfirm() },
                ),
                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                    imeAction = androidx.compose.ui.text.input.ImeAction.Done,
                ),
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
                modifier = Modifier.fillMaxWidth().padding(16.dp),
            ) {
                Icon(Icons.AutoMirrored.Filled.Send, contentDescription = null)
                Text(
                    text = confirmText ?: stringResource(
                        if (state.creating) R.string.creating_conversation
                        else R.string.start_conversation,
                    ),
                    modifier = Modifier.padding(start = 8.dp),
                )
            }
        }
    }
}

//弃用
@Composable
private fun ChipsRow(chips: List<RecipientChip>, onRemove: (String) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        chips.take(3).forEach { chip ->
            FilterChip(
                selected = false,
                onClick = { onRemove(chip.destination) },
                label = { Text(chip.displayName) },
                leadingIcon = {
                    dev.bipinnatus.messaging.core.designsystem.ContactAvatar(
                        name = chip.displayName,
                        photoUri = chip.photoUri,
                        modifier = Modifier.size(18.dp),
                    )
                },
            )
        }
        if (chips.size > 3) {
            FilterChip(selected = false, onClick = {}, label = { Text("+${chips.size - 3}") })
        }
    }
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
                    val entry = contactItems[index] ?: return@items
                    ContactRow(entry = entry, onPick = onPick)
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
                    val entry = contactItems[index] ?: return@items
                    ContactRow(entry = entry, onPick = onPick)
                }
            }
        }
        VerticalScrollbar(
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .fillMaxHeight(),
            adapter = rememberScrollbarAdapter(listState),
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
        modifier = Modifier.padding(start = 16.dp, top = 12.dp, bottom = 4.dp),
    )
}

@Composable
private fun ContactRow(entry: ContactEntry, onPick: (ContactEntry) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().clickable { onPick(entry) }
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        dev.bipinnatus.messaging.core.designsystem.ContactAvatar(
            name = entry.displayName,
            photoUri = entry.photoUri,
            modifier = Modifier.size(40.dp),
        )
        Column(modifier = Modifier.padding(start = 12.dp)) {
        Text(text = entry.displayName, style = MaterialTheme.typography.bodyLarge)
        Text(
            text = entry.destination,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        }
    }
}
