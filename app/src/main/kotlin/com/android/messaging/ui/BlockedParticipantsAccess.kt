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
package com.android.messaging.ui

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.bipinnatus.messaging.core.designsystem.BugleTheme
import dev.bipinnatus.messaging.feature.conversationlist.BlockedParticipantsScreen
import dev.bipinnatus.messaging.feature.conversationlist.BlockedParticipantsViewModel

/**
 * S7a P3 拉黑列表翻转桥(ConversationAccess 同款接缝纪律):legacy
 * [BlockedParticipantsActivity](@AndroidEntryPoint 壳,manifest 不动)的屏数据走
 * [BlockedParticipantsViewModel](@HiltViewModel,组合期 hiltViewModel 解析——Activity 壳
 * 带 @AndroidEntryPoint 即可,同 Nav3 entries 里 ConversationListViewModel 的解析形态)。
 * 空态自动关屏 = 旧 BlockedParticipantsFragment.onBlockedParticipantsCursorUpdated
 * (:98-103)的 finish 语义,经屏的 onEmptyList 出参承接(VM 不持宿主)。
 */

/** Java 侧翻转桥(仅 [BlockedParticipantsActivity].onCreate 一处调用,src/ 豁免申报)。 */
fun ComposeView.bindBlockedParticipantsScreen(activity: ComponentActivity) {
    setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
    setContent {
        BugleTheme {
            val viewModel: BlockedParticipantsViewModel =
                androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel()
            val state by viewModel.uiState.collectAsStateWithLifecycle()
            BlockedParticipantsScreen(
                state = state,
                onUnblock = viewModel::unblock,
                onEmptyList = { activity.finish() },
                onBack = { activity.finish() },
            )
        }
    }
}
