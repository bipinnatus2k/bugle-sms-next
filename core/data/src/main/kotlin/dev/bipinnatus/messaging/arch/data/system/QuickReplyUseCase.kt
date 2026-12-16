package dev.bipinnatus.messaging.arch.data.system

import dev.bipinnatus.messaging.arch.data.db.ValidationDatabase
import dev.bipinnatus.messaging.arch.data.store.MessageStore
import dev.bipinnatus.messaging.arch.model.EngineClock
import dev.bipinnatus.messaging.arch.model.PlatformSnapshot
import dev.bipinnatus.messaging.arch.model.ReceivePolicy
import dev.bipinnatus.messaging.arch.model.canMutateMessages
import dev.bipinnatus.messaging.arch.model.receivePolicy

/**
 * Notification quick-reply send path. Uses the same validation and [MessageStore.createOutgoing]
 * as a UI send, queueing a YET_TO_SEND row in the outbox.
 */
class QuickReplyUseCase(
    private val db: ValidationDatabase,
    private val store: MessageStore,
    private val clock: EngineClock,
) {
    sealed interface ReplyResult {
        data class Queued(
            val messageId: Long,
            val conversationId: Long,
            val epoch: Int,
        ) : ReplyResult

        data object Rejected : ReplyResult
    }

    suspend fun reply(
        conversationId: Long,
        body: String,
        subId: Int,
        simId: String,
        snapshot: PlatformSnapshot,
    ): ReplyResult {
        if (snapshot.receivePolicy() != ReceivePolicy.STORE_AND_NOTIFY) return ReplyResult.Rejected
        if (!snapshot.canMutateMessages()) return ReplyResult.Rejected
        if (db.conversationDao().findById(conversationId) == null) return ReplyResult.Rejected
        val messageId = store.createOutgoing(
            conversationId = conversationId,
            body = body,
            subId = subId,
            simId = simId,
            now = clock.nowMillis(),
        ) ?: return ReplyResult.Rejected
        return ReplyResult.Queued(
            messageId = messageId,
            conversationId = conversationId,
            epoch = 0,
        )
    }
}
