package dev.bipinnatus.messaging.core.data.rcs

import android.content.Context
import dev.bipinnatus.messaging.core.data.datastore.SubscriptionDataStore
import dev.bipinnatus.messaging.core.domain.RcsSubscriptionSwitchStore
import kotlinx.coroutines.flow.Flow

/** Per-sub DataStore-backed RCS switch (ticket 06). */
class SubscriptionDataStoreRcsSwitchStore(
    private val context: Context,
) : RcsSubscriptionSwitchStore {

    override fun observeEnabled(subId: Int): Flow<Boolean> = store(subId).rcsEnabled

    override suspend fun isEnabled(subId: Int): Boolean = store(subId).getRcsEnabled()

    override suspend fun setEnabled(subId: Int, enabled: Boolean) {
        store(subId).setRcsEnabled(enabled)
    }

    private fun store(subId: Int): SubscriptionDataStore =
        SubscriptionDataStore.create(context, subId)
}
