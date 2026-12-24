package dev.bipinnatus.messaging.arch.ui

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.bipinnatus.messaging.arch.AppController
import dev.bipinnatus.messaging.arch.AppGraph
import dev.bipinnatus.messaging.arch.TransportMode
import dev.bipinnatus.messaging.arch.UiState
import dev.bipinnatus.messaging.arch.model.LockState
import dev.bipinnatus.messaging.arch.model.MessageProtocol
import dev.bipinnatus.messaging.arch.model.NetworkState
import dev.bipinnatus.messaging.arch.model.RadioState
import dev.bipinnatus.messaging.arch.model.SmsRole
import dev.bipinnatus.messaging.arch.model.UserRole
import dev.bipinnatus.messaging.arch.platform.AppPermissions

private data class DemoContact(val label: String, val address: String)
private data class SimChoice(val label: String, val subId: Int, val simId: String)

private val demoContacts = listOf(
    DemoContact("妈妈", "+8613800138000"),
    DemoContact("同事", "+8613900139000"),
    DemoContact("银行", "95588"),
    DemoContact("10086", "10086"),
    DemoContact("快递员", "+8618600139001"),
)
private val simChoices = listOf(
    SimChoice("SIM A", 0, "sim-A"),
    SimChoice("SIM B（换卡）", 0, "sim-B"),
    SimChoice("SIM C（副卡）", 1, "sim-C"),
)
private val delayChoices = listOf(0, 5, 15, 30)

@Composable
fun LabTab(ui: UiState, controller: AppController) {
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { controller.refreshPermissions() }

    var recipient by remember { mutableStateOf(demoContacts.first().address) }
    var body by remember { mutableStateOf("") }
    var delayText by remember { mutableStateOf("0") }
    var selectedSim by remember { mutableStateOf(simChoices.first()) }
    var protocol by remember { mutableStateOf(MessageProtocol.SMS) }

    var incomingSender by remember { mutableStateOf("+10086") }
    var incomingBody by remember { mutableStateOf("您的验证码是 8848，5分钟内有效") }
    var incomingDelayText by remember { mutableStateOf("0") }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        ui.lastAction?.let { action ->
            Card(Modifier.fillMaxWidth()) {
                Text("最近操作：$action", Modifier.padding(8.dp), style = MaterialTheme.typography.labelMedium)
            }
        }
        Text(
            "这里提供正常短信应用式的入口：选联系人/号码发送（可延时）、模拟短信/彩信/Class 0 收件，以及平台状态开关。",
            style = MaterialTheme.typography.bodySmall,
        )
        NotificationPermissionBanner(ui, controller, permissionLauncher)
        if (ui.classZeroVisible != null) {
            Text(
                "Class 0 闪信正在显示（队列还有 ${ui.classZeroQueued} 条）；关闭弹层后可继续操作。",
                style = MaterialTheme.typography.labelSmall,
            )
        }

        // ---- composer ----
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("新建消息（联系人/号码 → 发送）", style = MaterialTheme.typography.titleSmall)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    demoContacts.forEach { contact ->
                        TextButtonSmall(contact.label) { recipient = contact.address }
                    }
                }
                OutlinedTextField(
                    value = recipient,
                    onValueChange = { recipient = it },
                    label = { Text("收件人（联系人或号码）") },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                )
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    simChoices.forEach { sim ->
                        ToggleButton(sim.label, selectedSim == sim) { selectedSim = sim }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    ToggleButton("短信 SMS", protocol == MessageProtocol.SMS) { protocol = MessageProtocol.SMS }
                    ToggleButton("彩信 MMS", protocol == MessageProtocol.MMS) { protocol = MessageProtocol.MMS }
                }
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    delayChoices.forEach { seconds ->
                        ToggleButton(if (seconds == 0) "立即发送" else "延时 ${seconds}s", delayText == seconds.toString()) {
                            delayText = seconds.toString()
                        }
                    }
                }
                OutlinedTextField(
                    value = delayText,
                    onValueChange = { delayText = it.filter { ch -> ch.isDigit() } },
                    label = { Text("延时发送（秒，0=立即）") },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                )
                OutlinedTextField(
                    value = body,
                    onValueChange = { body = it },
                    label = { Text("短信/彩信内容") },
                    modifier = Modifier.fillMaxWidth(),
                )
                Button(onClick = {
                    val delay = delayText.toIntOrNull() ?: 0
                    controller.sendFromComposer(
                        recipient = recipient,
                        body = body,
                        subId = selectedSim.subId,
                        simId = selectedSim.simId,
                        protocol = protocol,
                        delaySeconds = delay,
                    )
                    if (delay == 0) body = ""
                }) { Text("发送") }
            }
        }

        // ---- incoming simulation ----
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("模拟收件（外部世界 → 应用）", style = MaterialTheme.typography.titleSmall)
                OutlinedTextField(
                    value = incomingSender,
                    onValueChange = { incomingSender = it },
                    label = { Text("发件人号码") },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                )
                OutlinedTextField(
                    value = incomingBody,
                    onValueChange = { incomingBody = it },
                    label = { Text("短信/彩信/闪信内容") },
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    delayChoices.forEach { seconds ->
                        ToggleButton(if (seconds == 0) "立即" else "延时 ${seconds}s", incomingDelayText == seconds.toString()) {
                            incomingDelayText = seconds.toString()
                        }
                    }
                }
                OutlinedTextField(
                    value = incomingDelayText,
                    onValueChange = { incomingDelayText = it.filter { ch -> ch.isDigit() } },
                    label = { Text("收件延时（秒）") },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                )
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Button(onClick = {
                        controller.simulateIncomingSms(
                            incomingSender,
                            incomingBody,
                            incomingDelayText.toIntOrNull() ?: 0,
                        )
                    }) { Text("收到短信") }
                    Button(onClick = {
                        controller.simulateIncomingMms(
                            incomingSender,
                            incomingBody,
                            autoDownload = true,
                            expired = false,
                            delaySeconds = incomingDelayText.toIntOrNull() ?: 0,
                        )
                    }) { Text("收到彩信（自动下载）") }
                    Button(onClick = {
                        controller.simulateIncomingMms(
                            incomingSender,
                            incomingBody,
                            autoDownload = false,
                            expired = false,
                            delaySeconds = incomingDelayText.toIntOrNull() ?: 0,
                        )
                    }) { Text("收到彩信（手动下载）") }
                    Button(onClick = {
                        controller.simulateIncomingMms(
                            incomingSender,
                            incomingBody,
                            autoDownload = true,
                            expired = true,
                            delaySeconds = incomingDelayText.toIntOrNull() ?: 0,
                        )
                    }) { Text("收到过期彩信") }
                    Button(onClick = {
                        controller.simulateClassZero(
                            incomingSender,
                            incomingBody,
                            incomingDelayText.toIntOrNull() ?: 0,
                        )
                    }) { Text("收到 Class 0 闪信") }
                }
                Text("彩信下载器模式：${ui.mmsTransportMode.label}", style = MaterialTheme.typography.labelSmall)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    dev.bipinnatus.messaging.arch.MmsTransportMode.entries.forEach { mode ->
                        ToggleButton(mode.label, ui.mmsTransportMode == mode) {
                            controller.setMmsTransportMode(mode)
                        }
                    }
                }
            }
        }

        // ---- platform snapshot controls ----
        val snap = ui.snapshot
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("平台状态模拟（快照，不改真实系统）", style = MaterialTheme.typography.titleSmall)
                Text(
                    "用户=${snap.userRole} 角色=${snap.smsRole} 解锁状态=${snap.lockState} " +
                        "SIM=${snap.activeSims.joinToString { "${it.subId}:${it.simId}" }.ifEmpty { "无" }} " +
                        "radio=${snap.radioState} net=${snap.networkState} " +
                        "发送权限=${snap.permissions.smsSend} 接收权限=${snap.permissions.smsReceive}",
                    style = MaterialTheme.typography.labelSmall,
                )
                Text(
                    "注意：「用户锁定」模拟首次解锁前（Direct Boot），不是普通熄屏锁屏；" +
                        "普通锁屏脱敏由系统锁屏显示 + publicVersion 处理。",
                    style = MaterialTheme.typography.labelSmall,
                )
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    ToggleButton("无 SIM", snap.activeSims.isEmpty()) { controller.setSim(null) }
                    ToggleButton("SIM A", snap.activeSims == listOf(AppGraph.SIM_A)) { controller.setSim(AppGraph.SIM_A) }
                    ToggleButton("换卡 SIM B", snap.activeSims == listOf(AppGraph.SIM_B)) { controller.setSim(AppGraph.SIM_B) }
                    ToggleButton("副卡 SIM C", snap.activeSims == listOf(AppGraph.SIM_C)) { controller.setSim(AppGraph.SIM_C) }
                }
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    ToggleButton("默认短信应用", snap.smsRole == SmsRole.DEFAULT_APP) { controller.setDefaultSmsRole(SmsRole.DEFAULT_APP) }
                    ToggleButton("非默认应用", snap.smsRole == SmsRole.NOT_DEFAULT) { controller.setDefaultSmsRole(SmsRole.NOT_DEFAULT) }
                    ToggleButton("主用户", snap.userRole == UserRole.PRIMARY) { controller.setUserRole(UserRole.PRIMARY) }
                    ToggleButton("副用户", snap.userRole == UserRole.SECONDARY) { controller.setUserRole(UserRole.SECONDARY) }
                }
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    ToggleButton("已解锁（首次解锁后）", snap.lockState == LockState.UNLOCKED) { controller.setLockState(LockState.UNLOCKED) }
                    ToggleButton("用户锁定（首次解锁前/Direct Boot）", snap.lockState == LockState.LOCKED) { controller.setLockState(LockState.LOCKED) }
                }
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    ToggleButton("radio 开（正常信号）", snap.radioState == RadioState.ON) { controller.setRadio(RadioState.ON) }
                    ToggleButton("飞行模式（radio 关）", snap.radioState == RadioState.OFF) { controller.setRadio(RadioState.OFF) }
                    ToggleButton("网络连接", snap.networkState == NetworkState.CONNECTED) { controller.setNetwork(NetworkState.CONNECTED) }
                    ToggleButton("网络断开", snap.networkState == NetworkState.DISCONNECTED) { controller.setNetwork(NetworkState.DISCONNECTED) }
                }
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    ToggleButton("允许发送权限", snap.permissions.smsSend) { controller.setSmsSendPermission(true) }
                    ToggleButton("撤销发送权限", !snap.permissions.smsSend) { controller.setSmsSendPermission(false) }
                    ToggleButton("允许接收权限", snap.permissions.smsReceive) { controller.setSmsReceivePermission(true) }
                    ToggleButton("撤销接收权限", !snap.permissions.smsReceive) { controller.setSmsReceivePermission(false) }
                }
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    ToggleButton("状态回写成功", !ui.gatewayFail) { controller.setGatewayFail(false) }
                    ToggleButton("状态回写失败", ui.gatewayFail) { controller.setGatewayFail(true) }
                }
                Text("短信传输模式：${StatusText.transport(ui.transportMode)}", style = MaterialTheme.typography.labelSmall)
                Text(
                    "传输模式选择后保持到手动切换（不会再自动重置）；飞行模式请用上面的「飞行模式（radio 关）」。",
                    style = MaterialTheme.typography.labelSmall,
                )
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TransportMode.entries.forEach { mode ->
                        ToggleButton(StatusText.transport(mode), ui.transportMode == mode) {
                            controller.setTransportMode(mode)
                        }
                    }
                }
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    ActionButton("对账") { controller.reconcileAll() }
                    ActionButton("快进 15 秒") { controller.advanceClock(15_000L) }
                    ActionButton("快进 5 分钟") { controller.advanceClock(5 * 60 * 1000L) }
                    ActionButton("模拟进程被杀") { controller.simulateProcessKill() }
                    ActionButton("模拟重启") { controller.simulateReboot() }
                }
                Text(
                    "活动通知 ${ui.activeNotifications.size} 条 / 通知事件 ${ui.notificationEvents.size} 条（详细见高级页「通知诊断」）",
                    style = MaterialTheme.typography.labelSmall,
                )
            }
        }
    }
}

@Composable
private fun NotificationPermissionBanner(
    ui: UiState,
    controller: AppController,
    launcher: androidx.activity.result.ActivityResultLauncher<String>,
) {
    if (AppPermissions.requiresNotificationRuntimePermission() && !ui.notificationPermissionGranted) {
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(10.dp)) {
                Text("通知权限未授予：通知/快捷回复无法验证。", style = MaterialTheme.typography.labelMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Button(onClick = { launcher.launch(Manifest.permission.POST_NOTIFICATIONS) }) { Text("授权通知") }
                    OutlinedButton(onClick = { controller.openNotificationSettings() }) { Text("通知设置") }
                }
            }
        }
    } else if (!ui.notificationsAvailable) {
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(10.dp)) {
                Text("通知已授权但被系统/渠道禁用：${ui.notificationChannelReport}", style = MaterialTheme.typography.labelSmall)
                OutlinedButton(onClick = { controller.openNotificationSettings() }) { Text("通知设置") }
            }
        }
    }
}

@Composable
private fun ToggleButton(label: String, selected: Boolean, onClick: () -> Unit) {
    if (selected) {
        Button(onClick = onClick) { Text("✓ $label", style = MaterialTheme.typography.labelSmall) }
    } else {
        OutlinedButton(onClick = onClick) { Text(label, style = MaterialTheme.typography.labelSmall) }
    }
}

@Composable
private fun TextButtonSmall(label: String, onClick: () -> Unit) {
    OutlinedButton(onClick = onClick) { Text(label, style = MaterialTheme.typography.labelSmall) }
}

@Composable
private fun ActionButton(label: String, onClick: () -> Unit) {
    Button(onClick = onClick) { Text(label, style = MaterialTheme.typography.labelSmall) }
}
