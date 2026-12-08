package dev.bipinnatus.messaging.feature.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.window.PopupProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.bipinnatus.messaging.core.designsystem.MessagingSpacing
import dev.bipinnatus.messaging.core.domain.MmsTransportPreference
import dev.bipinnatus.messaging.core.domain.RcsProvisioningState
import dev.bipinnatus.messaging.core.domain.RcsRegistrationState

/**
 * 设置三屏(S1/U5):hub(多卡列表)/ 通用 / 每卡。宿主是 legacy Activity(ADR-0004:
 * 设置页保持 Activity 入口),本模块只渲染内容 + 经回调出参;所有字符串为本模块自有资源
 * (S7 删 :legacy 时与旧 res 脱钩)。
 */

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SettingsScaffold(
    title: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    overflowContent: (@Composable () -> Unit)? = null,
    content: @Composable (Modifier) -> Unit,
) {
    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = { Text(title) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.settings_action_back),
                        )
                    }
                },
                actions = {
                    if (overflowContent != null) overflowContent()
                },
            )
        },
    ) { padding ->
        content(Modifier.padding(padding).fillMaxSize())
    }
}

/** 单行设置(标题 + 可选摘要;[onClick] 为空 = 纯展示)。 */
@Composable
internal fun SettingsRow(
    title: String,
    modifier: Modifier = Modifier,
    summary: String? = null,
    leadingContent: @Composable (() -> Unit)? = null,
    trailingContent: @Composable (() -> Unit)? = null,
    enabled: Boolean = true,
    onClick: (() -> Unit)? = null,
) {
    val clickableModifier = if (onClick != null && enabled) {
        Modifier.clickable(onClick = onClick)
    } else {
        Modifier
    }
    ListItem(
        modifier = modifier.then(clickableModifier),
        headlineContent = {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                color = if (enabled) MaterialTheme.colorScheme.onSurface
                else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f),
            )
        },
        supportingContent = {
                Text(
                    text = if (!summary.isNullOrEmpty()) summary else "",
                    style = MaterialTheme.typography.bodySmall,
                    color = if (enabled) MaterialTheme.colorScheme.onSurfaceVariant
                    else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.38f),
                )
        },
        leadingContent = leadingContent,
        trailingContent = trailingContent,
    )
}

/** 开关行(乐观更新由 VM 负责;disabled 态整行置灰,旧 Preference disabled 语义)。 */
@Composable
internal fun SwitchRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    summary: String? = null,
    enabled: Boolean = true,
) {
    SettingsRow(
        title = title,
        modifier = modifier,
        summary = summary,
        trailingContent = {
            Switch(checked = checked, onCheckedChange = onCheckedChange, enabled = enabled)
        },
        enabled = enabled,
        onClick = if (enabled) ({ onCheckedChange(!checked) }) else null,
    )

}

/** 分节标题(旧 PreferenceCategory)。 */
@Composable
internal fun SectionHeader(title: String) {
    Text(
        text = title,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(
            start = MessagingSpacing.l,
            top = MessagingSpacing.l,
            bottom = MessagingSpacing.xs,
        ),
    )
}

/** 单选行(传输模式三选一)。 */
@Composable
private fun RadioRow(
    title: String,
    selected: Boolean,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth()
            .then(if (enabled) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = MessagingSpacing.s, vertical = MessagingSpacing.xxs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = onClick, enabled = enabled)
        Text(
            text = title,
            style = MaterialTheme.typography.bodyLarge,
            color = if (enabled) MaterialTheme.colorScheme.onSurface
            else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f),
        )
    }
}

/** 设置 hub(多卡时由 SettingsActivity 承载;常规行 + 订阅行,旧 SettingsFragment 列表)。 */
@Composable
fun SettingsHubScreen(
    viewModel: SettingsHubViewModel,
    onGeneralClick: () -> Unit,
    onSubscriptionClick: (subId: Int, title: String) -> Unit,
    onBack: () -> Unit,
    /** u12/06: opens the Provider's own diagnostics screen (host-side intent). */
    onRcsClick: () -> Unit = {},
) {
    val rows by viewModel.rows.collectAsStateWithLifecycle()
    SettingsScaffold(
        title = stringResource(R.string.settings_title),
        onBack = onBack,
    ) { modifier ->
        LazyColumn(modifier = modifier) {
            items(rows) { row ->
                when (row) {
                    SettingsHubRow.General -> SettingsRow(
                        title = stringResource(R.string.hub_general_row),
                        onClick = onGeneralClick,
                    )

                    is SettingsHubRow.Rcs -> SettingsRow(
                        title = row.title ?: stringResource(R.string.rcs_provider_row),
                        summary = if (row.degraded) {
                            stringResource(R.string.rcs_degraded_summary, row.detail ?: "")
                        } else {
                            stringResource(R.string.rcs_connected_summary, row.contractVersion)
                        },
                        onClick = onRcsClick,
                    )

                    is SettingsHubRow.Subscription -> SettingsRow(
                        title = row.title,
                        summary = row.detail,
                        onClick = { onSubscriptionClick(row.subId, row.title) },
                    )
                }
            }
        }
    }
}

/**
 * 通用设置(旧 preferences_application)。[showAdvanced] = 旧 topLevel 语义:
 * 仅单卡直入本屏时显示"高级"行(多卡时订阅行已在 hub)。
 */
@Composable
fun GeneralSettingsScreen(
    viewModel: GeneralSettingsViewModel,
    title: String,
    showAdvanced: Boolean,
    onMakeDefaultSmsApp: () -> Unit,
    onOpenSystemNotifications: () -> Unit,
    onOpenAdvanced: () -> Unit,
    onOpenLicense: () -> Unit,
    onBack: () -> Unit,
    /** u10:拦截规则屏入口(自定义验证码/垃圾规则 + 发件人白黑)。 */
    onOpenInterceptRules: () -> Unit = {},
    showDebugTools: Boolean = false,
    onOpenDebugTools: () -> Unit = {},
) {
    androidx.lifecycle.compose.LifecycleEventEffect(
        androidx.lifecycle.Lifecycle.Event.ON_RESUME,
    ) { viewModel.refresh() }
    val state by viewModel.state.collectAsStateWithLifecycle()

    SettingsScaffold(
        title = title,
        onBack = onBack,
        overflowContent = {
            var menuOpen by remember { mutableStateOf(false) }
            IconButton(onClick = { menuOpen = true }) {
                Icon(
                    Icons.Default.MoreVert,
                    contentDescription = stringResource(R.string.settings_action_more_options),
                )
            }
            DropdownMenu(
                expanded = menuOpen,
                onDismissRequest = { menuOpen = false },
            ) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.license_action)) },
                    onClick = { menuOpen = false; onOpenLicense() },
                )
                if (showDebugTools) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.debug_tools_action)) },
                        onClick = { menuOpen = false; onOpenDebugTools() },
                    )
                }
            }
        },
    ) { modifier ->
        LazyColumn(modifier = modifier) {
            item {
                SettingsRow(
                    title = stringResource(R.string.default_sms_app_row),
                    summary = state.defaultSmsAppLabel,
                    enabled = !state.isDefaultSmsApp,
                    onClick = if (state.isDefaultSmsApp) null else onMakeDefaultSmsApp,
                )
            }
            item {
                SwitchRow(
                    title = stringResource(R.string.send_sound_row),
                    checked = state.sendSound,
                    onCheckedChange = viewModel::setSendSound,
                )
            }
            item {
                SettingsRow(
                    title = stringResource(R.string.notifications_row),
                    onClick = onOpenSystemNotifications,
                )
            }
            item {
                SwitchRow(
                    title = stringResource(R.string.swipe_delete_row),
                    summary = stringResource(R.string.swipe_delete_summary),
                    checked = state.swipeToDelete,
                    onCheckedChange = viewModel::setSwipeToDelete,
                )
            }
            item { SectionHeader(stringResource(R.string.transport_section)) }
            item {
                RadioRow(
                    title = stringResource(R.string.transport_auto),
                    selected = state.transportMode == MmsTransportPreference.AUTO,
                    onClick = { viewModel.setTransportMode(MmsTransportPreference.AUTO) },
                )
            }
            item {
                RadioRow(
                    title = stringResource(R.string.transport_platform),
                    selected = state.transportMode == MmsTransportPreference.PLATFORM,
                    onClick = { viewModel.setTransportMode(MmsTransportPreference.PLATFORM) },
                )
            }
            item {
                RadioRow(
                    title = stringResource(R.string.transport_http),
                    selected = state.transportMode == MmsTransportPreference.HTTP,
                    onClick = { viewModel.setTransportMode(MmsTransportPreference.HTTP) },
                )
            }
            if (showAdvanced) {
                item {
                    SettingsRow(
                        title = stringResource(R.string.advanced_row_activity_title),
                        onClick = onOpenAdvanced,
                    )
                }
            }
            // u10:拦截规则入口(全局;自定义验证码/垃圾规则 + 发件人白黑)。
            item {
                SettingsRow(
                    title = stringResource(R.string.intercept_rules_row),
                    onClick = onOpenInterceptRules,
                )
            }
        }
    }
}

/** 每卡设置(旧 preferences_per_subscription;运营商门/默认应用禁用在 VM 状态里)。 */
@Composable
fun PerSubscriptionSettingsScreen(
    viewModel: PerSubscriptionSettingsViewModel,
    title: String,
    onBack: () -> Unit,
) {
    androidx.lifecycle.compose.LifecycleEventEffect(
        androidx.lifecycle.Lifecycle.Event.ON_RESUME,
    ) { viewModel.refresh() }
    val state by viewModel.state.collectAsStateWithLifecycle()
    var groupMmsDialog by remember { mutableStateOf(false) }
    var phoneDialog by remember { mutableStateOf(false) }

    SettingsScaffold(
        title = title,
        onBack = onBack,
    ) { modifier ->
        LazyColumn(modifier = modifier) {
            // u12/06:RCS 小节(Provider 可用/降级时出现;开关按订阅持久化)。
            rcsSection(state, onToggle = viewModel::setRcsEnabled)
            item { SectionHeader(stringResource(R.string.mms_category)) }
            if (state.groupMmsAllowed) {
                item {
                    SettingsRow(
                        title = stringResource(R.string.group_mms_row),
                        summary = stringResource(
                            if (state.groupMmsEnabled) R.string.group_mms_on_summary
                            else R.string.group_mms_off_summary,
                        ),
                        enabled = state.editable,
                        onClick = if (state.editable) ({ groupMmsDialog = true }) else null,
                    )
                }
            }
            item {
                SettingsRow(
                    title = stringResource(R.string.phone_number_row),
                    summary = state.displayPhoneNumber.ifEmpty {
                        stringResource(R.string.phone_number_unknown)
                    },
                    enabled = state.editable,
                    onClick = if (state.editable) ({ phoneDialog = true }) else null,
                )
            }
            item {
                SwitchRow(
                    title = stringResource(R.string.auto_retrieve_row),
                    summary = stringResource(R.string.auto_retrieve_summary),
                    checked = state.autoRetrieveMms,
                    enabled = state.editable,
                    onCheckedChange = viewModel::setAutoRetrieveMms,
                )
            }
            item {
                SwitchRow(
                    title = stringResource(R.string.roaming_row),
                    summary = stringResource(R.string.roaming_summary),
                    checked = state.autoRetrieveMmsWhenRoaming,
                    enabled = state.editable && state.autoRetrieveMms,
                    onCheckedChange = viewModel::setAutoRetrieveMmsWhenRoaming,
                )
            }
            if (state.deliveryReportsAllowed) {
                item { SectionHeader(stringResource(R.string.advanced_category)) }
                item {
                    SwitchRow(
                        title = stringResource(R.string.delivery_reports_row),
                        summary = stringResource(R.string.delivery_reports_summary),
                        checked = state.deliveryReports,
                        enabled = state.editable,
                        onCheckedChange = viewModel::setDeliveryReports,
                    )
                }
            }
            // u9:垃圾拦截开关(独立小节,与 MMS/送达报告并列;高级区不再受
            // deliveryReportsAllowed 门——垃圾拦截非运营商能力)。
            item { SectionHeader(stringResource(R.string.spam_filter_category)) }
            item {
                SwitchRow(
                    title = stringResource(R.string.spam_filter_row),
                    summary = stringResource(R.string.spam_filter_summary),
                    checked = state.spamFilterEnabled,
                    enabled = state.editable,
                    onCheckedChange = viewModel::setSpamFilter,
                )
            }
        }
    }

    if (groupMmsDialog) {
        AlertDialog(
            onDismissRequest = { groupMmsDialog = false },
            title = { Text(stringResource(R.string.group_mms_row)) },
            text = {
                Column {
                    RadioRow(
                        title = stringResource(R.string.group_mms_on_summary),
                        selected = state.groupMmsEnabled,
                        onClick = {
                            viewModel.setGroupMms(true)
                            groupMmsDialog = false
                        },
                    )
                    RadioRow(
                        title = stringResource(R.string.group_mms_off_summary),
                        selected = !state.groupMmsEnabled,
                        onClick = {
                            viewModel.setGroupMms(false)
                            groupMmsDialog = false
                        },
                    )
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = { groupMmsDialog = false }) {
                    Text(stringResource(android.R.string.cancel))
                }
            },
        )
    }

    if (phoneDialog) {
        var text by remember(state.loaded) { mutableStateOf(state.displayPhoneNumber) }
        AlertDialog(
            onDismissRequest = { phoneDialog = false },
            title = { Text(stringResource(R.string.phone_number_row)) },
            text = {
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    singleLine = true,
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.setPhoneNumber(text)
                    phoneDialog = false
                }) { Text(stringResource(android.R.string.ok)) }
            },
            dismissButton = {
                TextButton(onClick = { phoneDialog = false }) {
                    Text(stringResource(android.R.string.cancel))
                }
            },
        )
    }

    RcsProvisioningDialogs(
        state = state,
        onSubmitOtp = viewModel::submitRcsOtp,
        onDismissOtp = viewModel::dismissRcsOtp,
        onSubmitTos = viewModel::submitRcsTos,
    )
}
