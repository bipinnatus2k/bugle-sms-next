package dev.bipinnatus.messaging.core.rcs.contract

import android.os.IBinder

/**
 * Positional AIDL layout discovery and compatibility for the two-APK RCS seam.
 *
 * AIDL assigns transaction ordinals from the declaration order, so appending is safe and
 * inserting/removing/reordering silently breaks the wire. Both APKs therefore exchange
 * their method-name sequences during the bind handshake and compare them as **prefixes**:
 * if one side's sequence is a prefix of the other's, the older side simply lacks the
 * appended methods and the negotiated capability set is the shorter sequence. Anything
 * else (insert, delete, reorder) fails closed.
 *
 * The frozen sequences in this file are the CI anchor: they live in the production source
 * set so a developer cannot "fix" the test by editing the same list the test reads. Append
 * to [PROVIDER_LAYOUT]/[CALLBACK_LAYOUT], bump [RcsContract.VERSION], and the test red is the
 * intended prompt.
 */
object RcsContractLayout {

    private const val TRANSACTION_PREFIX = "TRANSACTION_"
    private const val PROVIDER_KEY = "provider"
    private const val CALLBACK_KEY = "callback"
    private const val SECTION_SEPARATOR = ';'
    private const val FIELD_SEPARATOR = '='
    private const val METHOD_SEPARATOR = ','

    /**
     * Frozen append-only [IRcsProvider] layout at [RcsContract.VERSION] 2 (v2 appended the
     * two provisioning methods; the v1 prefix ends at `ackInboundMessages`). Note: `canServeSub`
     * gained a `token` parameter pre-release without changing this name sequence (ADR-0007 §1).
     */
    val PROVIDER_LAYOUT: List<String> = listOf(
        "getContractVersion",
        "getContractLayout",
        "getProviderCaps",
        "attach",
        "detach",
        "startForSub",
        "stopForSub",
        "canServeSub",
        "sendText",
        "ackInboundMessages",
        "submitOtp",
        "submitTosConsent",
    )

    /**
     * Frozen append-only [IRcsProviderCallback] layout at [RcsContract.VERSION] 2 (v2
     * appended `onTosRequired`).
     */
    val CALLBACK_LAYOUT: List<String> = listOf(
        "onRegistrationStateChanged",
        "onProvisioningStateChanged",
        "onIncomingMessage",
        "onMessageStatus",
        "onOtpRequired",
        "onTosRequired",
    )

    /** The method-name sequences of one side of the seam. */
    data class Layout(
        val providerMethods: List<String>,
        val callbackMethods: List<String>,
    )

    /**
     * The intersection both sides can use. [providerMethods]/[callbackMethods] are the
     * shorter (older) sequence; a caller can ask whether an appended method exists.
     */
    data class Negotiation(
        val providerMethods: List<String>,
        val callbackMethods: List<String>,
    ) {
        fun supportsProviderMethod(name: String): Boolean = name in providerMethods

        fun supportsCallbackMethod(name: String): Boolean = name in callbackMethods

        /** v2 provisioning surface: both submissions and the ToS callback are present. */
        fun supportsProvisioning(): Boolean =
            supportsProviderMethod("submitOtp") &&
                supportsProviderMethod("submitTosConsent") &&
                supportsCallbackMethod("onTosRequired")
    }

    /** Reads the local layout from the generated Stubs (the wire truth, not the source). */
    fun localLayout(): Layout = Layout(
        providerMethods = methodNames(IRcsProvider.Stub::class.java),
        callbackMethods = methodNames(IRcsProviderCallback.Stub::class.java),
    )

    /**
     * Resolves the positional layout from the generated `TRANSACTION_*` fields, sorted by
     * ordinal. Returns an empty list when the ordinals do not form a complete block
     * (a renamed/stripped Stub), which makes every negotiation fail closed.
     */
    fun methodNames(stubClass: Class<*>): List<String> {
        val first = IBinder.FIRST_CALL_TRANSACTION
        val byOrdinal = stubClass.declaredFields
            .filter { it.name.startsWith(TRANSACTION_PREFIX) }
            .mapNotNull { field ->
                val value = runCatching { field.getInt(null) }.getOrNull() ?: return@mapNotNull null
                value to field.name.removePrefix(TRANSACTION_PREFIX)
            }
            .toMap()

        val ordinals = first until first + byOrdinal.size
        val complete = byOrdinal.keys.minOrNull() == first && ordinals.all { it in byOrdinal }
        return if (complete) ordinals.map { byOrdinal.getValue(it) } else emptyList()
    }

    /** Wire encoding of a layout, returned by `IRcsProvider.getContractLayout()`. */
    fun encode(layout: Layout): String = buildString {
        append(PROVIDER_KEY).append(FIELD_SEPARATOR)
        append(layout.providerMethods.joinToString(METHOD_SEPARATOR.toString()))
        append(SECTION_SEPARATOR)
        append(CALLBACK_KEY).append(FIELD_SEPARATOR)
        append(layout.callbackMethods.joinToString(METHOD_SEPARATOR.toString()))
    }

    /** Parses [encode]'s output; null when malformed, missing a section or listing no methods. */
    fun decode(raw: String?): Layout? {
        val sections = raw
            ?.split(SECTION_SEPARATOR)
            ?.mapNotNull { section ->
                val index = section.indexOf(FIELD_SEPARATOR)
                if (index <= 0) return@mapNotNull null
                section.take(index) to section.substring(index + 1)
            }
            ?.toMap()
            .orEmpty()
        return layoutOf(sections)
    }

    /**
     * Prefix-compatible negotiation (user ruling 2026-12-09). Returns null when either
     * interface shows an insert/delete/reorder or when a side reported no methods at all.
     */
    fun negotiate(remote: Layout?, local: Layout = localLayout()): Negotiation? {
        if (remote == null) return null
        return negotiatedLayout(remote, local)
    }

    /** Capability version is the lower of the two sides' [RcsContract.VERSION]s. */
    fun negotiatedVersion(remoteVersion: Int, localVersion: Int = RcsContract.VERSION): Int =
        minOf(remoteVersion, localVersion).coerceAtLeast(0)

    private fun layoutOf(sections: Map<String, String>): Layout? {
        val provider = sections[PROVIDER_KEY]?.toMethodList()
        val callback = sections[CALLBACK_KEY]?.toMethodList()
        return if (sections.size == 2 && provider != null && callback != null) {
            Layout(providerMethods = provider, callbackMethods = callback)
        } else {
            null
        }
    }

    private fun negotiatedLayout(remote: Layout, local: Layout): Negotiation? {
        val provider = negotiatedSequence(remote.providerMethods, local.providerMethods)
        val callback = negotiatedSequence(remote.callbackMethods, local.callbackMethods)
        return if (provider != null && callback != null) {
            Negotiation(providerMethods = provider, callbackMethods = callback)
        } else {
            null
        }
    }

    private fun String.toMethodList(): List<String>? {
        if (isEmpty()) return null
        val names = split(METHOD_SEPARATOR)
        return names.takeIf { it.isNotEmpty() && it.none(String::isBlank) }
    }

    private fun negotiatedSequence(remote: List<String>, local: List<String>): List<String>? {
        if (remote.isEmpty() || local.isEmpty()) return null
        return when {
            remote == local -> remote
            remote.size < local.size && local.take(remote.size) == remote -> remote
            local.size < remote.size && remote.take(local.size) == local -> local
            else -> null
        }
    }
}
