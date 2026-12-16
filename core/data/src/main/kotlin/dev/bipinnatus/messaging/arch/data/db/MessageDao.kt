package dev.bipinnatus.messaging.arch.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query

@Dao
interface MessageDao {
    @Insert
    suspend fun insertMessage(message: MessageEntity): Long

    @Insert
    suspend fun insertPart(part: PartEntity): Long

    @Insert
    suspend fun insertParts(parts: List<PartEntity>)

    @Query("SELECT * FROM messages WHERE id = :id LIMIT 1")
    suspend fun findById(id: Long): MessageEntity?

    @Query("SELECT * FROM messages WHERE sms_message_uri = :uri LIMIT 1")
    suspend fun findByUri(uri: String): MessageEntity?

    @Query(
        "SELECT * FROM messages WHERE conversation_id = :conversationId AND status <> 3 " +
            "AND intercepted = 0 ORDER BY received_timestamp DESC, id DESC LIMIT :limit",
    )
    suspend fun newest(conversationId: Long, limit: Int): List<MessageEntity>

    @Query(
        "SELECT * FROM messages WHERE conversation_id = :conversationId AND status <> 3 " +
            "AND intercepted = 0 AND (received_timestamp < :beforeTimestamp " +
            "OR (received_timestamp = :beforeTimestamp AND id < :beforeId)) " +
            "ORDER BY received_timestamp DESC, id DESC LIMIT :limit",
    )
    suspend fun older(
        conversationId: Long,
        beforeTimestamp: Long,
        beforeId: Long,
        limit: Int,
    ): List<MessageEntity>

    @Query(
        "SELECT * FROM messages WHERE conversation_id = :conversationId AND status <> 3 " +
            "AND intercepted = 0 AND (received_timestamp > :afterTimestamp " +
            "OR (received_timestamp = :afterTimestamp AND id > :afterId)) " +
            "ORDER BY received_timestamp ASC, id ASC LIMIT :limit",
    )
    suspend fun newer(
        conversationId: Long,
        afterTimestamp: Long,
        afterId: Long,
        limit: Int,
    ): List<MessageEntity>

    @Query("SELECT * FROM messages WHERE id IN (:ids) ORDER BY received_timestamp DESC, id DESC")
    suspend fun byIds(ids: List<Long>): List<MessageEntity>

    @Query("SELECT * FROM parts WHERE message_id IN (:ids) ORDER BY id ASC")
    suspend fun partsFor(ids: List<Long>): List<PartEntity>

    @Query("SELECT * FROM parts WHERE message_id = :messageId ORDER BY id ASC")
    suspend fun partsForMessage(messageId: Long): List<PartEntity>

    @Query("UPDATE messages SET sms_message_uri = :uri WHERE id = :id")
    suspend fun setUri(id: Long, uri: String)

    @Query(
        "UPDATE messages SET read = 1, seen = 1 WHERE conversation_id = :conversationId " +
            "AND status IN (100, 101)",
    )
    suspend fun markConversationRead(conversationId: Long): Int

    @Query(
        "UPDATE messages SET seen = 1 WHERE conversation_id = :conversationId " +
            "AND read = 0 AND status IN (100, 101)",
    )
    suspend fun markConversationSeen(conversationId: Long): Int

    @Query("UPDATE messages SET seen = 1 WHERE read = 0 AND status IN (100, 101)")
    suspend fun markAllSeen(): Int

    @Query("SELECT * FROM messages WHERE status IN (4, 5, 6, 7) ORDER BY received_timestamp ASC, id ASC")
    suspend fun pendingSendRows(): List<MessageEntity>

    @Query("SELECT * FROM messages WHERE status IN (5, 6)")
    suspend fun inFlightRows(): List<MessageEntity>

    @Query(
        "SELECT * FROM messages WHERE status IN (4, 7) AND route_sub_id = :subId " +
            "ORDER BY received_timestamp ASC, id ASC LIMIT 1",
    )
    suspend fun peekQueuedForSub(subId: Int): MessageEntity?

    @Query("SELECT DISTINCT route_sub_id FROM messages WHERE status IN (4, 5, 6, 7)")
    suspend fun pendingSendSubIds(): List<Int>

    @Query("DELETE FROM parts WHERE message_id = :messageId")
    suspend fun deletePartsFor(messageId: Long)

    @Query("DELETE FROM message_bigrams WHERE message_id = :messageId")
    suspend fun deleteBigramsFor(messageId: Long)

    @Query("DELETE FROM messages WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("SELECT * FROM messages WHERE conversation_id = :conversationId ORDER BY received_timestamp ASC, id ASC")
    suspend fun allForConversation(conversationId: Long): List<MessageEntity>
}
