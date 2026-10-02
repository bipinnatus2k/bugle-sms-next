package dev.bipinnatus.messaging.feature.conversationlist

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dev.bipinnatus.messaging.core.domain.ArchiveMode
import dev.bipinnatus.messaging.core.domain.ConversationListItem
import dev.bipinnatus.messaging.core.domain.ConversationRepository
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

/**
 * 选会话 VM(S3b):仅 ACTIVE 会话、无选择/滑动逻辑的轻量投影(转发/分享/小部件
 * 配置共用的目标选择数据源;旧三种入口都是 ConversationListFragment 的 pick 态)。
 */
class ConversationPickerViewModel(
    conversationRepository: ConversationRepository,
) : ViewModel() {
    val rows: StateFlow<List<ConversationListItem>> =
        conversationRepository.observeConversationListItems(ArchiveMode.ACTIVE)
            .map { rows -> rows.filter { it.timestamp > 0 } }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    companion object {
        fun factory(repository: ConversationRepository) = ViewModelFactory(repository)
    }

    class ViewModelFactory(
        private val repository: ConversationRepository,
    ) : androidx.lifecycle.ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T =
            ConversationPickerViewModel(repository) as T
    }
}

/**
 * 选会话屏(S3b:转发/分享/小部件配置的目标选择)。列表行点击直通 [onPick];
 * [allowNewConversation] = false 时(小部件配置,旧 HIDE_NEW_CONVERSATION_BUTTON_KEY)
 * 不渲染"新会话"入口。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConversationPickerScreen(
    viewModel: ConversationPickerViewModel,
    title: String,
    allowNewConversation: Boolean,
    onPick: (String) -> Unit,
    onNewConversation: () -> Unit = {},
    onBack: () -> Unit,
) {
    val rows by viewModel.rows.collectAsStateWithLifecycle()
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(title) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
            )
        },
    ) { padding ->
        LazyColumn(modifier = Modifier.padding(padding).fillMaxSize()) {
            if (allowNewConversation) {
                item {
                    ListItem(
                        headlineContent = { Text("新会话") },
                        leadingContent = {
                            Icon(Icons.Default.PersonAdd, contentDescription = null)
                        },
                        modifier = Modifier.fillMaxWidth().clickable(onClick = onNewConversation),
                    )
                }
            }
            items(rows, key = { it.id }) { row ->
                ListItem(
                    headlineContent = {
                        Text(
                            text = row.name
                                ?: row.otherParticipantNormalizedDestination.orEmpty(),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    supportingContent = row.displaySnippet?.let {
                        {
                            Text(it, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    },
                    leadingContent = {
                        dev.bipinnatus.messaging.core.designsystem.ContactAvatar(
                            name = row.name,
                            photoUri = row.icon,
                            modifier = Modifier.size(44.dp),
                        )
                    },
                    trailingContent = {
                        Icon(
                            Icons.AutoMirrored.Filled.Send,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.outline,
                        )
                    },
                    modifier = Modifier.fillMaxWidth().clickable { onPick(row.id) },
                )
            }
        }
    }
}
