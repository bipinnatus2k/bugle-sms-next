package dev.bipinnatus.messaging.arch.ui

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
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
import dev.bipinnatus.messaging.arch.model.MessageState
import dev.bipinnatus.messaging.arch.model.SmsRole
import dev.bipinnatus.messaging.arch.model.UserRole
import dev.bipinnatus.messaging.arch.platform.AppPermissions

@Composable
fun ValidationScreen(controller: AppController) {
    val ui by controller.state.collectAsState()
    var tab by remember { mutableStateOf(0) }
    LaunchedEffect(Unit) { controller.start() }
    MaterialTheme {
        Column(Modifier.fillMaxSize().padding(8.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TabButton("Chats", 0, tab) { tab = it }
                TabButton("Chat", 1, tab) { tab = it }
                TabButton("Diagnostics", 2, tab) { tab = it }
            }
            when (tab) {
                0 -> ChatsTab(ui, controller)
                1 -> ChatTab(ui, controller)
                else -> DiagnosticsTab(ui, controller)
            }
        }
    }
}

@Composable
private fun TabButton(label: String, index: Int, current: Int, onSelect: (Int) -> Unit) {
    Button(onClick = { onSelect(index) }, enabled = current != index) { Text(label) }
}

@Composable
private fun ChatsTab(ui: UiState, controller: AppController) {
    var incoming by remember { mutableStateOf("") }
    Column(Modifier.fillMaxSize()) {
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            OutlinedTextField(
                value = incoming,
                onValueChange = { incoming = it },
                label = { Text("Incoming body") },
                modifier = Modifier.weight(1f),
                singleLine = true,
            )
            Button(onClick = {
                controller.simulateIncoming(incoming)
                incoming = ""
            }) { Text("Add") }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Button(onClick = { controller.seedDemo() }) { Text("Seed demo") }
            Button(onClick = { controller.syncProviderDemo() }) { Text("Provider sync (+2)") }
            Button(onClick = { controller.reconcileAll() }) { Text("Reconcile") }
        }
        Text("spool=${ui.spoolCount} sendCount=${ui.sendCount} mode=${ui.transportMode.label}")
        LazyColumn(Modifier.fillMaxSize()) {
            items(ui.conversations, key = { it.id }) { conv ->
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clickable {
                            controller.selectConversation(conv.id)
                        }
                        .padding(vertical = 6.dp),
                ) {
                    Text(
                        "${if (conv.unread) "[unread] " else ""}${conv.title} (#${conv.id})",
                        style = MaterialTheme.typography.titleSmall,
                    )
                    Text(conv.snippet ?: "", style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}

@Composable
private fun ChatTab(ui: UiState, controller: AppController) {
    var draft by remember { mutableStateOf("") }
    val title = ui.conversations.firstOrNull { it.id == ui.selectedId }?.title
    Column(Modifier.fillMaxSize()) {
        Text("Conversation: ${title ?: ui.selectedId ?: "none"}  (selected=${ui.selectedId ?: "-"})")
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Button(onClick = { controller.markSelectedRead() }) { Text("Mark read") }
            Button(onClick = { controller.markSelectedSeen() }) { Text("Mark seen") }
            Button(onClick = { controller.dismissSelectedNotification() }) { Text("Dismiss notif") }
        }
        LazyColumn(Modifier.weight(1f)) {
            items(ui.messages, key = { it.id }) { msg ->
                Column(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
                    val header = if (msg.isOutgoing) {
                        "OUT #${msg.id} ${msg.state.name} epoch=${msg.epoch} attempt=${msg.attemptId} budget=${msg.budgetUsed}"
                    } else {
                        "IN #${msg.id} ${if (msg.read) "read" else "unread"} ${if (msg.seen) "seen" else "unseen"}"
                    }
                    Text(header, style = MaterialTheme.typography.labelSmall)
                    Text(msg.text ?: "(no text)")
                    msg.failureReason?.let { Text("reason=${it.name}", style = MaterialTheme.typography.labelSmall) }
                    if (msg.state == MessageState.OUTGOING_FAILED) {
                        Button(onClick = { controller.resendMessage(msg.id) }) { Text("Resend #${msg.id}") }
                    }
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            OutlinedTextField(
                value = draft,
                onValueChange = { draft = it },
                label = { Text("Message") },
                modifier = Modifier.weight(1f),
                singleLine = true,
            )
            Button(onClick = {
                controller.sendMessage(draft)
                draft = ""
            }) { Text("Send") }
        }
    }
}

@Composable
private fun DiagnosticsTab(ui: UiState, controller: AppController) {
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
