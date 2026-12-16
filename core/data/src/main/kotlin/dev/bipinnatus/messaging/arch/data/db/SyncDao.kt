package dev.bipinnatus.messaging.arch.data.db

import androidx.room.Dao
import androidx.room.Query

@Dao
interface SyncDao {
    @Query("SELECT sms_message_uri FROM messages WHERE sms_message_uri IN (:uris) AND sms_message_uri IS NOT NULL")
    suspend fun existingUris(uris: List<String>): List<String>

    @Query("SELECT sms_message_uri FROM messages WHERE sms_message_uri IS NOT NULL AND sms_message_uri LIKE 'content://sms/%'")
    suspend fun allProviderSmsUris(): List<String>

    @Query("SELECT state_value FROM sync_state WHERE state_key = :key")
    suspend fun getState(key: String): String?

    @Query("INSERT OR REPLACE INTO sync_state(state_key, state_value) VALUES (:key, :value)")
    suspend fun setState(key: String, value: String)
}
