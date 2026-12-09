package dev.bipinnatus.messaging.core.rcs.contract

import android.content.pm.PackageManager
import java.security.MessageDigest

/**
 * Certificate helpers for the same-signature APK pair (ADR-0007 §6). Used by both sides:
 * the Provider compares the caller against itself (`RcsCallerVerifier`) and the main app
 * marks discovered Providers `trusted` only when their certificate matches its own.
 *
 * Signing-certificate APIs are deprecated but still the only cross-package comparison that
 * works from minSdk 26 without the keystore round-trip; `GET_SIGNATURES` remains functional.
 */
object RcsSignatureTrust {

    /** Signing certificate bytes of [packageName], or null when unresolvable. */
    @Suppress("DEPRECATION")
    fun signaturesOf(packageManager: PackageManager, packageName: String): List<ByteArray>? =
        runCatching {
            packageManager.getPackageInfo(packageName, PackageManager.GET_SIGNATURES)
                .signatures
                ?.map { it.toByteArray() }
        }.getOrNull()?.takeIf { it.isNotEmpty() }

    /** True when the two certificate sets share at least one certificate. */
    fun sharesCertificate(first: List<ByteArray>, second: List<ByteArray>): Boolean =
        first.any { a -> second.any { b -> MessageDigest.isEqual(a, b) } }
}
