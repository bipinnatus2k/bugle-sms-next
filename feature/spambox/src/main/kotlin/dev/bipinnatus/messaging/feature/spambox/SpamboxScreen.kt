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

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.bipinnatus.messaging.core.domain.MessageTag
import dev.bipinnatus.messaging.core.domain.SpamMessage
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 垃圾箱屏(u9 T4):被拦截消息的隔离列表。**这不是 Stream 面**——按 R1/Q6 裁定
 * (非 Stream 表面 = m3 组件 token 化保留),Scaffold/TopAppBar/TextButton 走 m3;
 * 行为简单列表(发送者/摘要/时间 + 两动作),无滑动、无分页、无复杂手势——
 * 不需要 chatui 原语。
 *
 * 时间格式:通知面/会话列表用的 SimpleDateFormat 简式(MM-dd HH:mm;隔离区低频
 * 浏览面,非聊天时序面,不做日历日聚合)。
 *
 * @param state    拦截消息行集(新→旧)。
 * @param onMarkNotSpam 「不是垃圾」翻案(messageId;allowSender = 确认框勾选「同时
 *                      放行该发件人」→ 发件人白名单,u10)。
 * @param onDelete 删除(messageId)。
 * @param onBack   返回(出栈由 :app 宿主接线完成)。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SpamboxScreen(
    state: List<SpamMessage>,
    onMarkNotSpam: (messageId: String, allowSender: Boolean) -> Unit,
    onDelete: (String) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.spambox_title)) },
                navigationIcon = {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier.semantics {
                            contentDescription = BACK_CONTENT_DESCRIPTION
                        },
                    ) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = null,
                        )
                    }
                },
            )
        },
    ) { padding ->
        if (state.isEmpty()) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .testTag(SPAMBOX_EMPTY_TAG),
                verticalArrangement = Arrangement.Center,
            ) {
                Text(
                    text = stringResource(R.string.spambox_empty),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = SPAMBOX_ROW_PADDING),
                )
            }
        } else {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .testTag(SPAMBOX_LIST_TAG),
            ) {
                items(state, key = { it.messageId }) { message ->
                    SpamRow(
                        message = message,
                        onMarkNotSpam = onMarkNotSpam,
                        onDelete = onDelete,
                    )
                }
            }
        }
    }
}

@Composable
private fun SpamRow(
    message: SpamMessage,
    onMarkNotSpam: (messageId: String, allowSender: Boolean) -> Unit,
    onDelete: (String) -> Unit,
) {
    // u10:翻案确认框行局部状态(勾选「同时放行该发件人」,默认不勾)。
    var confirmNotSpam by remember { mutableStateOf(false) }
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(
                horizontal = SPAMBOX_ROW_PADDING,
                vertical = SPAMBOX_ROW_SPACING,
            )
            .testTag(SPAMBOX_ROW_TAG),
    ) {
        Column(modifier = Modifier.padding(SPAMBOX_ROW_PADDING)) {
            Text(
                text = message.senderDestination
                    ?: stringResource(R.string.spambox_unknown_sender),
                style = MaterialTheme.typography.titleSmall,
            )
            Spacer(modifier = Modifier.height(SPAMBOX_ROW_SPACING))
            Text(
                text = message.snippet ?: "",
                style = MaterialTheme.typography.bodyMedium,
                maxLines = SPAMBOX_SNIPPET_MAX_LINES,
            )
            // T5(u15):主标签徽标(第一标签 = 主类;空 = 未打标,不渲染)。
            message.tags.firstOrNull()?.let { primaryTag ->
                Text(
                    text = stringResource(tagLabelRes(primaryTag)),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.testTag(SPAMBOX_TAG_TAG),
                )
            }
            Text(
                text = formatReceived(message.receivedTimestamp),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
            ) {
                TextButton(
                    onClick = { confirmNotSpam = true },
                    modifier = Modifier.testTag(SPAMBOX_NOT_SPAM_TAG),
                ) {
                    Text(stringResource(R.string.spambox_action_not_spam))
                }
                TextButton(
                    onClick = { onDelete(message.messageId) },
                    modifier = Modifier.testTag(SPAMBOX_DELETE_TAG),
                ) {
                    Text(stringResource(R.string.spambox_action_delete))
                }
            }
        }
    }
    if (confirmNotSpam) {
        NotSpamConfirmDialog(
            onConfirm = { allowSender ->
                confirmNotSpam = false
                onMarkNotSpam(message.messageId, allowSender)
            },
            onDismiss = { confirmNotSpam = false },
        )
    }
}

/** u10:「不是垃圾」确认框(勾选「同时放行该发件人」→ 发件人白名单;默认不勾)。 */
@Composable
private fun NotSpamConfirmDialog(
    onConfirm: (allowSender: Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    var allowSender by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.spambox_action_not_spam)) },
        text = {
            Column {
                Text(stringResource(R.string.spambox_not_spam_confirm))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(
                        checked = allowSender,
                        onCheckedChange = { allowSender = it },
                    )
                    Text(stringResource(R.string.spambox_not_spam_allow_sender))
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onConfirm(allowSender) },
                modifier = Modifier.testTag(SPAMBOX_CONFIRM_TAG),
            ) {
                Text(stringResource(R.string.spambox_confirm))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.spambox_cancel))
            }
        },
    )
}

/** T5(u15):[MessageTag] → 展示字符串资源(FBS 14 类原样)。 */
internal fun tagLabelRes(tag: MessageTag): Int = when (tag) {
    MessageTag.AD_LOAN -> R.string.spambox_tag_ad_loan
    MessageTag.AD_NETWORK_SERVICE -> R.string.spambox_tag_ad_network_service
    MessageTag.AD_OTHER -> R.string.spambox_tag_ad_other
    MessageTag.AD_REAL_ESTATE -> R.string.spambox_tag_ad_real_estate
    MessageTag.AD_RETAIL -> R.string.spambox_tag_ad_retail
    MessageTag.FR_FINANCIAL -> R.string.spambox_tag_fr_financial
    MessageTag.FR_OTHER -> R.string.spambox_tag_fr_other
    MessageTag.FR_PHISHING_BANK -> R.string.spambox_tag_fr_phishing_bank
    MessageTag.FR_PHISHING_OTHER -> R.string.spambox_tag_fr_phishing_other
    MessageTag.IL_ESCORT_SERVICE -> R.string.spambox_tag_il_escort_service
    MessageTag.IL_FAKE_ID_AND_INVOICE -> R.string.spambox_tag_il_fake_id_and_invoice
    MessageTag.IL_GAMBLING -> R.string.spambox_tag_il_gambling
    MessageTag.IL_POLITICAL_PROPAGANDA -> R.string.spambox_tag_il_political_propaganda
    MessageTag.OTHER -> R.string.spambox_tag_other
}

/** 接收时间简式(MM-dd HH:mm;垃圾箱低频浏览面,不做日历聚合)。 */
internal fun formatReceived(timestampMillis: Long): String =
    SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(timestampMillis))

// testTag 面(冒烟测试的语义节点锚;R6 惯例——非文本断言走 tag)。
internal const val SPAMBOX_EMPTY_TAG = "spambox_empty"
internal const val SPAMBOX_LIST_TAG = "spambox_list"
internal const val SPAMBOX_ROW_TAG = "spambox_row"
/** T5(u15):主标签徽标测试锚(断言文本走资源值,Robolectric 默认 en)。 */
internal const val SPAMBOX_TAG_TAG = "spambox_row_tag"
internal const val SPAMBOX_NOT_SPAM_TAG = "spambox_row_not_spam"
internal const val SPAMBOX_DELETE_TAG = "spambox_row_delete"
internal const val BACK_CONTENT_DESCRIPTION = "spambox_back"
internal const val SPAMBOX_CONFIRM_TAG = "spambox_confirm"

private val SPAMBOX_ROW_PADDING = 12.dp
private val SPAMBOX_ROW_SPACING = 4.dp
private const val SPAMBOX_SNIPPET_MAX_LINES = 2
