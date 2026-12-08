package dev.bipinnatus.messaging.core.rcs

import dev.bipinnatus.messaging.core.domain.RcsUnavailableReason
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * Package-event reactions for the Provider APK (u12/05):
 *
 * - **uninstall** → drop the connection immediately and mark `UNAVAILABLE` with
 *   `NOT_INSTALLED` (the reconnect loop stops on that reason);
 * - **install / upgrade / component change** → disconnect and run a fresh handshake, which
 *   re-reads the layout and contract version (a downgraded Provider becomes `DEGRADED`).
 */
class RcsProviderLifecycle(
    private val transport: ProviderTransport,
    private val availability: RcsAvailabilityStore,
    private val scope: CoroutineScope,
) {

    fun onPackageRemoved() {
        transport.disconnect()
        availability.markUnavailable(RcsUnavailableReason.NOT_INSTALLED)
    }

    fun onPackageInstalledOrReplaced() {
        scope.launch {
            transport.disconnect()
            transport.connect()
        }
    }
}
