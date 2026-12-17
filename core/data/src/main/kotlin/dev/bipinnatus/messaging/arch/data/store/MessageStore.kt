package dev.bipinnatus.messaging.arch.data.store

import androidx.room.withTransaction
import dev.bipinnatus.messaging.arch.data.db.ConversationEntity
import dev.bipinnatus.messaging.arch.data.db.MessageBigramEntity
import dev.bipinnatus.messaging.arch.data.db.MessageEntity
import dev.bipinnatus.messaging.arch.data.db.PartEntity
import dev.bipinnatus.messaging.arch.data.db.ValidationDatabase
import dev.bipinnatus.messaging.arch.model.MessageProtocol
import java.util.UUID

data class IncomingSms(
    val threadId: Long,
    val sender: String,
    val body: String,
    val receivedAt: Long,
    val subId: Int,
    val uri: String,
    val intercepted: Boolean = false,
    val suppressAlert: Boolean = false,
)

data class IngestOutcome(
    val messageId: Long,
    val conversationId: Long,
    val inserted: Boolean,
)

/**
 * The single write path for message-domain mutations. Ingestion (live receive, sync import,
 * class-0 save), outgoing creation, read/seen, resend and deletions all go through here;
 * conversation preview fields are maintained inside the same transaction.
 */
class MessageStore(
    private val db: ValidationDatabase,
    /** Injectable id generator so trace replay can be deterministic. */
    private val idGenerator: () -> String = { UUID.randomUUID().toString() },
) {

    private val conversations = db.conversationDao()
    private val messages = db.messageDao()
    private val search = db.searchDao()
    private val outbox = db.outboxDao()

    suspend fun ingestIncoming(incoming: IncomingSms): IngestOutcome = db.withTransaction {
        val existing = messages.findByUri(incoming.uri)
        if (existing != null) {
            return@withTransaction IngestOutcome(existing.id, existing.conversationId, inserted = false)
        }
        val conversation = conversations.findByThreadId(incoming.threadId)
            ?: ConversationEntity(
                threadId = incoming.threadId,
                title = incoming.sender,
                sortTimestamp = incoming.receivedAt,
            ).let { it.copy(id = conversations.insert(it)) }

        val id = messages.insertMessage(
            MessageEntity(
                conversationId = conversation.id,
                protocol = MessageProtocol.SMS.code,
                status = 100,
                read = 0,
                seen = 0,
                receivedTimestamp = incoming.receivedAt,
                smsMessageUri = incoming.uri,
                sender = incoming.sender,
                selfSubId = incoming.subId,
                threadId = incoming.threadId,
                intercepted = if (incoming.intercepted) 1 else 0,
                suppressAlert = if (incoming.suppressAlert) 1 else 0,
            ),
        )
        messages.insertPart(
            PartEntity(messageId = id, text = incoming.body, contentType = "text/plain"),
        )
        insertBigrams(id, incoming.body)

        if (!incoming.intercepted) {
            val newSort = maxOf(conversation.sortTimestamp, incoming.receivedAt)
            conversations.updateMetadata(
                id = conversation.id,
                title = incoming.sender,
                snippet = incoming.body,
                sortTimestamp = newSort,
                unreadCount = conversation.unreadCount + 1,
            )
        }
        IngestOutcome(id, conversation.id, inserted = true)
    }

    /** Returns the existing conversation for [title] or creates one for the composer. */
    suspend fun openConversation(title: String, now: Long): Long = db.withTransaction {
        conversations.findByTitle(title)?.let { return@withTransaction it.id }
        var threadId = 600_000L + (title.hashCode().toLong() and 0x0fff_ffffL)
        while (conversations.findByThreadId(threadId) != null) threadId++
        conversations.insert(
            ConversationEntity(
                threadId = threadId,
                title = title,
                sortTimestamp = now,
            ),
        )
    }

    suspend fun createOutgoing(
        conversationId: Long,
        body: String,
        subId: Int,
        simId: String,
        now: Long,
        protocol: MessageProtocol = MessageProtocol.SMS,
        mmsExpiry: Long? = null,
        recipient: String? = null,
        /** Optional "send after" timestamp for scheduled sends; null means send now. */
        notBefore: Long? = null,
    ): Long? = db.withTransaction {
        val conversation = conversations.findById(conversationId) ?: return@withTransaction null
        val scheme = if (protocol == MessageProtocol.MMS) "content://mms/out" else "content://sms/out"
        val uri = "$scheme-${idGenerator()}"
        val scheduledAt = notBefore ?: now
        val id = messages.insertMessage(
            MessageEntity(
                conversationId = conversationId,
                protocol = protocol.code,
                status = 4, // OUTGOING_YET_TO_SEND
                read = 1,
                seen = 1,
                receivedTimestamp = now,
                sentTimestamp = 0,
                smsMessageUri = uri,
                retryStartTimestamp = scheduledAt,
                nextAttemptAt = scheduledAt,
                routeSubId = subId,
                routeSimId = simId,
                mmsExpiry = mmsExpiry,
                selfSubId = subId,
                sender = null,
                recipient = recipient,
            ),
        )
        messages.insertPart(
            PartEntity(messageId = id, text = body, contentType = "text/plain"),
        )
        insertBigrams(id, body)
        conversations.updateMetadata(
            id = conversation.id,
            title = conversation.title,
            snippet = body,
            sortTimestamp = maxOf(conversation.sortTimestamp, now),
            unreadCount = conversation.unreadCount,
        )
        id
    }

    /** Incoming MMS notification placeholder: 104 (auto retry) or 101 (manual). */
    suspend fun createMmsPlaceholder(
        threadId: Long,
        sender: String,
        text: String,
        receivedAt: Long,
        subId: Int,
        simId: String,
        mmsExpiry: Long?,
        autoDownload: Boolean,
        uri: String? = null,
    ): Long = db.withTransaction {
        val resolvedUri = uri ?: "content://mms/in-${idGenerator()}"
        val conversation = conversations.findByThreadId(threadId)
            ?: ConversationEntity(
                threadId = threadId,
                title = sender,
                sortTimestamp = receivedAt,
            ).let { it.copy(id = conversations.insert(it)) }
        val status = if (autoDownload) 104 else 101
        val id = messages.insertMessage(
            MessageEntity(
                conversationId = conversation.id,
                protocol = MessageProtocol.MMS.code,
                status = status,
                read = 0,
                seen = 0,
                receivedTimestamp = receivedAt,
                smsMessageUri = resolvedUri,
                sender = sender,
                selfSubId = subId,
                threadId = threadId,
                routeSubId = subId,
                routeSimId = simId,
                retryStartTimestamp = receivedAt,
                nextAttemptAt = receivedAt,
                mmsExpiry = mmsExpiry,
            ),
        )
        messages.insertPart(
            PartEntity(messageId = id, text = text, contentType = "text/plain"),
        )
        conversations.updateMetadata(
            id = conversation.id,
            title = sender,
            snippet = text,
            sortTimestamp = maxOf(conversation.sortTimestamp, receivedAt),
            unreadCount = conversation.unreadCount + 1,
        )
        id
    }

    suspend fun markConversationRead(conversationId: Long): Int = db.withTransaction {
        val changed = messages.markConversationRead(conversationId)
        conversations.clearUnread(conversationId)
        changed
    }

    suspend fun markConversationSeen(conversationId: Long): Int = messages.markConversationSeen(conversationId)

    suspend fun markAllSeen(): Int = messages.markAllSeen()

    /** User-initiated resend: new epoch, fresh budget, only from FAILED(8). */
    suspend fun resend(messageId: Long, now: Long): Boolean = db.withTransaction {
        outbox.resetForResend(messageId, now) > 0
    }

    suspend fun setConversationArchived(conversationId: Long, archived: Boolean) {
        conversations.setArchived(conversationId, if (archived) 1 else 0)
    }

    suspend fun deleteMessage(messageId: Long) = db.withTransaction {
        val message = messages.findById(messageId) ?: return@withTransaction
        messages.deletePartsFor(messageId)
        messages.deleteBigramsFor(messageId)
        messages.deleteById(messageId)
        removeConversationIfEmpty(message.conversationId)
    }

    suspend fun deleteConversation(conversationId: Long) = db.withTransaction {
        val rooms = messages.allForConversation(conversationId)
        for (message in rooms) {
            messages.deletePartsFor(message.id)
            messages.deleteBigramsFor(message.id)
            messages.deleteById(message.id)
        }
        conversations.deleteById(conversationId)
    }

    /** Sync full-reconcile delete: removes a message that no longer exists in the provider. */
    suspend fun deleteByUri(uri: String) = db.withTransaction {
        val message = messages.findByUri(uri) ?: return@withTransaction
        messages.deletePartsFor(message.id)
        messages.deleteBigramsFor(message.id)
        messages.deleteById(message.id)
        removeConversationIfEmpty(message.conversationId)
    }

    private suspend fun removeConversationIfEmpty(conversationId: Long) {
        if (messages.allForConversation(conversationId).isEmpty()) {
            conversations.deleteById(conversationId)
        }
    }

    suspend fun insertBigrams(messageId: Long, text: String) {
        if (text.length < 2) return
        val normalized = text.lowercase()
        val grams = LinkedHashSet<String>()
        for (i in 0 until normalized.length - 1) {
            grams.add(normalized.substring(i, i + 2))
        }
        search.insertBigrams(grams.map { MessageBigramEntity(messageId, it) })
    }
}
