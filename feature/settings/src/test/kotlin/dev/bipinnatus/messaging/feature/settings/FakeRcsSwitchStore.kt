package dev.bipinnatus.messaging.feature.settings

import dev.bipinnatus.messaging.core.domain.RcsSubscriptionSwitchStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf

/** In-memory per-sub RCS switch for the settings VM tests. */
class FakeRcsSwitchStore(var enabled: Boolean = true) : RcsSubscriptionSwitchStore {

    val writes = mutableListOf<Pair<Int, Boolean>>()

    override fun observeEnabled(subId: Int): Flow<Boolean> = flowOf(enabled)

    override suspend fun isEnabled(subId: Int): Boolean = enabled

    override suspend fun setEnabled(subId: Int, enabled: Boolean) {
        this.enabled = enabled
        writes += subId to enabled
    }
}
