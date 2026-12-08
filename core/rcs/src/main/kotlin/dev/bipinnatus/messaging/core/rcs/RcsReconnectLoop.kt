package dev.bipinnatus.messaging.core.rcs

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Reconnect loop for a dead Provider (u12/05): waits per [policy], retries [connect], and
 * stops on success or when [shouldStop] reports the Provider is no longer installed. Only
 * one loop runs at a time; a second `start()` while running is a no-op.
 */
class RcsReconnectLoop(
    private val scope: CoroutineScope,
    private val policy: RcsReconnectPolicy,
    private val connect: suspend () -> Boolean,
    private val shouldStop: () -> Boolean = { false },
) {

    private val running = AtomicBoolean(false)

    fun start() {
        if (!running.compareAndSet(false, true)) return
        scope.launch {
            try {
                while (true) {
                    delay(policy.nextDelayMillis())
                    if (connect()) {
                        policy.reset()
                        return@launch
                    }
                    if (shouldStop()) return@launch
                }
            } finally {
                running.set(false)
            }
        }
    }
}
