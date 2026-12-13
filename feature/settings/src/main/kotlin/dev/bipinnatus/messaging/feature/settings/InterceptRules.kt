/*
 * Copyright (C) 2026 The Android Open Source Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package dev.bipinnatus.messaging.feature.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.bipinnatus.messaging.core.domain.CustomCodeRule
import dev.bipinnatus.messaging.core.domain.CustomSpamRule
import dev.bipinnatus.messaging.core.domain.InterceptRuleRepository
import dev.bipinnatus.messaging.core.domain.SenderRule
import dev.bipinnatus.messaging.core.domain.SettingsRepository
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * 「拦截规则」屏(u10):自定义验证码规则 / 自定义垃圾规则 / 发件人白黑名单,
 * 三 section 列表 + 行内添加表单 + 删除。全局一套(非 per-sub——个人习惯不是卡
 * 特征,烤问裁定);白/黑由垃圾箱翻案与会话「标为垃圾」的确认框产生,本屏只读 +
 * 可删(不可新增)。section 装配提取成法(LongMethod 预算)。
 */
@Composable
fun InterceptRulesScreen(
    viewModel: InterceptRulesViewModel,
    title: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    SettingsScaffold(
        modifier = modifier,
        title = title,
        onBack = onBack,
    ) { modifier ->
        val codeRules by viewModel.codeRules.collectAsStateWithLifecycle()
        val spamRules by viewModel.spamRules.collectAsStateWithLifecycle()
        val senderRules by viewModel.senderRules.collectAsStateWithLifecycle()
        val codeRulesEnabled by viewModel.codeRulesEnabled.collectAsStateWithLifecycle()
        val interceptRulesEnabled by viewModel.interceptRulesEnabled.collectAsStateWithLifecycle()

        LazyColumn(modifier = modifier) {
            codeRulesSection(
                codeRules,
                codeRulesEnabled,
                viewModel::setCodeRulesEnabled,
                viewModel::addCodeRule,
                viewModel::removeCodeRule,
            )
            spamRulesSection(
                spamRules,
                interceptRulesEnabled,
                viewModel::setInterceptRulesEnabled,
                onAdd = { pattern, isRegex, strong ->
                    viewModel.addSpamRule(pattern, isRegex, if (strong) 2 else 1)
                },
                onDelete = viewModel::removeSpamRule,
            )
            senderRulesSection(
                senderRules,
                viewModel::removeSenderRule,
            )
        }
    }
}

private fun LazyListScope.codeRulesSection(
    rules: List<CustomCodeRule>,
    masterEnabled: Boolean,
    onMasterChange: (Boolean) -> Unit,
    onAdd: (keyword: String, regex: String, sender: String) -> Unit,
    onDelete: (Long) -> Unit,
) {
    item { SectionHeader(stringResource(R.string.intercept_code_rules_section)) }
    item {
        SwitchRow(
            title = stringResource(R.string.intercept_master_code_title),
            summary = stringResource(R.string.intercept_master_code_summary),
            checked = masterEnabled,
            onCheckedChange = onMasterChange,
        )
    }
    item { CodeRuleAddCard(onAdd = onAdd) }
    items(rules, key = { it.id }) { rule ->
        RuleRow(
            title = rule.keyword + " → " + rule.candidateRegex,
            summary = rule.senderPattern ?: stringResource(R.string.intercept_any_sender),
            onDelete = { onDelete(rule.id) },
        )
    }
}

private fun LazyListScope.spamRulesSection(
    rules: List<CustomSpamRule>,
    masterEnabled: Boolean,
    onMasterChange: (Boolean) -> Unit,
    onAdd: (pattern: String, isRegex: Boolean, strong: Boolean) -> Unit,
    onDelete: (Long) -> Unit,
) {
    item { SectionHeader(stringResource(R.string.intercept_spam_rules_section)) }
    item {
        SwitchRow(
            title = stringResource(R.string.intercept_master_spam_title),
            summary = stringResource(R.string.intercept_master_spam_summary),
            checked = masterEnabled,
            onCheckedChange = onMasterChange,
        )
    }
    item { SpamRuleAddCard(onAdd = onAdd) }
    items(rules, key = { it.id }) { rule ->
        RuleRow(
            title = rule.pattern,
            summary = stringResource(
                if (rule.isRegex) {
                    R.string.intercept_rule_kind_regex
                } else {
                    R.string.intercept_rule_kind_keyword
                },
            ) + " · " + stringResource(
                if (rule.weight >= 2) {
                    R.string.intercept_rule_weight_strong
                } else {
                    R.string.intercept_rule_weight_weak
                },
            ),
            onDelete = { onDelete(rule.id) },
        )
    }
}

private fun LazyListScope.senderRulesSection(
    rules: List<SenderRule>,
    onDelete: (String) -> Unit,
) {
    item { SectionHeader(stringResource(R.string.intercept_sender_rules_section)) }
    if (rules.isEmpty()) {
        item {
            Text(
                text = stringResource(R.string.intercept_sender_rules_empty),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            )
        }
    }
    items(rules, key = { it.id }) { rule ->
        RuleRow(
            title = rule.destination,
            summary = stringResource(
                if (rule.allow) {
                    R.string.intercept_sender_allow
                } else {
                    R.string.intercept_sender_deny
                },
            ),
            onDelete = { onDelete(rule.destination) },
        )
    }
}

@Composable
private fun CodeRuleAddCard(onAdd: (keyword: String, regex: String, sender: String) -> Unit) {
    var keyword by remember { mutableStateOf("") }
    var regex by remember { mutableStateOf("") }
    var sender by remember { mutableStateOf("") }
    Card(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            OutlinedTextField(
                value = keyword,
                onValueChange = { keyword = it },
                label = { Text(stringResource(R.string.intercept_code_keyword_label)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = regex,
                onValueChange = { regex = it },
                label = { Text(stringResource(R.string.intercept_code_regex_label)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = sender,
                onValueChange = { sender = it },
                label = { Text(stringResource(R.string.intercept_code_sender_label)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            TextButton(
                onClick = {
                    if (keyword.isNotBlank() && regex.isNotBlank()) {
                        onAdd(keyword.trim(), regex.trim(), sender.trim())
                        keyword = ""
                        regex = ""
                        sender = ""
                    }
                },
            ) { Text(stringResource(R.string.intercept_add)) }
        }
    }
}

@Composable
private fun SpamRuleAddCard(onAdd: (pattern: String, isRegex: Boolean, strong: Boolean) -> Unit) {
    var pattern by remember { mutableStateOf("") }
    var isRegex by remember { mutableStateOf(false) }
    var strong by remember { mutableStateOf(false) }
    Card(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            OutlinedTextField(
                value = pattern,
                onValueChange = { pattern = it },
                label = { Text(stringResource(R.string.intercept_spam_pattern_label)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = { isRegex = !isRegex }) {
                    Text(
                        stringResource(
                            if (isRegex) {
                                R.string.intercept_rule_kind_regex
                            } else {
                                R.string.intercept_rule_kind_keyword
                            },
                        ),
                    )
                }
                TextButton(onClick = { strong = !strong }) {
                    Text(
                        stringResource(
                            if (strong) {
                                R.string.intercept_rule_weight_strong
                            } else {
                                R.string.intercept_rule_weight_weak
                            },
                        ),
                    )
                }
            }
            TextButton(
                onClick = {
                    if (pattern.isNotBlank()) {
                        onAdd(pattern.trim(), isRegex, strong)
                        pattern = ""
                    }
                },
            ) { Text(stringResource(R.string.intercept_add)) }
        }
    }
}

@Composable
private fun RuleRow(title: String, summary: String, onDelete: () -> Unit) {
    Card(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 12.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.bodyMedium)
                Text(
                    summary,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            TextButton(onClick = onDelete) {
                Text(stringResource(R.string.intercept_delete))
            }
        }
    }
}

/**
 * 拦截规则 ViewModel(u10):[InterceptRuleRepository] 三流的直读 + CRUD 转发。
 * 添加/删除即时生效(Room 失效 → 缓存刷新 → 下条短信走新规则)。
 */
@HiltViewModel
class InterceptRulesViewModel @Inject constructor(
    private val repository: InterceptRuleRepository,
    private val settingsRepository: SettingsRepository,
) : ViewModel() {

    val codeRules: StateFlow<List<CustomCodeRule>> =
        repository.observeCodeRules().stateIn(
            viewModelScope,
            SharingStarted.Eagerly,
            emptyList(),
        )

    val spamRules: StateFlow<List<CustomSpamRule>> =
        repository.observeSpamRules().stateIn(
            viewModelScope,
            SharingStarted.Eagerly,
            emptyList(),
        )

    val senderRules: StateFlow<List<SenderRule>> =
        repository.observeSenderRules().stateIn(
            viewModelScope,
            SharingStarted.Eagerly,
            emptyList(),
        )

    fun addCodeRule(keyword: String, regex: String, sender: String) {
        viewModelScope.launch {
            repository.addCodeRule(keyword, regex, sender.ifEmpty { null })
        }
    }

    fun removeCodeRule(id: Long) {
        viewModelScope.launch { repository.removeCodeRule(id) }
    }

    fun addSpamRule(pattern: String, isRegex: Boolean, weight: Int) {
        viewModelScope.launch { repository.addSpamRule(pattern, isRegex, weight) }
    }

    fun removeSpamRule(id: Long) {
        viewModelScope.launch { repository.removeSpamRule(id) }
    }

    fun removeSenderRule(destination: String) {
        viewModelScope.launch { repository.removeSenderRule(destination) }
    }

    /** 自定义验证码规则总开关(关 = 自定义规则不进缓存快照,内置提取照常)。 */
    val codeRulesEnabled: StateFlow<Boolean> =
        settingsRepository.observeCodeRulesEnabled().stateIn(
            viewModelScope,
            SharingStarted.Eagerly,
            true,
        )

    fun setCodeRulesEnabled(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setCodeRulesEnabled(enabled) }
    }

    /** 拦截域总开关(关 = 垃圾自定义规则与白/黑名单不进快照,内置拦截照常)。 */
    val interceptRulesEnabled: StateFlow<Boolean> =
        settingsRepository.observeInterceptRulesEnabled().stateIn(
            viewModelScope,
            SharingStarted.Eagerly,
            true,
        )

    fun setInterceptRulesEnabled(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setInterceptRulesEnabled(enabled) }
    }
}
