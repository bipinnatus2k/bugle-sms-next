package dev.bipinnatus.messaging.core.domain

import kotlinx.coroutines.flow.Flow

/**
 * Per-subscription RCS switch (ticket 06): off → `stopForSub` and outbound never selects
 * RCS for that subscription; on → `startForSub` and re-provision. Persisted in the
 * per-subscription DataStore, so the choice survives restarts.
 */
interface RcsSubscriptionSwitchStore {
    fun observeEnabled(subId: Int): Flow<Boolean>

    suspend fun isEnabled(subId: Int): Boolean

    suspend fun setEnabled(subId: Int, enabled: Boolean)
}
