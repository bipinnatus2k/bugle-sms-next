package dev.bipinnatus.messaging.arch.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query

@Dao
interface ConversationDao {
    @Query("SELECT * FROM conversations WHERE thread_id = :threadId LIMIT 1")
    suspend fun findByThreadId(threadId: Long): ConversationEntity?

    @Query("SELECT * FROM conversations WHERE id = :id LIMIT 1")
    suspend fun findById(id: Long): ConversationEntity?

    @Query("SELECT * FROM conversations WHERE title = :title LIMIT 1")
    suspend fun findByTitle(title: String): ConversationEntity?

    @Insert
    suspend fun insert(entity: ConversationEntity): Long

    @Query(
        "UPDATE conversations SET title = :title, snippet = :snippet, " +
            "sort_timestamp = :sortTimestamp, unread_count = :unreadCount WHERE id = :id",
    )
    suspend fun updateMetadata(
        id: Long,
        title: String,
        snippet: String?,
        sortTimestamp: Long,
        unreadCount: Int,
    )

    @Query(
        "SELECT * FROM conversations WHERE archive_status = :archiveStatus " +
            "AND (sort_timestamp < :beforeTimestamp OR (sort_timestamp = :beforeTimestamp AND id < :beforeId)) " +
            "ORDER BY sort_timestamp DESC, id DESC LIMIT :limit",
    )
    suspend fun page(
        archiveStatus: Int,
        beforeTimestamp: Long,
        beforeId: Long,
        limit: Int,
    ): List<ConversationEntity>

    @Query(
        "SELECT * FROM conversations WHERE archive_status = :archiveStatus " +
            "ORDER BY sort_timestamp DESC, id DESC LIMIT :limit",
    )
    suspend fun top(archiveStatus: Int, limit: Int): List<ConversationEntity>

    @Query("SELECT * FROM conversations ORDER BY sort_timestamp DESC, id DESC")
    suspend fun all(): List<ConversationEntity>

    @Query("UPDATE conversations SET archive_status = :archiveStatus WHERE id = :id")
    suspend fun setArchived(id: Long, archiveStatus: Int)

    @Query("UPDATE conversations SET unread_count = unread_count + 1 WHERE id = :id")
    suspend fun incrementUnread(id: Long)

    @Query("UPDATE conversations SET unread_count = 0 WHERE id = :id")
    suspend fun clearUnread(id: Long)

    @Query("DELETE FROM conversations WHERE id = :id")
    suspend fun deleteById(id: Long)
}
