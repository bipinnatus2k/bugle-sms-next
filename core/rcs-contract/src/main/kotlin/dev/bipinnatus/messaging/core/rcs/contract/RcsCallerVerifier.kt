package dev.bipinnatus.messaging.core.rcs.contract

import android.content.pm.PackageManager
import java.security.MessageDigest

/** Seam for the Provider's `Binder.getCallingUid()` trust check (overridable in tests). */
fun interface RcsCallerCheck {
    fun verify(callingUid: Int): RcsCallerVerdict
}

/**
 * Provider-side trust check for a bind/attach caller. Three independent gates, all of which
 * must pass before a client token is issued:
 *
 * 1. the caller's package is in [allowedPackages] (closed allowlist);
 * 2. the caller holds [RcsContract.PERMISSION_BIND_RCS_PROVIDER] (signature-level);
 * 3. the caller's signing certificate equals the Provider's own (same-signature APK pair).
 *
 * The verifier takes the calling **uid** (from `Binder.getCallingUid()`) and resolves the
 * packages itself, so an app that shares a uid cannot borrow another package's identity.
 */
class RcsCallerVerifier(
    private val packageManager: PackageManager,
    private val ownPackageName: String,
    private val allowedPackages: Set<String> = RcsContract.MAIN_APP_PACKAGES,
) : RcsCallerCheck {

    override fun verify(callingUid: Int): RcsCallerVerdict {
        val resolvedPackage = runCatching { packageManager.getPackagesForUid(callingUid) }
            .getOrNull()
            ?.firstOrNull { it in allowedPackages }
            ?: return RcsCallerVerdict.Denied(RcsCallerDenial.PACKAGE_NOT_ALLOWED)

        return when {
            !holdsBindPermission(resolvedPackage) ->
                RcsCallerVerdict.Denied(RcsCallerDenial.PERMISSION_MISSING)

            !sharesSignatureWithProvider(resolvedPackage) ->
                RcsCallerVerdict.Denied(RcsCallerDenial.SIGNATURE_MISMATCH)

            else -> RcsCallerVerdict.Allowed(resolvedPackage)
        }
    }

    private fun holdsBindPermission(packageName: String): Boolean =
        packageManager.checkPermission(RcsContract.PERMISSION_BIND_RCS_PROVIDER, packageName) ==
            PackageManager.PERMISSION_GRANTED

    private fun sharesSignatureWithProvider(packageName: String): Boolean {
        val callerSignatures = signaturesOf(packageName).orEmpty()
        val ownSignatures = signaturesOf(ownPackageName).orEmpty()
        return callerSignatures.any { caller ->
            ownSignatures.any { own -> MessageDigest.isEqual(caller, own) }
        }
    }

    @Suppress("DEPRECATION")
    private fun signaturesOf(packageName: String): List<ByteArray>? = runCatching {
        packageManager.getPackageInfo(packageName, PackageManager.GET_SIGNATURES)
            .signatures
            ?.map { it.toByteArray() }
    }.getOrNull()?.takeIf { it.isNotEmpty() }
}

sealed interface RcsCallerVerdict {
    data class Allowed(val packageName: String) : RcsCallerVerdict

    data class Denied(val reason: RcsCallerDenial) : RcsCallerVerdict
}

enum class RcsCallerDenial {
    PACKAGE_NOT_ALLOWED,
    PERMISSION_MISSING,
    SIGNATURE_MISMATCH,
}
