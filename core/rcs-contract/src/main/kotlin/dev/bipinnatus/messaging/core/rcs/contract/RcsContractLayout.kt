package dev.bipinnatus.messaging.core.rcs.contract

import android.os.IBinder
import java.security.MessageDigest

/**
 * Derives the positional AIDL transaction layout from the generated Stub fields.
 *
 * The digest is exchanged during bind so two independently built APKs fail closed when an AIDL
 * method was inserted, removed or reordered. New methods must be appended.
 */
object RcsContractLayout {

    private const val TRANSACTION_PREFIX = "TRANSACTION_"
    private const val NONE = "none"
    private const val DIGEST_LENGTH = 12

    fun localDigest(): String =
        digest(IRcsProvider.Stub::class.java) + "/" + digest(IRcsProviderCallback.Stub::class.java)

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

    fun digest(stubClass: Class<*>): String {
        val names = methodNames(stubClass)
        if (names.isEmpty()) return NONE
        val bytes = buildString {
            names.forEachIndexed { index, name ->
                append(IBinder.FIRST_CALL_TRANSACTION + index).append(':').append(name).append('\n')
            }
        }.toByteArray(Charsets.UTF_8)
        return MessageDigest.getInstance("SHA-256")
            .digest(bytes)
            .joinToString("") { byte -> "%02x".format(byte) }
            .take(DIGEST_LENGTH)
    }
}
