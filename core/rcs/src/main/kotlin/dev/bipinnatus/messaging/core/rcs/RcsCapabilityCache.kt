package dev.bipinnatus.messaging.core.rcs

import java.util.concurrent.ConcurrentHashMap

/**
 * Learned per-destination capability cache (ticket 04). The upstream FFI has no capability
 * query, so the local policy is "unknown destination → try RCS once, remember failures":
 * only an explicit `UNSUPPORTED` rejection teaches the cache, and entries expire so a
 * carrier-side change is picked up on the next attempt.
 */
class RcsCapabilityCache(
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val ttlMillis: Long = DEFAULT_TTL_MILLIS,
) {

    private val unsupportedAt = ConcurrentHashMap<String, Long>()

    fun isUnsupported(destination: String): Boolean {
        val markedAt = unsupportedAt[destination] ?: return false
        return if (clock() - markedAt > ttlMillis) {
            unsupportedAt.remove(destination)
            false
        } else {
            true
        }
    }

    fun markUnsupported(destination: String) {
        unsupportedAt[destination] = clock()
    }

    fun markSupported(destination: String) {
        unsupportedAt.remove(destination)
    }

    fun clear() {
        unsupportedAt.clear()
    }

    private companion object {
        const val DEFAULT_TTL_MILLIS: Long = 24L * 60 * 60 * 1000
    }
}
