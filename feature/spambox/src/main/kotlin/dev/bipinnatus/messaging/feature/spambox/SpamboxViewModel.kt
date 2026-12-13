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
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

/** 已拦截列表的置信度分档(判定 score ≥ 阈值视为已确认;依据字段见 [SpamMessage])。 */
enum class SpamTierFilter { ALL, SUSPECT, CONFIRMED }

/**
 * 已拦截屏 UI 状态(2026-12-12 重设计):列表 / 加载中(骨架) / 错误 / 搜索与筛选 /
 * 多选。加载与空态分离(骨架屏替代旧 emptyList 首帧闪空态);error 仅记一次
 * 上游失败,保留已有列表(重试由 [SpamboxViewModel.retry] 触发重订阅)。
 */
data class SpamboxUiState(
    val loading: Boolean = true,
    val error: Boolean = false,
    val messages: List<SpamMessage> = emptyList(),
    val query: String = "",
    val tier: SpamTierFilter = SpamTierFilter.ALL,
    val selectionMode: Boolean = false,
    val selectedIds: Set<String> = emptySet(),
)

/**
 * 已拦截 ViewModel:拦截消息活流直读(Room 失效驱动)+ 搜索/筛选/多选状态 +
 * 翻案/删除/批量动作转发。无分页(拦截集是有限集)。
 */
@HiltViewModel
class SpamboxViewModel @Inject constructor(
    private val spamboxRepository: SpamboxRepository,
) : ViewModel() {

    private val _uiState = MutableStateFlow(SpamboxUiState())
    val uiState: StateFlow<SpamboxUiState> = _uiState.asStateFlow()

    init {
        collectMessages()
    }

    private fun collectMessages() {
        viewModelScope.launch {
            spamboxRepository.observeSpamMessages()
                .catch {
                    _uiState.update { s -> s.copy(loading = false, error = true) }
                }
                .collect { rows ->
                    _uiState.update {
                        it.copy(loading = false, error = false, messages = rows)
                    }
                }
        }
    }

    /** 错误态重试(重新订阅上游;成功后 error 自动清除——见 collectMessages)。 */
    fun retry() {
        _uiState.update { it.copy(loading = true, error = false) }
        collectMessages()
    }

    fun onQueryChange(query: String) {
        _uiState.update { it.copy(query = query) }
    }

    fun onTierChange(tier: SpamTierFilter) {
        _uiState.update { it.copy(tier = tier) }
    }

    /** 长按进入选择模式并选中该行(原型:长按任意一行 → 多选)。 */
    fun onRowLongPress(messageId: String) {
        _uiState.update {
            it.copy(selectionMode = true, selectedIds = it.selectedIds + messageId)
        }
    }

    fun toggleSelected(messageId: String) {
        _uiState.update {
            val next = if (messageId in it.selectedIds) {
                it.selectedIds - messageId
            } else {
                it.selectedIds + messageId
            }
            it.copy(selectedIds = next, selectionMode = next.isNotEmpty() || it.selectionMode)
        }
    }

    fun selectAllVisible() {
        val visible = filteredMessages(_uiState.value).map { it.messageId }.toSet()
        _uiState.update { it.copy(selectedIds = it.selectedIds + visible) }
    }

    fun exitSelection() {
        _uiState.update { it.copy(selectionMode = false, selectedIds = emptySet()) }
    }

    /** 「不是垃圾」翻案(门禁面撤销 + 会话状态补推;仓库事务承载)。 */
    fun markNotSpam(messageId: String, allowSender: Boolean) {
        viewModelScope.launch { spamboxRepository.markNotSpam(messageId, allowSender) }
    }

    /** 删除一条被拦截消息(仓库复用 MessageRepository 的完整删除语义)。 */
    fun deleteSpamMessage(messageId: String) {
        viewModelScope.launch { spamboxRepository.deleteSpamMessage(messageId) }
    }

    /** 批量恢复:逐条翻案(allowSender=false)——仓库无批量面,UI 层串行转发。 */
    fun markNotSpamBatch(ids: Collection<String>) {
        val targets = ids.toList()
        viewModelScope.launch {
            targets.forEach { spamboxRepository.markNotSpam(it, allowSender = false) }
        }
    }

    /** 批量删除:逐条删除(同上)。 */
    fun deleteSpamBatch(ids: Collection<String>) {
        val targets = ids.toList()
        viewModelScope.launch {
            targets.forEach { spamboxRepository.deleteSpamMessage(it) }
        }
    }
}

/** 置信度分档:score ≥ 0.8 = 已确认,其余 = 疑似(阈值与引擎裁决同域,仅呈现分档)。 */
fun SpamMessage.isConfirmedSpam(): Boolean = score >= CONFIRMED_THRESHOLD

private const val CONFIRMED_THRESHOLD = 0.8f

/** 搜索(发件人/正文包含)+ 分档过滤后的可见行集(保序:新→旧)。 */
fun filteredMessages(state: SpamboxUiState): List<SpamMessage> {
    val q = state.query.trim()
    return state.messages.filter { row ->
        val tierOk = when (state.tier) {
            SpamTierFilter.ALL -> true
            SpamTierFilter.CONFIRMED -> row.isConfirmedSpam()
            SpamTierFilter.SUSPECT -> !row.isConfirmedSpam()
        }
        val queryOk = q.isEmpty() ||
            (row.senderDestination?.contains(q, ignoreCase = true) == true) ||
            (row.snippet?.contains(q, ignoreCase = true) == true)
        tierOk && queryOk
    }
}
