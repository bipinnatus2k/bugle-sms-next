package dev.bipinnatus.messaging.arch.data.sync

/** One SMS row as exposed by the platform Telephony Provider. */
data class ProviderSmsRow(
    val id: Long,
    val threadId: Long,
    val address: String,
    val body: String,
    val dateMillis: Long,
    val subId: Int,
)

/** Read-only portal into the Telephony Provider's SMS table. */
interface TelephonyProviderSource {
    /**
     * Keyset page: rows with (date > afterDate) OR (date == afterDate AND id > afterId),
     * ordered by date, id ASC, at most [limit].
     */
    suspend fun smsAfter(afterDateMillis: Long, afterId: Long, limit: Int): List<ProviderSmsRow>

    suspend fun allSmsIds(): List<Long>
}
