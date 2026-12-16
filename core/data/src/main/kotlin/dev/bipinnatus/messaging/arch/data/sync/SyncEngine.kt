package dev.bipinnatus.messaging.arch.data.sync

import androidx.room.withTransaction
import dev.bipinnatus.messaging.arch.data.db.ValidationDatabase
import dev.bipinnatus.messaging.arch.data.store.IncomingSms
import dev.bipinnatus.messaging.arch.data.store.MessageStore
import dev.bipinnatus.messaging.arch.model.EngineClock

/**
 * Telephony Provider -> local Room synchronizer.
 *
 * Incremental runs use a persisted `(date, id)` keyset watermark in `sync_state`; each page
 * of provider rows is anti-joined against local `sms_message_uri` and ingested through the
 * single write path ([MessageStore]) in the same transaction that advances the watermark.
 * A persisted `dirty` flag lets a trigger arriving mid-run re-run the loop without losing
 * the trailing event.
 */
class SyncEngine(
    private val db: ValidationDatabase,
    private val store: MessageStore,
    private val provider: TelephonyProviderSource,
    private val clock: EngineClock,
    private val pageSize: Int = 200,
) {
    init {
        require(pageSize > 0) { "pageSize must be positive: $pageSize" }
    }

    private val syncDao get() = db.syncDao()

    /** Mark that a provider change happened (persisted dirty flag; survives process death). */
    suspend fun requestSync() {
        syncDao.setState(KEY_DIRTY, DIRTY_YES)
    }

    /**
     * Drain the dirty flag. If a change arrives while a pass is running, the flag is set
     * again and the pass repeats. Returns total rows ingested across all passes.
     */
    suspend fun syncLoop(): Int {
        var total = 0
        while (true) {
            syncDao.setState(KEY_DIRTY, DIRTY_NO)
            total += try {
                syncOnce()
            } catch (error: Throwable) {
                // Keep the durable trigger so the next wake-up retries the failed pass.
                syncDao.setState(KEY_DIRTY, DIRTY_YES)
                throw error
            }
            if (syncDao.getState(KEY_DIRTY) != DIRTY_YES) break
        }
        return total
    }

    /** One incremental pass using the persisted `(date, id)` watermark; returns rows ingested. */
    suspend fun syncOnce(): Int {
        var lastDate = syncDao.getState(KEY_LAST_DATE)?.toLongOrNull() ?: INITIAL_WATERMARK
        var lastId = syncDao.getState(KEY_LAST_ID)?.toLongOrNull() ?: INITIAL_WATERMARK
        var insertedTotal = 0
        while (true) {
            val rows = provider.smsAfter(lastDate, lastId, pageSize)
            if (rows.isEmpty()) break
            val pageInserted = ingestPage(rows)
            insertedTotal += pageInserted
            lastDate = rows.last().dateMillis
            lastId = rows.last().id
            if (rows.size < pageSize) break
        }
        return insertedTotal
    }

    private suspend fun ingestPage(rows: List<ProviderSmsRow>): Int {
        var inserted = 0
        db.withTransaction {
            val uris = rows.map { providerUri(it.id) }
            val existing = syncDao.existingUris(uris).toHashSet()
            for (row in rows) {
                val uri = providerUri(row.id)
                if (uri in existing) continue
                val outcome = store.ingestIncoming(
                    IncomingSms(
                        threadId = row.threadId,
                        sender = row.address,
                        body = row.body,
                        receivedAt = row.dateMillis,
                        subId = row.subId,
                        uri = uri,
                        suppressAlert = true,
                    ),
                )
                if (outcome.inserted) inserted++
            }
            val lastRow = rows.last()
            // Watermark advances in the same transaction as the ingested rows.
            syncDao.setState(KEY_LAST_DATE, lastRow.dateMillis.toString())
            syncDao.setState(KEY_LAST_ID, lastRow.id.toString())
        }
        return inserted
    }

    /**
     * Rare full reconcile: delete local provider-SMS rows whose provider id no longer exists.
     * Returns the number of local rows deleted. Deterministic URI order.
     */
    suspend fun fullReconcile(): Int {
        val providerUris = provider.allSmsIds().map { providerUri(it) }.toHashSet()
        val localUris = syncDao.allProviderSmsUris()
        val missing = localUris.filter { it !in providerUris }.sorted()
        for (uri in missing) {
            store.deleteByUri(uri)
        }
        return missing.size
    }

    private fun providerUri(providerId: Long): String = "$SMS_URI_PREFIX$providerId"

    private companion object {
        const val SMS_URI_PREFIX = "content://sms/"
        const val INITIAL_WATERMARK = -1L
        const val KEY_DIRTY = "dirty"
        const val KEY_LAST_DATE = "sms_last_date"
        const val KEY_LAST_ID = "sms_last_id"
        const val DIRTY_YES = "1"
        const val DIRTY_NO = "0"
    }
}
