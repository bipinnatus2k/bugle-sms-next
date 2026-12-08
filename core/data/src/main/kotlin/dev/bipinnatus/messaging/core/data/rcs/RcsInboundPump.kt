package dev.bipinnatus.messaging.core.data.rcs

import dev.bipinnatus.messaging.core.domain.RcsClient
import dev.bipinnatus.messaging.core.domain.RcsEvent
import dev.bipinnatus.messaging.core.domain.RcsIncoming
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Drains [RcsClient.events] into the store and acknowledges **after** the persist call
 * returns — i.e. after the transaction committed. A processing failure is swallowed and
 * *not* acked, so the Provider's own retry is the delivery guarantee. Duplicate deliveries
 * return `inserted = false` and are still acked (the commit-then-crash-before-ack case).
 */
class RcsInboundPump(
    private val rcsClient: RcsClient,
    private val processor: RcsEventProcessor,
    private val scope: CoroutineScope,
) {

    private val started = AtomicBoolean(false)

    fun start() {
        if (!started.compareAndSet(false, true)) return
        scope.launch {
            rcsClient.events.collect { event ->
                if (event is RcsEvent.Incoming) deliver(event.message)
            }
        }
    }

    /** Returns null when persistence failed; the message is then deliberately left unacked. */
    suspend fun deliver(message: RcsIncoming): RcsInboundOutcome? {
        val outcome = runCatching { processor.process(message) }.getOrNull()
        if (outcome != null) {
            runCatching { rcsClient.ackInbound(listOf(outcome.rcsMessageId)) }
        }
        return outcome
    }
}
