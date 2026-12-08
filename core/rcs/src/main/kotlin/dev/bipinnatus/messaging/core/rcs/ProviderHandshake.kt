package dev.bipinnatus.messaging.core.rcs

import dev.bipinnatus.messaging.core.domain.RcsUnavailableReason
import dev.bipinnatus.messaging.core.rcs.contract.IRcsProvider
import dev.bipinnatus.messaging.core.rcs.contract.IRcsProviderCallback
import dev.bipinnatus.messaging.core.rcs.contract.RcsContractLayout

/** Result of the bind handshake: an attach token, or the reason the Provider was refused. */
internal sealed interface ProviderHandshake {
    class Ready(
        val token: String,
        val negotiation: RcsContractLayout.Negotiation,
        val contractVersion: Int,
        val providerLabel: String,
    ) : ProviderHandshake

    class Rejected(
        val reason: RcsUnavailableReason,
        val detail: String?,
    ) : ProviderHandshake
}

/**
 * Exchanges layouts and attaches at the negotiated minimum version. Two independent
 * outcomes feed [ProviderHandshake.Rejected]: a non-prefix layout (insert/delete/reorder)
 * or an `attach()` that returns no token (package allowlist / signature / permission).
 */
internal fun IRcsProvider.performHandshake(
    callback: IRcsProviderCallback,
    descriptor: RcsProviderDescriptor,
): ProviderHandshake {
    val remoteLayout = runCatching { RcsContractLayout.decode(contractLayout) }.getOrNull()
    val remoteVersion = runCatching { contractVersion }.getOrDefault(0)
    val negotiation = RcsContractLayout.negotiate(remoteLayout)
    val caps = runCatching { providerCaps }.getOrNull()
    val contractVersion = RcsContractLayout.negotiatedVersion(
        remoteVersion = caps?.contractVersion ?: remoteVersion,
    )
    val token = negotiation?.let {
        runCatching { attach(callback, contractVersion) }.getOrNull()
    }
    val label = caps?.providerLabel ?: descriptor.label ?: descriptor.packageName

    return if (negotiation != null && !token.isNullOrBlank()) {
        ProviderHandshake.Ready(token, negotiation, contractVersion, label)
    } else if (negotiation == null) {
        ProviderHandshake.Rejected(RcsUnavailableReason.CONTRACT_INCOMPATIBLE, "layout mismatch")
    } else {
        ProviderHandshake.Rejected(
            RcsUnavailableReason.PROVIDER_REJECTED,
            "attach refused by ${descriptor.packageName}",
        )
    }
}
