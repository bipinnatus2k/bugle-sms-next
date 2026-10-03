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

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.bipinnatus.messaging.core.domain.ConversationRepository
import dev.bipinnatus.messaging.core.domain.Participant
import javax.inject.Inject
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * 拉黑列表 UI 状态(纯数据)。
 *
 * @property loaded    首个数据流已回(旧 loader 的 onLoadFinished 等价物)——
 *                     空态自动关屏的判定前提(见 VM 类注释)。
 * @property items     拉黑参与者行(`participants WHERE blocked = 1`,无排序,同旧)。
 */
data class BlockedParticipantsUiState(
    val loaded: Boolean = false,
    val items: List<Participant> = emptyList(),
)

/**
 * 拉黑列表 VM(S7a P3;ConversationListViewModel 同款 @HiltViewModel + StateFlow 模式):
 *
 *  - 数据 = [ConversationRepository.observeBlockedParticipants](Room Flow,查询语义锚
 *    旧 BlockedParticipantsData.java:63-66);
 *  - 解拉黑 = [ConversationRepository.setDestinationBlocked](destination, false, null)
 *    ——会话 id 传 null 与旧 BlockedParticipantsFragment 的行 unblock 同形
 *    (ParticipantListItemData.unblock,ParticipantListItemData.java:90-94):action 体
 *    自行按目的地反查会话并联动取消归档;toast 反馈在 :app 委托缝实现侧照旧挂
 *    BugleActionToasts 监听器。
 *
 * **空态自动关屏**(旧语义):BlockedParticipantsFragment
 * .onBlockedParticipantsCursorUpdated 在列表为空时 finish 宿主(:98-103)——本 VM 不持有
 * 宿主,以 [BlockedParticipantsUiState.loaded] + 空列表暴露状态,由宿主桥监听后 finish
 * (回调形态照 ConversationListScreen 的 onXxx 出参纪律)。
 */
@HiltViewModel
class BlockedParticipantsViewModel @Inject constructor(
    private val repository: ConversationRepository,
) : ViewModel() {

    // Eagerly 启动:小屏单流,保持"到达即装载"语义(ConversationListViewModel 同款),
    // 空态自动关屏的判定不依赖 UI 订阅时机。
    val uiState: StateFlow<BlockedParticipantsUiState> = repository
        .observeBlockedParticipants()
        .map { BlockedParticipantsUiState(loaded = true, items = it) }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.Eagerly,
            initialValue = BlockedParticipantsUiState(),
        )

    /** 解拉黑一行(旧行点击即解,无确认对话框;BlockedParticipantListItemView.java:39)。 */
    fun unblock(participant: Participant) {
        viewModelScope.launch {
            repository.setDestinationBlocked(participant.normalizedDestination, false, null)
        }
    }
}
