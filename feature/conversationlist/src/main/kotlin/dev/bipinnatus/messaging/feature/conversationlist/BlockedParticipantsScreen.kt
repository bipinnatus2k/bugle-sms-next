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
import androidx.compose.ui.unit.dp
import dev.bipinnatus.messaging.core.domain.Participant

/**
 * 拉黑列表屏(S7a P3;无状态 + 全回调,ConversationListScreen 同款纪律)。
 *
 * 行语义照旧(锚 BlockedParticipantListItemView.java:36-57 +
 * blocked_participant_list_item_view.xml):头像(首字/照片回退,ContactAvatar 承接
 * 旧 ContactIconView 的兜底语义)+ 名字(bidi 包装的显示名)+ 右侧 "UNBLOCK" 提示;
 * **点击整行即解拉黑**(无确认对话框,旧 :39 setOnClickListener → mData.unblock)。
 * 空态自动关屏经 [onEmptyList] 出参(旧 Fragment 的 finish 语义,见 VM 类注释)。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BlockedParticipantsScreen(
    state: BlockedParticipantsUiState,
    onUnblock: (Participant) -> Unit,
    onEmptyList: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    androidx.compose.runtime.LaunchedEffect(state.loaded, state.items.isEmpty()) {
        // 旧 onBlockedParticipantsCursorUpdated(:98-103):列表空 → finish。
        // loaded 门:首帧未回不算空(与旧 loader 时序一致,防闪退屏)。
        if (state.loaded && state.items.isEmpty()) {
            onEmptyList()
        }
    }
    Scaffold(
        modifier = modifier.testTag("blocked_participants_root"),
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.blocked_participants_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "返回",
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
            .padding(horizontal = 16.dp, vertical = 12.dp)
            .testTag("blocked_participant_${participant.id}"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        dev.bipinnatus.messaging.core.designsystem.ContactAvatar(
            name = displayName,
            photoUri = participant.profilePhotoUri,
            modifier = Modifier.size(40.dp),
        )
        Spacer(modifier = Modifier.width(12.dp))
        Text(
            text = displayName,
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = FontWeight.Normal,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Spacer(modifier = Modifier.width(12.dp))
        Text(
            text = stringResource(R.string.blocked_participants_unblock),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.primary,
        )
    }
}
