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
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.bipinnatus.messaging.core.designsystem.MessagingSpacing
import dev.bipinnatus.messaging.core.domain.CustomCodeRule
import dev.bipinnatus.messaging.core.domain.CustomExemptRule
import dev.bipinnatus.messaging.core.domain.CustomSpamRule
import dev.bipinnatus.messaging.core.domain.InterceptRuleRepository
import dev.bipinnatus.messaging.core.domain.SenderRule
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
 *
 * u14:第四 section「负规则/豁免词」——命中恒不拦截(强豁免,仅次于验证码守卫);
 * 与垃圾规则同表单形态(关键词/正则切换,无强弱档)。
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
        val exemptRules by viewModel.exemptRules.collectAsStateWithLifecycle()
        val senderRules by viewModel.senderRules.collectAsStateWithLifecycle()

        LazyColumn(modifier = modifier) {
            codeRulesSection(codeRules, viewModel::addCodeRule, viewModel::removeCodeRule)
            spamRulesSection(
                spamRules,
                onAdd = { pattern, isRegex, strong ->
                    viewModel.addSpamRule(pattern, isRegex, if (strong) 2 else 1)
                },
                onDelete = viewModel::removeSpamRule,
            )
            exemptRulesSection(
                exemptRules,
                onAdd = viewModel::addExemptRule,
                onDelete = viewModel::removeExemptRule,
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
    onAdd: (keyword: String, regex: String, sender: String) -> Unit,
    onDelete: (Long) -> Unit,
) {
    item { SectionHeader(stringResource(R.string.intercept_code_rules_section)) }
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
    onAdd: (pattern: String, isRegex: Boolean, strong: Boolean) -> Unit,
    onDelete: (Long) -> Unit,
) {
    item { SectionHeader(stringResource(R.string.intercept_spam_rules_section)) }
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

/** u14:豁免词 section(关键词/正则切换,无强弱档——命中恒豁免)。 */
private fun LazyListScope.exemptRulesSection(
    rules: List<CustomExemptRule>,
    onAdd: (pattern: String, isRegex: Boolean) -> Unit,
    onDelete: (Long) -> Unit,
) {
    item { SectionHeader(stringResource(R.string.intercept_exempt_rules_section)) }
    item { ExemptRuleAddCard(onAdd = onAdd) }
    items(rules, key = { it.id }) { rule ->
        RuleRow(
            title = rule.pattern,
            summary = stringResource(
                if (rule.isRegex) {
                    R.string.intercept_rule_kind_regex
                } else {
                    R.string.intercept_rule_kind_keyword
                },
            ) + " · " + stringResource(R.string.intercept_exempt_summary),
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
                modifier = Modifier.padding(
                    horizontal = MessagingSpacing.l,
                    vertical = MessagingSpacing.xs,
                ),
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
    Card(
        modifier = Modifier.fillMaxWidth()
            .padding(horizontal = MessagingSpacing.l, vertical = MessagingSpacing.xs),
    ) {
        Column(
            modifier = Modifier.padding(MessagingSpacing.m),
            verticalArrangement = Arrangement.spacedBy(MessagingSpacing.xs),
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
    Card(
        modifier = Modifier.fillMaxWidth()
            .padding(horizontal = MessagingSpacing.l, vertical = MessagingSpacing.xs),
    ) {
        Column(
            modifier = Modifier.padding(MessagingSpacing.m),
            verticalArrangement = Arrangement.spacedBy(MessagingSpacing.xs),
        ) {
            OutlinedTextField(
                value = pattern,
                onValueChange = { pattern = it },
                label = { Text(stringResource(R.string.intercept_spam_pattern_label)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(MessagingSpacing.s)) {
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

/** u14:豁免词添加卡(关键词/正则切换;无强弱档)。 */
@Composable
private fun ExemptRuleAddCard(onAdd: (pattern: String, isRegex: Boolean) -> Unit) {
    var pattern by remember { mutableStateOf("") }
    var isRegex by remember { mutableStateOf(false) }
    Card(
        modifier = Modifier.fillMaxWidth()
            .padding(horizontal = MessagingSpacing.l, vertical = MessagingSpacing.xs),
    ) {
        Column(
            modifier = Modifier.padding(MessagingSpacing.m),
            verticalArrangement = Arrangement.spacedBy(MessagingSpacing.xs),
        ) {
            OutlinedTextField(
                value = pattern,
                onValueChange = { pattern = it },
                label = { Text(stringResource(R.string.intercept_spam_pattern_label)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(MessagingSpacing.s)) {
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
            }
            TextButton(
                onClick = {
                    if (pattern.isNotBlank()) {
                        onAdd(pattern.trim(), isRegex)
                        pattern = ""
                    }
                },
            ) { Text(stringResource(R.string.intercept_add)) }
        }
    }
}

@Composable
private fun RuleRow(title: String, summary: String, onDelete: () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth()
            .padding(horizontal = MessagingSpacing.l, vertical = MessagingSpacing.xs),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    start = MessagingSpacing.m,
                    end = MessagingSpacing.xs,
                    top = MessagingSpacing.s,
                    bottom = MessagingSpacing.s,
                ),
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
 * u14:+豁免第四流(exemptRules)与增删转发。
 */
@HiltViewModel
class InterceptRulesViewModel @Inject constructor(
    private val repository: InterceptRuleRepository,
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

    /** u14:豁免词流(规则屏第四 section 读面)。 */
    val exemptRules: StateFlow<List<CustomExemptRule>> =
        repository.observeExemptRules().stateIn(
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

    /** u14:新增豁免词。 */
    fun addExemptRule(pattern: String, isRegex: Boolean) {
        viewModelScope.launch { repository.addExemptRule(pattern, isRegex) }
    }

    fun removeExemptRule(id: Long) {
        viewModelScope.launch { repository.removeExemptRule(id) }
    }

    fun removeSenderRule(destination: String) {
        viewModelScope.launch { repository.removeSenderRule(destination) }
    }
}
