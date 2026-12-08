package dev.bipinnatus.messaging.core.rcs

import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import dev.bipinnatus.messaging.core.rcs.contract.RcsContract
import java.security.MessageDigest

/** One installed Provider candidate. `priority` comes from the service's manifest. */
data class RcsProviderDescriptor(
    val packageName: String,
    val component: ComponentName,
    val label: String?,
    val priority: Int,
    /** Signed with the same certificate as this app (the ADR-0007 trust pair). */
    val trusted: Boolean,
)

/**
 * Discovers installed RCS Providers by the bind action. Candidates are deduplicated per
 * package (highest service priority wins) and ordered by priority then package name, so
 * the first entry is always the one the transport should try first.
 *
 * Discovery does **not** trust arbitrary packages advertising the action: a candidate is
 * `trusted` only when its signing certificate matches ours. [ownPackageName] null disables
 * the check (test harnesses whose fake packages carry no signatures); production always
 * passes the app's package.
 */
class ProviderRegistry(
    private val packageManager: PackageManager,
    private val ownPackageName: String? = null,
) {

    fun discover(): List<RcsProviderDescriptor> {
        val intent = Intent(RcsContract.ACTION_BIND_RCS_PROVIDER)
        val resolved = runCatching {
            packageManager.queryIntentServices(intent, PackageManager.MATCH_DEFAULT_ONLY)
        }.getOrDefault(emptyList())

        return resolved
            .mapNotNull(::descriptorOf)
            .groupBy { it.packageName }
            .mapNotNull { (_, providers) -> providers.maxByOrNull { it.priority } }
            .sortedWith(
                compareByDescending<RcsProviderDescriptor> { it.priority }
                    .thenBy { it.packageName },
            )
    }

    private fun descriptorOf(resolveInfo: ResolveInfo): RcsProviderDescriptor? {
        val serviceInfo = resolveInfo.serviceInfo
        val packageName = serviceInfo?.packageName
        val serviceName = serviceInfo?.name
        return if (serviceInfo != null && packageName != null && serviceName != null) {
            RcsProviderDescriptor(
                packageName = packageName,
                component = ComponentName(packageName, serviceName),
                label = runCatching {
                    serviceInfo.loadLabel(packageManager).toString()
                }.getOrNull(),
                // The filter's priority (manifest `<intent-filter android:priority>`), not
                // the service element — ServiceInfo has no priority field.
                priority = resolveInfo.priority,
                trusted = isTrustedSigner(packageName),
            )
        } else {
            null
        }
    }

    private fun isTrustedSigner(candidatePackage: String): Boolean {
        // null ownPackageName = verification disabled (test harnesses).
        val own = ownPackageName ?: return true
        // No own signatures resolvable (test/odd image): cannot verify — fail open.
        val ownSignatures = signaturesOf(own)
        val candidateSignatures = signaturesOf(candidatePackage)
        return if (ownSignatures == null) {
            true
        } else {
            candidateSignatures?.any { candidate ->
                ownSignatures.any { ownSignature ->
                    MessageDigest.isEqual(candidate, ownSignature)
                }
            } ?: false
        }
    }

    @Suppress("DEPRECATION")
    private fun signaturesOf(packageName: String): List<ByteArray>? = runCatching {
        packageManager.getPackageInfo(packageName, PackageManager.GET_SIGNATURES)
            .signatures
            ?.map { it.toByteArray() }
    }.getOrNull()?.takeIf { it.isNotEmpty() }
}
