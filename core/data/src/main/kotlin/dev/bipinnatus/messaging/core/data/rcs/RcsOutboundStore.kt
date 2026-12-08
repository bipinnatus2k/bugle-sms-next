package dev.bipinnatus.messaging.core.data.rcs

import androidx.room.withTransaction
import dev.bipinnatus.messaging.core.data.BugleDatabase
import dev.bipinnatus.messaging.core.data.dao.messageTextPart
import dev.bipinnatus.messaging.core.data.entity.MessageEntity
import dev.bipinnatus.messaging.core.data.entity.RcsMessageMapEntity
import dev.bipinnatus.messaging.core.data.sync.SyncConversationOrchestrator
import dev.bipinnatus.messaging.core.data.sync.SyncParticipant
import dev.bipinnatus.messaging.core.domain.MessageState
import dev.bipinnatus.messaging.core.domain.OutgoingMessage
import dev.bipinnatus.messaging.core.domain.Protocol

/**
 * Writes the outbound RCS row in the DB-as-queue form (u12/04): the message row itself is
 * the queue entry (`OUTGOING_YET_TO_SEND`, protocol RCS), and the `rcs_message_map` row
 * carries the app-generated idempotency key the Provider echoes back in status callbacks.
 * Falls back through the normal SMS path when anything here fails.
 */
class RcsOutboundStore(
    private val database: BugleDatabase,
    private val orchestrator: SyncConversationOrchestrator,
) {

    suspend fun recipientOf(conversationId: Long): String? =
        database.queueDao().findRecipientsForConversation(conversationId)
            .firstOrNull { !it.isNullOrBlank() }

    /** @return false when the row could not be queued (caller must use the SMS path). */
    suspend fun enqueue(
        message: OutgoingMessage,
        rcsMessageId: String,
        timestamp: Long,
    ): Boolean {
        val conversationId = message.conversationId.toLongOrNull() ?: return false
        return database.withTransaction {
            val selfId = orchestrator.getOrCreateParticipant(
                SyncParticipant.selfParticipant(message.subId),
            )
            val row = database.syncDao().insertSyncMessage(
                MessageEntity(
                    conversationId = conversationId,
                    senderParticipantId = selfId,
                    selfParticipantId = selfId,
                    sentTimestamp = timestamp,
                    receivedTimestamp = timestamp,
                    protocol = Protocol.RCS.toLegacyValue(),
                    status = MessageState.OUTGOING_YET_TO_SEND.toLegacyValue(),
                    seen = 1,
                    read = 1,
                    smsMessageUri = null,
                    smsPriority = 0,
                    smsMessageSize = 0L,
                    mmsExpiry = 0L,
                    rawTelephonyStatus = 0,
                    retryStartTimestamp = timestamp,
                ),
            )
            database.syncDao().insertSyncPart(
                messageTextPart(row, conversationId, message.body),
            )
            val mapped = database.rcsMessageMapDao().insertIgnore(
                RcsMessageMapEntity(
                    rcsMessageId = rcsMessageId,
                    messageId = row,
                    direction = RcsMessageMapEntity.DIRECTION_OUTGOING,
                    subId = message.subId,
                    groupId = null,
                ),
            )
            orchestrator.updateConversationMetadataInTransaction(
                conversationId = conversationId,
                messageId = row,
                latestTimestamp = timestamp,
                keepArchived = false,
                shouldAutoSwitchSelfId = false,
            )
            mapped != -1L
        }
    }
}
