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
package dev.bipinnatus.messaging.feature.conversation

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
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
import androidx.compose.material.icons.filled.Archive
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.Unarchive
import androidx.compose.material.icons.filled.Block
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.bipinnatus.messaging.core.chatui.ChatAvatar
import dev.bipinnatus.messaging.core.designsystem.MessagingAvatarSize
import dev.bipinnatus.messaging.core.designsystem.MessagingPeopleOptions
import dev.bipinnatus.messaging.core.designsystem.MessagingSpacing
import dev.bipinnatus.messaging.core.domain.Participant

/**
 * People & Options 屏(S7a P4;数据经 [viewModel] 进,导航/宿主动作经回调出——
 * ConversationScreen 同款"VM 直入 + 回调出参"纪律)。
 *
 * 排布语义照旧(旧 PeopleAndOptionsFragment 的 CompositeAdapter 两分区:
 * people_and_options_fragment.xml + PeopleAndOptionsPartition :283-313):
 *  - "常规"分区(旧 R.string.general_settings_title):通知行(旧 SETTING_NOTIFICATION:
 *    点击建会话通知渠道后跳系统应用通知设置,渠道创建在 :app 桥内原样保留)、拉黑/
 *    解拉黑行(旧 SETTING_BLOCKED:仅一对一对方存在时出现,:191-197)、S7a 票面新增的
 *    加参与者/归档/删除行(入口恢复:旧入口在已休眠的 ConversationFragment 菜单里);
 *  - "此对话的参与者"分区(旧 R.string.participant_list_title):参与者行 = 头像/名/
 *    号码(旧 PersonItemView 的取数分支,PersonItemView.java:204-212)+ 拉黑徽标。
 *
 * 行为对齐锚:拉黑 = 确认对话框 → 入队 → 结果码 FINISH + 关屏(PeopleAndOptionsFragment
 * .java:142-161);解拉黑 = 无对话框直接入队(:142-145)。**刻意差异**(工单申报):
 * 参与者行长按复制号码(CopyContactDetailDialog)暂不迁移。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PeopleAndOptionsScreen(
    viewModel: PeopleAndOptionsViewModel,
    onBack: () -> Unit,
    onAddParticipants: () -> Unit,
    onBlockConfirmed: () -> Unit,
    onOpenNotifications: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    var showBlockDialog by remember { mutableStateOf(false) }
    var showDeleteDialog by remember { mutableStateOf(false) }
    val other = state.otherParticipant

    Scaffold(
        modifier = modifier.testTag("people_and_options_root"),
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.people_and_options_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.people_options_action_back),
                        )
                    }
                },
            )
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .padding(padding)
                .fillMaxSize()
                .testTag("people_and_options_list"),
        ) {
            item { SectionHeader(stringResource(R.string.people_options_section_general)) }
            // 通知行(旧 SETTING_NOTIFICATION):点击在 :app 桥内建渠道 + 跳系统设置。
            item {
                OptionRow(
                    icon = { Icon(Icons.Filled.Notifications, contentDescription = null) },
                    title = stringResource(R.string.people_options_notifications),
                    onClick = onOpenNotifications,
                    testTag = "people_options_notifications",
                )
            }
            // 拉黑/解拉黑行(旧 SETTING_BLOCKED,仅一对一)。
            if (other != null) {
                item {
                    val destination = other.displayDestination
                        ?: other.normalizedDestination
                    OptionRow(
                        icon = { Icon(Icons.Filled.Block, contentDescription = null) },
                        title = stringResource(
                            if (other.blocked) R.string.people_options_unblock
                            else R.string.people_options_block,
                            destination,
                        ),
                        onClick = {
                            if (other.blocked) {
                                // 解拉黑:无确认对话框,直接入队并停留(旧 :142-145)。
                                viewModel.setOtherParticipantBlocked(false)
                            } else {
                                showBlockDialog = true
                            }
                        },
                        testTag = "people_options_block",
                    )
                }
            }
            // 加参与者行(S7a P4;宿主桥切到选人屏)。
            item {
                OptionRow(
                    icon = { Icon(Icons.Filled.PersonAdd, contentDescription = null) },
                    title = stringResource(R.string.people_options_add_participants),
                    onClick = onAddParticipants,
                    testTag = "people_options_add_participants",
                )
            }
            // 归档/取消归档行(S7a 票面新增;数据经委托缝,入口恢复自休眠菜单)。
            item {
                OptionRow(
                    icon = {
                        Icon(
                            if (state.archived) Icons.Filled.Unarchive else Icons.Filled.Archive,
                            contentDescription = null,
                        )
                    },
                    title = stringResource(
                        if (state.archived) R.string.people_options_unarchive
                        else R.string.people_options_archive,
                    ),
                    onClick = {
                        if (state.archived) {
                            viewModel.unarchiveConversation()
                        } else {
                            viewModel.archiveConversation()
                            onBack()
                        }
                    },
                    testTag = "people_options_archive",
                )
            }
            // 删除会话行(S7a 票面新增;确认对话框 + 委托缝)。
            item {
                OptionRow(
                    icon = { Icon(Icons.Filled.DeleteOutline, contentDescription = null) },
                    title = stringResource(R.string.people_options_delete_conversation),
                    onClick = { showDeleteDialog = true },
                    testTag = "people_options_delete",
                )
            }
            item { SectionHeader(stringResource(R.string.people_options_section_participants)) }
            items(state.participants, key = { it.id }) { participant ->
                ParticipantRow(participant)
            }
        }
    }

    if (showBlockDialog && other != null) {
        val destination = other.displayDestination ?: other.normalizedDestination
        AlertDialog(
            onDismissRequest = { showBlockDialog = false },
            title = { Text(stringResource(R.string.people_options_block_confirmation_title, destination)) },
            text = { Text(stringResource(R.string.people_options_block_confirmation_message)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        showBlockDialog = false
                        viewModel.setOtherParticipantBlocked(true)
                        onBlockConfirmed()
                    },
                    modifier = Modifier.testTag("people_options_block_confirm"),
                ) { Text(stringResource(android.R.string.ok)) }
            },
            dismissButton = {
                TextButton(onClick = { showBlockDialog = false }) {
                    Text(stringResource(android.R.string.cancel))
                }
            },
        )
    }
    if (showDeleteDialog) {
        AlertDialog(
            onDismissRequest = { showDeleteDialog = false },
            title = { Text(stringResource(R.string.people_options_delete_confirmation_title)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        showDeleteDialog = false
                        viewModel.deleteConversation()
                        onBack()
                    },
                    modifier = Modifier.testTag("people_options_delete_confirm"),
                ) { Text(stringResource(R.string.people_options_delete_confirm)) }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteDialog = false }) {
                    Text(stringResource(R.string.people_options_delete_cancel))
                }
            },
        )
    }
}

@Composable
private fun SectionHeader(title: String) {
    Text(
        text = title,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier
            .fillMaxWidth()
            .padding(
                start = MessagingSpacing.l,
                top = MessagingSpacing.l,
                bottom = MessagingSpacing.xs,
            ),
    )
}

@Composable
private fun OptionRow(
    icon: @Composable () -> Unit,
    title: String,
    onClick: () -> Unit,
    testTag: String,
) {
    Column {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onClick)
                .padding(
                    horizontal = MessagingSpacing.l,
                    vertical = MessagingPeopleOptions.optionRowVerticalPadding,
                )
                .testTag(testTag),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(modifier = Modifier.size(MessagingSpacing.xl), contentAlignment = Alignment.Center) { icon() }
            Spacer(modifier = Modifier.width(MessagingSpacing.xl))
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        HorizontalDivider()
    }
}

@Composable
private fun ParticipantRow(participant: Participant) {
    // 取数分支照旧(ParticipantListItemData.java:46-52):有名字显名字 + 号码副行,
    // 无名字显号码(无副行,旧 details 为 null 的分支)。
    val displayName = participant.fullName?.takeUnless { it.isEmpty() }
        ?: participant.sendDestination
        ?: participant.displayDestination
        ?: participant.normalizedDestination
    val details = participant.fullName?.takeUnless { it.isEmpty() }
        ?.let { participant.sendDestination }
    Column {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    horizontal = MessagingSpacing.l,
                    vertical = MessagingPeopleOptions.participantRowVerticalPadding,
                )
                .testTag("people_participant_${participant.id}"),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ChatAvatar(
                name = displayName,
                photoUri = participant.profilePhotoUri,
                size = MessagingAvatarSize.picker,
            )
            Spacer(modifier = Modifier.width(MessagingSpacing.m))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = displayName,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.Normal,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                details?.let {
                    Text(
                        text = it,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (participant.blocked) {
                Text(
                    text = stringResource(R.string.people_options_blocked_badge),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }
        HorizontalDivider()
    }
}
