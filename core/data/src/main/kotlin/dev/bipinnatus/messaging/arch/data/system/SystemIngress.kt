package dev.bipinnatus.messaging.arch.data.system

import dev.bipinnatus.messaging.arch.data.store.IncomingSms
import dev.bipinnatus.messaging.arch.data.store.MessageStore
import dev.bipinnatus.messaging.arch.model.EngineClock
import dev.bipinnatus.messaging.arch.model.PlatformSnapshot
import dev.bipinnatus.messaging.arch.model.ReceivePolicy
import dev.bipinnatus.messaging.arch.model.canReceiveMessages
import dev.bipinnatus.messaging.arch.model.receivePolicy
import java.util.UUID

/**
 * System-facing inbound SMS routing: every broadcast entry funnels into [receive], which
 * applies the injected [PlatformSnapshot] policy (secondary user -> notify-only, locked ->
 * device-protected spool, unlocked primary -> single write path [MessageStore]).
 */
class SystemIngress(
    private val store: MessageStore,
    private val spool: PendingInboundStore,
    private val clock: EngineClock,
    /** Injectable id generator so trace replay can be deterministic. */
    private val idGenerator: () -> String = { UUID.randomUUID().toString() },
) {
    sealed interface Result {
        data class Stored(
            val messageId: Long,
            val conversationId: Long,
            val inserted: Boolean,
        ) : Result

        data object Spooled : Result
        data object NotifyOnly : Result
        data object Denied : Result
    }

    /** Routes one incoming SMS according to the platform snapshot. */
    suspend fun receive(incoming: IncomingSms, snapshot: PlatformSnapshot): Result {
        if (snapshot.receivePolicy() == ReceivePolicy.NOTIFY_ONLY) {
            return Result.NotifyOnly
        }
        if (!snapshot.canReceiveMessages()) {
            return Result.Denied
        }
        if (!snapshot.isUnlocked) {
            spool.append(
                PendingInbound(
                    id = idGenerator(),
                    threadId = incoming.threadId,
                    sender = incoming.sender,
                    body = incoming.body,
                    receivedAt = incoming.receivedAt,
                    subId = incoming.subId,
                    uri = incoming.uri,
                ),
            )
            return Result.Spooled
        }
        val outcome = store.ingestIncoming(incoming)
        return Result.Stored(
            messageId = outcome.messageId,
            conversationId = outcome.conversationId,
            inserted = outcome.inserted,
        )
    }

    /**
     * Called after unlock: imports spooled events in order through [MessageStore]
     * (idempotent via URI dedupe, alert suppressed) and removes each after success.
     * Returns the number of events processed.
     */
    suspend fun reconcileUnlock(snapshot: PlatformSnapshot): Int {
        if (!snapshot.isUnlocked) return 0
        if (snapshot.receivePolicy() != ReceivePolicy.STORE_AND_NOTIFY) return 0
        var imported = 0
        for (event in spool.list()) {
            store.ingestIncoming(
                IncomingSms(
                    threadId = event.threadId,
                    sender = event.sender,
                    body = event.body,
                    receivedAt = event.receivedAt,
                    subId = event.subId,
                    uri = event.uri,
                    suppressAlert = true,
                ),
            )
            spool.remove(event.id)
            imported++
        }
        return imported
    }

    fun pendingCount(): Int = spool.count()
}
