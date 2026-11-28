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

package dev.bipinnatus.messaging.feature.spambox

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.bipinnatus.messaging.core.domain.SpamMessage
import dev.bipinnatus.messaging.core.domain.SpamboxRepository
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * 垃圾箱 ViewModel(u9 T4):[SpamboxRepository] 的活流直读(Room 失效驱动——翻案/
 * 删除即时反映,无需手动刷新)+ 两动作的转发面。无查询维、无分页(隔离区是有限集),
 * uiState 即行集本身。
 */
@HiltViewModel
class SpamboxViewModel @Inject constructor(
    private val spamboxRepository: SpamboxRepository,
) : ViewModel() {

    /** 拦截消息行集(新→旧;Eagerly:首帧即有快照,VM 可独立测)。 */
    val uiState: StateFlow<List<SpamMessage>> =
        spamboxRepository.observeSpamMessages()
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.Eagerly,
                initialValue = emptyList(),
            )

    /** 「不是垃圾」翻案(门禁面撤销 + 会话状态补推;仓库事务承载)。 */
    fun markNotSpam(messageId: String, allowSender: Boolean) {
        viewModelScope.launch { spamboxRepository.markNotSpam(messageId, allowSender) }
    }

    /** 删除一条垃圾消息(仓库复用 MessageRepository 的完整删除语义)。 */
    fun deleteSpamMessage(messageId: String) {
        viewModelScope.launch { spamboxRepository.deleteSpamMessage(messageId) }
    }
}
