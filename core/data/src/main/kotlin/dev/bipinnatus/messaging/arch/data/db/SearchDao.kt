package dev.bipinnatus.messaging.arch.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query

@Dao
interface SearchDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertBigrams(rows: List<MessageBigramEntity>)

    @Query("DELETE FROM message_bigrams WHERE message_id = :messageId")
    suspend fun deleteForMessage(messageId: Long)

    @Query(
        "SELECT message_id FROM message_bigrams WHERE gram IN (:grams) " +
            "GROUP BY message_id HAVING COUNT(DISTINCT gram) = :gramCount",
    )
    suspend fun candidateIds(grams: List<String>, gramCount: Int): List<Long>

    @Query(
        "SELECT * FROM messages WHERE id IN (:ids) AND status <> 3 AND intercepted = 0 " +
            "ORDER BY received_timestamp DESC, id DESC LIMIT :limit",
    )
    suspend fun messagesByIds(ids: List<Long>, limit: Int): List<MessageEntity>

    @Query(
        "SELECT DISTINCT p.message_id FROM parts p INNER JOIN messages m ON m.id = p.message_id " +
            "WHERE p.text LIKE :pattern ESCAPE '\\' AND m.status <> 3 AND m.intercepted = 0 " +
            "ORDER BY m.received_timestamp DESC, m.id DESC LIMIT :limit",
    )
    suspend fun searchByLike(pattern: String, limit: Int): List<Long>
}
