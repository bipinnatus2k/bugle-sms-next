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

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import dev.bipinnatus.messaging.core.domain.ConversationDeletion
import dev.bipinnatus.messaging.core.domain.ConversationOptions
import dev.bipinnatus.messaging.core.domain.ConversationRepository
import dev.bipinnatus.messaging.core.domain.Participant
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * People & Options UI 状态(纯数据)。
 *
 * @property isLoading    首个数据流未回。
 * @property participants 会话非自身参与者(旧 getParticipantListExcludingSelf 语义)。
 * @property options      会话元数据快照(归档态 + 删除 cutoff 锚);行缺失 = null。
 */
data class PeopleAndOptionsUiState(
    val isLoading: Boolean = false,
    val participants: List<Participant> = emptyList(),
    val options: ConversationOptions? = null,
) {
    /**
     * 一对一对方的参与者(旧 PeopleAndOptionsData 的 otherParticipant 判定:
     * 非自身参与者恰一个才非空,PeopleAndOptionsFragment.java:119-121)——
     * 拉黑行仅一对一出现(旧 OptionsListAdapter.getCount 对 null 减行,:191-197)。
     */
    val otherParticipant: Participant? get() = participants.singleOrNull()

    /** 会话是否已归档(元数据未装载 = false,行照常渲染)。 */
    val archived: Boolean get() = options?.archived ?: false
}

/**
 * People & Options VM(S7a P4;ContactPickerViewModel 同款"普通 VM + 工厂"模式——
 * 携 conversationId 参数,不走 @HiltViewModel)。数据双流 combine(S3a 的 combine 模式):
 * 参与者流 + 会话元数据流(Room 失效驱动,操作落库自动刷新);写操作全部经
 * [ConversationRepository] 的委托缝(旧 Action 入队,事务/通知零漂移):
 *
 *  - 拉黑/解拉黑:旧 PeopleAndOptionsData.setDestinationBlocked(:175-185)——
 *    传会话 id + 目的地(一对一对方),action 体联动归档/取消归档;
 *  - 归档/取消归档:旧 ConversationData.archiveConversation/unarchiveConversation
 *    (:636-641);
 *  - 删除:旧 ConversationData.deleteConversation(:624-632)——cutoff = 元数据行的
 *    sort_timestamp(按"用户可见的最后消息"删),行缺失回退当前时刻。
 */
class PeopleAndOptionsViewModel(
    private val repository: ConversationRepository,
    private val conversationId: String,
) : ViewModel() {

    private val _state = MutableStateFlow(PeopleAndOptionsUiState(isLoading = true))
    val state: StateFlow<PeopleAndOptionsUiState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            combine(
                repository.observeConversationParticipants(conversationId),
                repository.observeConversationOptions(conversationId),
            ) { participants, options ->
                PeopleAndOptionsUiState(participants = participants, options = options)
            }.collect { _state.value = it }
        }
    }

    /** 屏蔽/解除屏蔽一对一对方(屏幕侧负责确认对话框与关屏时序,同旧 Fragment 分工)。 */
    fun setOtherParticipantBlocked(blocked: Boolean) {
        val other = _state.value.otherParticipant ?: return
        viewModelScope.launch {
            repository.setDestinationBlocked(other.normalizedDestination, blocked, conversationId)
        }
    }

    /** 归档会话(旧 UpdateConversationArchiveStatusAction.archiveConversation 入队)。 */
    fun archiveConversation() {
        viewModelScope.launch { repository.archiveConversation(conversationId) }
    }

    /** 取消归档会话(同一 action 的 isArchive=false 分支)。 */
    fun unarchiveConversation() {
        viewModelScope.launch { repository.unarchiveConversation(conversationId) }
    }

    /** 删除会话(cutoff 锚见类注释;逐条目删除形态 = 旧单会话删除的同一委托缝)。 */
    fun deleteConversation() {
        viewModelScope.launch {
            val cutoff = _state.value.options?.sortTimestamp
                ?: System.currentTimeMillis()
            repository.deleteConversations(
                listOf(ConversationDeletion(conversationId, cutoff)),
            )
        }
    }

    companion object {
        fun factory(
            repository: ConversationRepository,
            conversationId: String,
        ): ViewModelProvider.Factory = ViewModelFactory(repository, conversationId)

        class ViewModelFactory(
            private val repository: ConversationRepository,
            private val conversationId: String,
        ) : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T =
                PeopleAndOptionsViewModel(repository, conversationId) as T
        }
    }
}
