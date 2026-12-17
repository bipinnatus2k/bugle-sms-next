package dev.bipinnatus.messaging.arch.ui

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.bipinnatus.messaging.arch.AppController
import dev.bipinnatus.messaging.arch.AppGraph
import dev.bipinnatus.messaging.arch.TransportMode
import dev.bipinnatus.messaging.arch.UiState
import dev.bipinnatus.messaging.arch.model.LockState
import dev.bipinnatus.messaging.arch.model.SmsRole
import dev.bipinnatus.messaging.arch.model.UserRole
import dev.bipinnatus.messaging.arch.platform.AppPermissions

@Composable
fun AdvancedTab(ui: UiState, controller: AppController) {
    val snap = ui.snapshot
    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { controller.refreshPermissions() }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        Text(
            "SNAPSHOT user=${snap.userRole} sms=${snap.smsRole} lock=${snap.lockState} " +
                "sims=${snap.activeSims.joinToString { "${it.subId}:${it.simId}" }} " +
                "radio=${snap.radioState} net=${snap.networkState} boot=${snap.bootId} " +
                "smsSend=${snap.permissions.smsSend} smsReceive=${snap.permissions.smsReceive}",
            style = MaterialTheme.typography.labelSmall,
        )
        Text(
            "clock=${ui.clockNow} transport=${ui.transportMode.label} sends=${ui.sendCount} " +
                "gatewayFail=${ui.gatewayFail} spool=${ui.spoolCount} triggerDelay=${ui.triggerDelay} " +
                "triggerCount=${ui.triggerCount}",
            style = MaterialTheme.typography.labelSmall,
        )
        Section("Permissions")
        Text(
            "POST_NOTIFICATIONS granted=${ui.notificationPermissionGranted} " +
                "notificationsAvailable=${ui.notificationsAvailable} " +
                "needsRuntimePrompt=${AppPermissions.requiresNotificationRuntimePermission()}",
            style = MaterialTheme.typography.labelSmall,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            if (AppPermissions.requiresNotificationRuntimePermission() && !ui.notificationPermissionGranted) {
                ActionButton("Grant notifications") {
                    notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
            }
            ActionButton("Notification settings") { controller.openNotificationSettings() }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            ActionButton("Deny smsSend") { controller.setSmsSendPermission(false) }
            ActionButton("Allow smsSend") { controller.setSmsSendPermission(true) }
            ActionButton("Deny smsReceive") { controller.setSmsReceivePermission(false) }
            ActionButton("Allow smsReceive") { controller.setSmsReceivePermission(true) }
        }

        Section("SIM / role / platform")
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            ActionButton("No SIM") { controller.setSim(null) }
            ActionButton("SIM A") { controller.setSim(AppGraph.SIM_A) }
            ActionButton("SIM B (swapped)") { controller.setSim(AppGraph.SIM_B) }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            ActionButton("Lose default") { controller.setDefaultSmsRole(SmsRole.NOT_DEFAULT) }
            ActionButton("Regain default") { controller.setDefaultSmsRole(SmsRole.DEFAULT_APP) }
            ActionButton("Secondary") { controller.setUserRole(UserRole.SECONDARY) }
            ActionButton("Primary") { controller.setUserRole(UserRole.PRIMARY) }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            ActionButton("Lock") { controller.setLockState(LockState.LOCKED) }
            ActionButton("Unlock") { controller.setLockState(LockState.UNLOCKED) }
            ActionButton("Toggle radio") { controller.toggleRadio() }
            ActionButton("Toggle network") { controller.toggleNetwork() }
            ActionButton("Gateway fail=${!ui.gatewayFail}") { controller.setGatewayFail(!ui.gatewayFail) }
        }

        Section("Transport mode")
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            TransportMode.entries.take(3).forEach { mode ->
                ActionButton(mode.label) { controller.setTransportMode(mode) }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            TransportMode.entries.drop(3).forEach { mode ->
                ActionButton(mode.label) { controller.setTransportMode(mode) }
            }
        }

        Section("Lifecycle / time")
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            ActionButton("Reconcile") { controller.reconcileAll() }
            ActionButton("Advance 15s") { controller.advanceClock(15_000L) }
            ActionButton("Process kill") { controller.simulateProcessKill() }
            ActionButton("Reboot") { controller.simulateReboot() }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            ActionButton("Seed demo") { controller.seedDemo() }
            ActionButton("Provider sync (+2)") { controller.syncProviderDemo() }
        }

        Section("Outbox (${ui.outbox.size})")
        ui.outbox.forEach { row ->
            Text(
                "#${row.id} st=${row.status} e=${row.epoch} a=${row.attemptId} b=${row.budgetUsed} " +
                    "next=${row.nextAttemptAt} reason=${row.reason} route=${row.route} body=${row.body}",
                style = MaterialTheme.typography.labelSmall,
            )
        }

        Section("Notification ledger (${ui.ledger.size})")
        ui.ledger.forEach { row ->
            Text(
                "msg=${row.messageId} alerted=${row.alertedAt} dismissed=${row.dismissedAt} " +
                    "failureAlertedEpoch=${row.failureAlertedEpoch}",
                style = MaterialTheme.typography.labelSmall,
            )
        }

        Section("通知诊断（真实系统）")
        Text(
            "permission=${ui.notificationPermissionGranted} available=${ui.notificationsAvailable}；${ui.notificationChannelReport}",
            style = MaterialTheme.typography.labelSmall,
        )
        Text("活动通知（${ui.activeNotifications.size}）", style = MaterialTheme.typography.labelMedium)
        ui.activeNotifications.forEach { n ->
            Text(
                "[${n.tag}#${n.id}] ch=${n.channel} group=${n.group} summary=${n.summary} alert=${n.alert} " +
                    "redacted=${n.redacted} title=${n.title} lines=${n.lines.joinToString(" | ")}",
                style = MaterialTheme.typography.labelSmall,
            )
        }
        Text("最近通知事件（最新 ${ui.notificationEvents.size}，看 app 实际 post 了什么）", style = MaterialTheme.typography.labelMedium)
        ui.notificationEvents.takeLast(30).reversed().forEach { e ->
            Text(
                "${e.action} [${e.tag}#${e.id}] ch=${e.channel} group=${e.group} summary=${e.summary} " +
                    "alert=${e.alert} redacted=${e.redacted} title=${e.title} lines=${e.lines.joinToString(" | ")}" +
                    (e.note?.let { " note=$it" } ?: ""),
                style = MaterialTheme.typography.labelSmall,
            )
        }
        ActionButton("刷新通知诊断") { controller.refreshPermissions() }

        Section("Self checks")
        ActionButton("Run self checks") { controller.runSelfChecks() }
        ui.selfChecks.forEach { r ->
            Text("${if (r.passed) "PASS" else "FAIL"} ${r.name} - ${r.detail}", style = MaterialTheme.typography.labelSmall)
        }

        Section("Log (latest ${ui.log.size})")
        ui.log.takeLast(30).reversed().forEach { line ->
            Text(line, style = MaterialTheme.typography.labelSmall)
        }
    }
}

@Composable
private fun Section(title: String) {
    Text("\n== $title ==", style = MaterialTheme.typography.titleSmall)
}

@Composable
private fun ActionButton(label: String, onClick: () -> Unit) {
    Button(onClick = onClick) { Text(label, style = MaterialTheme.typography.labelSmall) }
}
