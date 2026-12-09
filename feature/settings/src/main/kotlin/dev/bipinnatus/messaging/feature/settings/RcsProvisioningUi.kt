package dev.bipinnatus.messaging.feature.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import dev.bipinnatus.messaging.core.domain.RcsProvisioningState
import dev.bipinnatus.messaging.core.domain.RcsRegistrationState

// u12/06: RCS provisioning UI for the per-subscription screen — the switch section plus the
// OTP and ToS dialogs. Callbacks are hoisted (no ViewModel forwarding through composables);
// the OTP value lives only in the dialog's state and is never persisted or logged.

/** RCS section of the per-subscription list (switch + provisioning/registration summary). */
internal fun LazyListScope.rcsSection(
    state: SubscriptionSettingsUiState,
    onToggle: (Boolean) -> Unit,
) {
    if (state.rcsAvailable) {
        item { SectionHeader(stringResource(R.string.rcs_category)) }
        item {
            SwitchRow(
                title = stringResource(R.string.rcs_switch_row),
                summary = stringResource(
                    if (state.rcsEnabled) {
                        R.string.rcs_switch_on_summary
                    } else {
                        R.string.rcs_switch_off_summary
                    },
                ),
                checked = state.rcsEnabled,
                // startForSub/stopForSub are v1 methods: a v1 Provider can still be toggled;
                // only OTP/ToS degrade to "unsupported".
                enabled = true,
                onCheckedChange = onToggle,
            )
        }
        item {
            SettingsRow(
                title = rcsProvisioningLabel(state),
                summary = when {
                    !state.rcsProvisioningSupported ->
                        stringResource(R.string.rcs_provisioning_unsupported)

                    state.rcsProvisioning == RcsProvisioningState.CONFIGURED ->
                        rcsRegistrationLabel(state)

                    else -> null
                },
            )
        }
    }
}

/** Both provisioning dialogs; rendered only when the Provider asked for that input. */
@Composable
internal fun RcsProvisioningDialogs(
    state: SubscriptionSettingsUiState,
    onSubmitOtp: (String) -> Unit,
    onDismissOtp: () -> Unit,
    onSubmitTos: (Boolean) -> Unit,
) {
    if (state.rcsOtpRequired) {
        RcsOtpDialog(state.rcsOtpError, onSubmitOtp, onDismissOtp)
    }
    if (state.rcsTosId != null) {
        RcsTosDialog(onSubmitTos)
    }
}

@Composable
private fun RcsOtpDialog(
    error: String?,
    onSubmit: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var otp by remember(error) { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.rcs_otp_dialog_title)) },
        text = {
            Column {
                OutlinedTextField(
                    value = otp,
                    onValueChange = { otp = it },
                    label = { Text(stringResource(R.string.rcs_otp_field_label)) },
                    singleLine = true,
                    isError = error != null,
                )
                if (error != null) {
                    Text(
                        // Show the Provider's readable error when it supplies one.
                        text = if (error.isBlank()) {
                            stringResource(R.string.rcs_otp_invalid)
                        } else {
                            error
                        },
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { if (otp.isNotBlank()) onSubmit(otp) }) {
                Text(stringResource(R.string.rcs_otp_submit))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.rcs_otp_cancel))
            }
        },
    )
}

@Composable
private fun RcsTosDialog(onSubmit: (Boolean) -> Unit) {
    AlertDialog(
        onDismissRequest = { onSubmit(false) },
        title = { Text(stringResource(R.string.rcs_tos_dialog_title)) },
        text = { Text(stringResource(R.string.rcs_tos_dialog_body)) },
        confirmButton = {
            TextButton(onClick = { onSubmit(true) }) {
                Text(stringResource(R.string.rcs_tos_accept))
            }
        },
        dismissButton = {
            TextButton(onClick = { onSubmit(false) }) {
                Text(stringResource(R.string.rcs_tos_decline))
            }
        },
    )
}

@Composable
private fun rcsProvisioningLabel(state: SubscriptionSettingsUiState): String = stringResource(
    when (state.rcsProvisioning) {
        RcsProvisioningState.NOT_PROVISIONED -> R.string.rcs_status_unconfigured
        RcsProvisioningState.IN_PROGRESS -> R.string.rcs_status_in_progress
        RcsProvisioningState.WAITING_FOR_OTP -> R.string.rcs_status_waiting_otp
        RcsProvisioningState.CONFIGURED -> R.string.rcs_status_configured
        RcsProvisioningState.DISABLED_BY_CARRIER -> R.string.rcs_status_disabled_by_carrier
    },
)

@Composable
private fun rcsRegistrationLabel(state: SubscriptionSettingsUiState): String = stringResource(
    when (state.rcsRegistration) {
        RcsRegistrationState.UNREGISTERED -> R.string.rcs_status_unconfigured
        RcsRegistrationState.REGISTERING -> R.string.rcs_registration_registering
        RcsRegistrationState.REGISTERED -> R.string.rcs_registration_registered
        RcsRegistrationState.FAILED -> R.string.rcs_registration_failed
    },
)
