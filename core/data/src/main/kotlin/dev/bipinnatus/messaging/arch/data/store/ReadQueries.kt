package dev.bipinnatus.messaging.arch.data.store

import dev.bipinnatus.messaging.arch.data.db.ConversationEntity
import dev.bipinnatus.messaging.arch.data.db.MessageEntity
import dev.bipinnatus.messaging.arch.data.db.PartEntity
import dev.bipinnatus.messaging.arch.data.db.ValidationDatabase
import dev.bipinnatus.messaging.arch.model.Conversation
import dev.bipinnatus.messaging.arch.model.FailureReason
import dev.bipinnatus.messaging.arch.model.Message
import dev.bipinnatus.messaging.arch.model.MessageProtocol
import dev.bipinnatus.messaging.arch.model.MessageState

/** Screen-shaped read queries: keyset pagination, one parts query per page, no OFFSET. */
class ReadQueries(private val db: ValidationDatabase) {

    private val conversations = db.conversationDao()
    private val messages = db.messageDao()
    private val search = db.searchDao()

    suspend fun conversationsPage(
        archiveStatus: Int = 0,
        beforeTimestamp: Long = Long.MAX_VALUE,
        beforeId: Long = Long.MAX_VALUE,
        limit: Int = 20,
    ): List<Conversation> =
        conversations.page(archiveStatus, beforeTimestamp, beforeId, limit).map { it.toDomain() }

    suspend fun conversation(conversationId: Long): Conversation? =
        conversations.findById(conversationId)?.toDomain()

    suspend fun conversationByTitle(title: String): Conversation? =
        conversations.findByTitle(title)?.toDomain()

    suspend fun conversationByIdList(ids: List<Long>): List<Conversation> =
        conversations.all().filter { it.id in ids }.map { it.toDomain() }

    suspend fun messageWindowNewest(conversationId: Long, limit: Int): List<Message> =
        toMessages(messages.newest(conversationId, limit))

    suspend fun messageWindowOlder(
        conversationId: Long,
        beforeTimestamp: Long,
        beforeId: Long,
        limit: Int,
    ): List<Message> = toMessages(messages.older(conversationId, beforeTimestamp, beforeId, limit))

    suspend fun messageWindowNewer(
        conversationId: Long,
        afterTimestamp: Long,
        afterId: Long,
        limit: Int,
    ): List<Message> = toMessages(messages.newer(conversationId, afterTimestamp, afterId, limit))

    suspend fun message(messageId: Long): Message? =
        messages.findById(messageId)?.let { toMessages(listOf(it)).firstOrNull() }

    /**
     * Search over message text. Queries of length >= 2 use the bigram index to narrow
     * candidates, then verify the exact substring; a single character falls back to LIKE.
     */
    suspend fun search(query: String, limit: Int = 50): List<Message> {
        val q = query.trim()
        if (q.isEmpty()) return emptyList()
        if (q.length == 1) {
            val pattern = "%${escapeLike(q)}%"
            val ids = search.searchByLike(pattern, limit)
            if (ids.isEmpty()) return emptyList()
            return toMessages(search.messagesByIds(ids, limit))
        }
        val normalized = q.lowercase()
        val grams = LinkedHashSet<String>()
        for (i in 0 until normalized.length - 1) {
            grams.add(normalized.substring(i, i + 2))
        }
        val candidateIds = search.candidateIds(grams.toList(), grams.size)
        if (candidateIds.isEmpty()) return emptyList()
        val candidates = toMessages(search.messagesByIds(candidateIds, limit * 4))
        return candidates.filter { it.text?.lowercase()?.contains(normalized) == true }.take(limit)
    }

    private suspend fun toMessages(entities: List<MessageEntity>): List<Message> {
        if (entities.isEmpty()) return emptyList()
        val partsByMessage = messages.partsFor(entities.map { it.id }).groupBy { it.messageId }
        return entities.map { entity -> entity.toDomain(partsByMessage[entity.id].orEmpty()) }
    }

    private fun escapeLike(value: String): String =
        value.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")

    private fun ConversationEntity.toDomain(): Conversation = Conversation(
        id = id,
        threadId = threadId,
        title = title,
        snippet = snippet,
        sortTimestamp = sortTimestamp,
        archived = archiveStatus == 1,
        unread = unreadCount > 0,
    )

    private fun MessageEntity.toDomain(parts: List<PartEntity>): Message = Message(
        id = id,
        conversationId = conversationId,
        protocol = MessageProtocol.fromCode(protocol),
        state = MessageState.fromCode(status) ?: MessageState.INCOMING_COMPLETE,
        read = read == 1,
        seen = seen == 1,
        receivedAt = receivedTimestamp,
        sentAt = sentTimestamp,
        text = concatenatedText(parts),
        smsMessageUri = smsMessageUri,
        failureReason = reason?.let { runCatching { FailureReason.valueOf(it) }.getOrNull() },
        epoch = epoch,
        attemptId = attemptId,
        budgetUsed = budgetUsed,
        nextAttemptAt = nextAttemptAt,
        routeSubId = routeSubId,
        routeSimId = routeSimId,
    )
}
