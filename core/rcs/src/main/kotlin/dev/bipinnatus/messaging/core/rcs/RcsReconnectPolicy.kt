package dev.bipinnatus.messaging.core.rcs

/**
 * Exponential backoff for Provider reconnection (u12/05). The sequence is injectable so
 * tests pin the exact delays; [reset] is called after a successful handshake so the next
 * death starts from the short end again.
 */
class RcsReconnectPolicy(
    private val delaysMillis: List<Long> = DEFAULT_DELAYS_MILLIS,
) {

    private var attempt = 0

    /** Next delay to wait; saturates at the last (longest) step. */
    fun nextDelayMillis(): Long {
        val index = attempt.coerceAtMost(delaysMillis.lastIndex)
        attempt += 1
        return delaysMillis[index]
    }

    /** Number of delays handed out since the last [reset] (observability/tests). */
    fun attempts(): Int = attempt

    fun reset() {
        attempt = 0
    }

    private companion object {
        val DEFAULT_DELAYS_MILLIS = listOf(1_000L, 2_000L, 4_000L, 8_000L, 30_000L, 60_000L)
    }
}
