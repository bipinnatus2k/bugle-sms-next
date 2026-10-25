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
package dev.bipinnatus.messaging.feature.conversationlist

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import dev.bipinnatus.messaging.core.chatui.ChatAvatar
import dev.bipinnatus.messaging.core.designsystem.MessagingAvatarSize
import dev.bipinnatus.messaging.core.designsystem.MessagingSpacing
import dev.bipinnatus.messaging.core.domain.Participant

/**
 * 拉黑列表屏(S7a P3;无状态 + 全回调,ConversationListScreen 同款纪律)。
 *
 * 行语义照旧(锚 BlockedParticipantListItemView.java:36-57 +
 * blocked_participant_list_item_view.xml):头像(首字/照片回退,由 `:core:chatui` 的
 * ChatAvatar 承接旧 ContactIconView 的兜底语义)+ 名字(bidi 包装的显示名)+ 右侧 "UNBLOCK" 提示;
 * **点击整行即解拉黑**(无确认对话框,旧 :39 setOnClickListener → mData.unblock)。
 * 空态 = 显式空页(S7a 真机反馈修正,原旧版 finish 语义被感知为"无法跳转")。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BlockedParticipantsScreen(
    state: BlockedParticipantsUiState,
    onUnblock: (Participant) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    // S7a 真机反馈修正:旧"空态即 finish"被感知为"无法跳转"(点进去秒退)。
    // 改为显式空态页(标题 + 空文案 + 返回),自诊断:见空页 = 当前无拉黑行
    // (或数据缺,可对照 D1 participants 面板);有行仍不显 = 数据路径 bug,另报。
    Scaffold(
        modifier = modifier.testTag("blocked_participants_root"),
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.blocked_participants_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(
                                R.string.conversation_list_action_back,
                            ),
                        )
                    }
                },
            )
        },
    ) { padding ->
        when {
            // 首帧未回:与旧 loader 时序一致,防闪空。
            !state.loaded -> Box(modifier = Modifier.padding(padding).fillMaxSize())
            state.items.isEmpty() -> Box(
                modifier = Modifier
                    .padding(padding)
                    .fillMaxSize()
                    .testTag("blocked_participants_empty"),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    stringResource(R.string.blocked_participants_empty),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            else -> LazyColumn(
                modifier = Modifier
                    .padding(padding)
                    .fillMaxSize()
                    .testTag("blocked_participants_list"),
            ) {
                items(state.items, key = { it.id }) { participant ->
                    BlockedParticipantRow(
                        participant = participant,
                        onUnblock = { onUnblock(participant) },
                    )
                }
            }
        }
    }
}

@Composable
private fun BlockedParticipantRow(
    participant: Participant,
    onUnblock: () -> Unit,
) {
    // 显示名取数照旧(ParticipantListItemData.java:46-52):有名字显名字,否则显号码。
    val displayName = participant.fullName?.takeUnless { it.isEmpty() }
        ?: participant.sendDestination
        ?: participant.displayDestination
        ?: participant.normalizedDestination
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onUnblock)
            .padding(horizontal = MessagingSpacing.l, vertical = MessagingSpacing.m)
            .testTag("blocked_participant_${participant.id}"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ChatAvatar(
            name = displayName,
            photoUri = participant.profilePhotoUri,
            size = MessagingAvatarSize.picker,
        )
        Spacer(modifier = Modifier.width(MessagingSpacing.m))
        Text(
            text = displayName,
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = FontWeight.Normal,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Spacer(modifier = Modifier.width(MessagingSpacing.m))
        Text(
            text = stringResource(R.string.blocked_participants_unblock),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.primary,
        )
    }
}
