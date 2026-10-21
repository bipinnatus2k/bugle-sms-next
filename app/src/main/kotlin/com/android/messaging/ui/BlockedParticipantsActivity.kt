/*
 * Copyright (C) 2015 The Android Open Source Project
 * Copyright (C) 2024 The LineageOS Project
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

import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.ComposeView
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dagger.hilt.android.AndroidEntryPoint
import dev.bipinnatus.messaging.core.designsystem.BugleTheme
import dev.bipinnatus.messaging.feature.conversationlist.BlockedParticipantsScreen
import dev.bipinnatus.messaging.feature.conversationlist.BlockedParticipantsViewModel

/**
 * Show a list of currently blocked participants.
 */
@AndroidEntryPoint
class BlockedParticipantsActivity : BugleActionBarActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // S7a P1-P5 flip (S7a ticket; exemption filed like S1): the legacy fragment host below is
        // replaced by a ComposeView bound to BlockedParticipantsScreen (feature/conversationlist).
        // Empty-list auto-finish is carried by the bridge's onEmptyList callback (old
        // BlockedParticipantsFragment.onBlockedParticipantsCursorUpdated semantics).
        /**
         * S7a P3 拉黑列表翻转桥(ConversationAccess 同款接缝纪律):legacy
         * [BlockedParticipantsActivity](@AndroidEntryPoint 壳,manifest 不动)的屏数据走
         * [BlockedParticipantsViewModel](@HiltViewModel,组合期 hiltViewModel 解析——Activity 壳
         * 带 @AndroidEntryPoint 即可,同 Nav3 entries 里 ConversationListViewModel 的解析形态)。
         * 空态 = 屏内显式空页(S7a 真机反馈修正:原旧版 finish 语义被感知为"无法跳转")。
         */
        setContent {
            BugleTheme {
                val viewModel = hiltViewModel<BlockedParticipantsViewModel>()
                val state by viewModel.uiState.collectAsStateWithLifecycle()
                BlockedParticipantsScreen(
                    state = state,
                    onUnblock = viewModel::unblock,
                    onBack = { finish() },
                )
            }
        }
    }
}
