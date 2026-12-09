package dev.bipinnatus.messaging.core.rcs

import android.content.Context
import android.content.Intent
import dev.bipinnatus.messaging.core.rcs.contract.RcsContract

/**
 * Launches the Provider's own diagnostics screen through the restricted intent (ticket 06).
 * UI-facing counterpart of [dev.bipinnatus.messaging.core.rcs.di.RcsLifecycleAccess] (which
 * is reserved for receiver/bootstrap wiring); returns false when the Provider is not
 * installed — the main app only navigates.
 */
object RcsProviderSettingsLauncher {

    fun open(context: Context): Boolean = runCatching {
        context.startActivity(
            Intent(RcsContract.ACTION_PROVIDER_SETTINGS)
                .setPackage(RcsContract.PROVIDER_PACKAGE)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
        true
    }.getOrDefault(false)
}
