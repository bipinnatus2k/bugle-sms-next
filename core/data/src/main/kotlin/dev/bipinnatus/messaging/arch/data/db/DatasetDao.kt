package dev.bipinnatus.messaging.arch.data.db

import androidx.room.Dao
import androidx.room.Query

/** Bulk cleanup helpers used by the realistic dataset generator. */
@Dao
interface DatasetDao {
    @Query("DELETE FROM message_bigrams") suspend fun clearBigrams()
    @Query("DELETE FROM parts") suspend fun clearParts()
    @Query("DELETE FROM messages") suspend fun clearMessages()
    @Query("DELETE FROM conversations") suspend fun clearConversations()
    @Query("DELETE FROM send_receipts") suspend fun clearReceipts()
    @Query("DELETE FROM send_receipt_expectations") suspend fun clearExpectations()
    @Query("DELETE FROM notification_ledger") suspend fun clearNotificationLedger()
    @Query("DELETE FROM sync_state") suspend fun clearSyncState()
}
