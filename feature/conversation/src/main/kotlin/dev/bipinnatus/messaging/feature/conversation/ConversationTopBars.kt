package dev.bipinnatus.messaging.feature.conversation

import android.content.pm.PackageManager
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import dev.bipinnatus.messaging.core.domain.Message
import dev.bipinnatus.messaging.core.domain.Participant

/**
 * 选择模式的全部动作。屏幕装配一次,两个顶栏控件只派发;回调不携带消息——
 * 屏幕已从当前选中集解析出单条/批量语义。
 */
internal data class SelectionActions(
    val onClear: () -> Unit,
    val onShare: () -> Unit,
    val onForward: () -> Unit,
    val onSaveAttachments: () -> Unit,
    val onCopy: () -> Unit,
    val onViewDetails: () -> Unit,
    val onResend: () -> Unit,
    val onDownload: () -> Unit,
    val onDelete: () -> Unit,
)

/** 电话号形态代理:至少含一个数字,且只含电话号常见字符(排除邮箱等不可拨目的地)。 */
private fun isDialableNumber(destination: String): Boolean =
    destination.any { it.isDigit() } &&
        destination.all { it.isDigit() || it in "+()-. " }

/**
 * 常规顶栏:标题 + 返回 + 溢出菜单。菜单项依次为 通话 / 添加联系人 / People & options /
 * 归档(|取消归档)/ 删除会话;可见性门由各自的判定参数表达。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ConversationTopBar(
    title: String,
    archived: Boolean,
    otherParticipant: Participant?,
    onBack: () -> Unit,
    onOpenPeopleAndOptions: () -> Unit,
    onDial: (destination: String) -> Unit,
    onAddContact: (destination: String) -> Unit,
    onArchive: () -> Unit,
    onUnarchive: () -> Unit,
    onRequestDeleteConversation: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    // 系统特性在一次组合里查一次即可(画面/进程生命周期内不变)。
    val voiceCapable = remember(context) {
        context.packageManager.hasSystemFeature(PackageManager.FEATURE_TELEPHONY)
    }
    val peerPhone = otherParticipant?.sendDestination
        ?.takeUnless { it.isBlank() || !isDialableNumber(it) }
    val addContactTarget = otherParticipant?.takeIf { it.contactId == null }

    TopAppBar(
        modifier = modifier,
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
            IconButton(
                onClick = { menuOpen = true },
                modifier = Modifier.testTag(ConversationTestTags.TopBarOverflow),
            ) {
                Icon(
                    imageVector = Icons.Filled.MoreVert,
                    contentDescription = stringResource(R.string.conversation_action_more_options),
                )
            }
            DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                if (voiceCapable && peerPhone != null) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.conversation_action_call)) },
                        onClick = { menuOpen = false; onDial(peerPhone) },
                    )
                }
                if (addContactTarget != null) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.conversation_action_add_contact)) },
                        onClick = {
                            menuOpen = false
                            onAddContact(addContactTarget.normalizedDestination)
                        },
                    )
                }
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.people_and_options_title)) },
                    onClick = { menuOpen = false; onOpenPeopleAndOptions() },
                )
                DropdownMenuItem(
                    text = {
                        Text(
                            stringResource(
                                if (archived) R.string.people_options_unarchive
                                else R.string.people_options_archive,
                            )
                        )
                    },
                    onClick = {
                        menuOpen = false
                        if (archived) onUnarchive() else onArchive()
                    },
                )
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.conversation_action_delete)) },
                    onClick = { menuOpen = false; onRequestDeleteConversation() },
                )
            }
        },
    )
}

/**
 * 选择模式顶栏:退出 + 计数标题 + 动作图标 + 溢出菜单。动作可见性:
 *  - 分享/复制图标与 转发/详情/重发/下载 溢出项:仅恰好选中一条且满足各自的可见性条件;
 *  - 保存附件:任意选中集,只要含附件即显示;
 *  - 删除:任意选中集(批量删除 = 逐条入队)。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MessageSelectionTopBar(
    selectedCount: Int,
    single: Message?,
    selectionHasAttachments: Boolean,
    actions: SelectionActions,
    modifier: Modifier = Modifier,
) {
    TopAppBar(
        modifier = modifier,
        title = { Text(stringResource(R.string.message_selection_title, selectedCount)) },
        navigationIcon = {
            IconButton(onClick = actions.onClear) {
                Icon(
                    Icons.Filled.Close,
                    contentDescription = stringResource(R.string.message_selection_clear),
                )
            }
        },
        actions = {
            if (single?.canForwardMessage == true) {
                IconButton(
                    onClick = actions.onShare,
                    modifier = Modifier.testTag(ConversationTestTags.MessageActionShare),
                ) {
                    Icon(
                        Icons.Filled.Share,
                        contentDescription = stringResource(R.string.message_action_share),
                    )
                }
            }
            if (single?.canCopyToClipboard() == true) {
                IconButton(
                    onClick = actions.onCopy,
                    modifier = Modifier.testTag(ConversationTestTags.MessageActionCopy),
                ) {
                    Icon(
                        Icons.Filled.ContentCopy,
                        contentDescription = stringResource(R.string.message_action_copy_text),
                    )
                }
            }
            var menuOpen by remember { mutableStateOf(false) }
            IconButton(
                onClick = { menuOpen = true },
                modifier = Modifier.testTag(ConversationTestTags.MessageActionOverflow),
            ) {
                Icon(
                    imageVector = Icons.Filled.MoreVert,
                    contentDescription = stringResource(R.string.conversation_action_more_actions),
                )
            }
            DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                if (single?.canForwardMessage == true) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.message_action_forward)) },
                        onClick = { menuOpen = false; actions.onForward() },
                    )
                }
                if (selectionHasAttachments) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.message_action_save_attachment)) },
                        onClick = { menuOpen = false; actions.onSaveAttachments() },
                    )
                }
                if (single != null) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.message_action_view_details)) },
                        onClick = { menuOpen = false; actions.onViewDetails() },
                    )
                }
                if (single?.showResend == true) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.message_action_resend)) },
                        onClick = { menuOpen = false; actions.onResend() },
                    )
                }
                if (single?.showDownload == true) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.message_action_download)) },
                        onClick = { menuOpen = false; actions.onDownload() },
                    )
                }
            }
            IconButton(
                onClick = actions.onDelete,
                modifier = Modifier.testTag(ConversationTestTags.MessageActionDelete),
            ) {
                Icon(
                    Icons.Filled.DeleteOutline,
                    contentDescription = stringResource(R.string.message_action_delete_message),
                )
            }
        },
    )
}
