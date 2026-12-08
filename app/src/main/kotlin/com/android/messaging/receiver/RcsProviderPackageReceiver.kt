package com.android.messaging.receiver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import dev.bipinnatus.messaging.core.rcs.di.RcsLifecycleAccess

/**
 * u12/05: reacts to Provider APK package events.
 *
 * - `PACKAGE_ADDED` / `PACKAGE_REPLACED` / `PACKAGE_CHANGED` → re-discover and re-handshake
 *   (an upgrade re-reads the layout and contract version);
 * - `PACKAGE_REMOVED` (not `EXTRA_REPLACING`) → immediately `UNAVAILABLE`.
 *
 * These are protected system broadcasts filtered to the Provider package via the
 * `package:` data scheme; other apps' events are ignored.
 */
class RcsProviderPackageReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val packageName = intent.data?.schemeSpecificPart ?: return
        if (!RcsLifecycleAccess.isProviderPackage(packageName)) return

        when (intent.action) {
            Intent.ACTION_PACKAGE_REMOVED -> {
                val replacing = intent.getBooleanExtra(Intent.EXTRA_REPLACING, false)
                if (!replacing) RcsLifecycleAccess.onProviderRemoved(context)
            }

            Intent.ACTION_PACKAGE_ADDED,
            Intent.ACTION_PACKAGE_REPLACED,
            Intent.ACTION_PACKAGE_CHANGED,
            -> RcsLifecycleAccess.onProviderChanged(context)

            else -> Unit
        }
    }
}
