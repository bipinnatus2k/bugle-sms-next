package dev.bipinnatus.messaging.core.data.rcs

import android.content.Context
import androidx.room.withTransaction
import dev.bipinnatus.messaging.core.data.BugleDatabase
import dev.bipinnatus.messaging.core.data.dao.messageTextPart
import dev.bipinnatus.messaging.core.data.di.ConversationUiReadAccess
import dev.bipinnatus.messaging.core.data.entity.MessageEntity
import dev.bipinnatus.messaging.core.data.entity.RcsMessageMapEntity
import dev.bipinnatus.messaging.core.data.sync.SyncConversationOrchestrator
import dev.bipinnatus.messaging.core.data.sync.SyncParticipant
import dev.bipinnatus.messaging.core.domain.MessageState
import dev.bipinnatus.messaging.core.domain.Protocol
import dev.bipinnatus.messaging.core.domain.RcsIncoming
import dev.bipinnatus.messaging.core.domain.TelephonySmsGateway

/** Result of persisting one inbound RCS message; the pump acks every outcome. */
data class RcsInboundOutcome(
    val rcsMessageId: String,
    /** False = duplicate delivery: nothing was written, but it must still be acked. */
    val inserted: Boolean,
    val conversationId: Long,
)

/** Inbound persistence seam (u12/03): implementable as a fake for ack-discipline tests. */
interface RcsEventProcessor {
    suspend fun process(message: RcsIncoming): RcsInboundOutcome
}

/**
 * Inbound RCS → local store (u12/03). The Provider redelivers until it sees an ack, so the
 * two invariants are:
 *
 * 1. **one transaction**: message row + text part + participant rows + the
 *    `rcs_message_map` row all commit together (a crash before commit leaves nothing);
 * 2. **idempotent**: a duplicate `rcs_message_id` rolls the whole transaction back and is
 *    reported as `inserted = false`, which the caller still acks.
 *
 * The row reuses the existing Message model (`Protocol.RCS`, `INCOMING_COMPLETE`, one text
 * part), so conversation list / conversation screen / notifications need no RCS branch.
 * Conversation resolution mirrors SMS: a group id reuses the conversation of its first
 * message (member lists are not in the v1 contract; ticket 13 revisits), otherwise the
 * telephony thread for the sender unifies RCS with the existing SMS conversation.
 */
class RoomRcsEventProcessor(
    private val context: Context,
    private val database: BugleDatabase,
    private val orchestrator: SyncConversationOrchestrator,
    private val gateway: TelephonySmsGateway,
    /** Runs only after the transaction committed (sync dirty marker + notification). */
    private val onNewMessageInserted: (Long) -> Unit = {},
) : RcsEventProcessor {

    override suspend fun process(message: RcsIncoming): RcsInboundOutcome {
        val timestamp = message.timestampMillis.takeIf { it > 0 } ?: System.currentTimeMillis()
        val ui = ConversationUiReadAccess.reads(context)

        // Exactly one transaction: conversation get-or-create (nested Room transactions join
        // the outer one via savepoints), participants, message, part, map row and metadata
        // all roll back together on a duplicate or a crash.
        val outcome = try {
            database.withTransaction {
                if (database.rcsMessageMapDao().find(message.messageId) != null) {
                    throw DuplicateInbound()
                }
                val conversationId = resolveConversation(message)
                val read = ui.isFocusedConversation(conversationId.toString())
                val seen = read || ui.isNewMessageObservable(conversationId.toString())
                val row = writeMessage(message, conversationId, timestamp, read, seen)
                val mapInserted = database.rcsMessageMapDao().insertIgnore(
                    RcsMessageMapEntity(
                        rcsMessageId = message.messageId,
                        messageId = row,
                        direction = RcsMessageMapEntity.DIRECTION_INCOMING,
                        subId = message.subId,
                        groupId = message.groupId,
                    ),
                )
                // A concurrent delivery won the unique index: roll everything back.
                if (mapInserted == -1L) throw DuplicateInbound()

                orchestrator.updateConversationMetadataInTransaction(
                    conversationId = conversationId,
                    messageId = row,
                    latestTimestamp = timestamp,
                    keepArchived = false,
                    shouldAutoSwitchSelfId = true,
                )
                RcsInboundOutcome(message.messageId, inserted = true, conversationId)
            }
        } catch (expectedDuplicate: DuplicateInbound) {
            RcsInboundOutcome(message.messageId, inserted = false, conversationId = -1)
        }

        if (outcome.inserted) onNewMessageInserted(timestamp)
        return outcome
    }

    private suspend fun writeMessage(
        message: RcsIncoming,
        conversationId: Long,
        timestamp: Long,
        read: Boolean,
        seen: Boolean,
    ): Long {
        val sender = orchestrator.newOtherParticipant(message.from, message.subId)
        val senderId = orchestrator.getOrCreateParticipant(sender)
        val selfId = orchestrator.getOrCreateParticipant(
            SyncParticipant.selfParticipant(message.subId),
        )
        val row = database.syncDao().insertSyncMessage(
            MessageEntity(
                conversationId = conversationId,
                senderParticipantId = senderId,
                selfParticipantId = selfId,
                sentTimestamp = timestamp,
                receivedTimestamp = timestamp,
                protocol = Protocol.RCS.toLegacyValue(),
                status = MessageState.INCOMING_COMPLETE.toLegacyValue(),
                seen = if (seen) 1 else 0,
                read = if (read) 1 else 0,
                smsMessageUri = null,
                smsPriority = 0,
                smsMessageSize = 0L,
                mmsExpiry = 0L,
                rawTelephonyStatus = 0,
                retryStartTimestamp = 0L,
            ),
        )
        database.syncDao().insertSyncPart(messageTextPart(row, conversationId, message.body))
        return row
    }

    private suspend fun resolveConversation(message: RcsIncoming): Long {
        val groupConversation = message.groupId
            ?.let { database.rcsMessageMapDao().conversationForGroup(it) }
        return groupConversation ?: orchestrator.getOrCreateConversationFromRecipient(
            threadId = gateway.getOrCreateThreadId(message.from),
            refSubId = message.subId,
            archived = false,
            recipient = message.from,
        )
    }

    /** Signals "already delivered" so `withTransaction` rolls back the duplicate writes. */
    private class DuplicateInbound : RuntimeException()
}
