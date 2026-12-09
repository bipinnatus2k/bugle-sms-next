package dev.bipinnatus.messaging.core.rcs

/**
 * Active subscription ids supplied by the host (u12/04/05). After every successful handshake
 * the client starts each enabled subscription so registration resumes without waiting for the
 * user to touch the settings screen.
 */
fun interface RcsActiveSubscriptions {
    fun subIds(): Set<Int>
}
