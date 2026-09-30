package dev.bipinnatus.messaging.core.data.datastore

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * DataStore 管线骨架的往返测试(phase-2 X3):默认值、写入读回、工厂单实例。
 * Robolectric 提供真实 filesDir,PreferenceDataStore 直接落盘。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MessagingDataStoreTest {

    @Test
    fun messagingStore_defaultsToLegacySentinelsThenRoundTrips() = runBlocking {
        val store = MessagingDataStore.create(RuntimeEnvironment.getApplication())

        // 旧默认 -1 = 从未同步(BuglePrefsKeys.java:41/49)。
        assertEquals(-1L, store.getLastSyncTimestamp())
        assertEquals(-1L, store.getLastFullSyncTimestamp())

        store.setLastSyncTimestamp(111_111L)
        store.setLastFullSyncTimestamp(222_222L)

        assertEquals(111_111L, store.getLastSyncTimestamp())
        assertEquals(222_222L, store.getLastFullSyncTimestamp())
    }

    @Test
    fun subscriptionStore_roundTripsRetryCountPerSubId() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        val storeSub1 = SubscriptionDataStore.create(context, subId = 1)
        val storeSub2 = SubscriptionDataStore.create(context, subId = 2)

        assertEquals(0, storeSub1.getProcessPendingRetryCount())

        storeSub1.setProcessPendingRetryCount(3)
        storeSub2.setProcessPendingRetryCount(5)

        // per-subId 隔离(独立文件 buglesub_1 / buglesub_2)。
        assertEquals(3, storeSub1.getProcessPendingRetryCount())
        assertEquals(5, storeSub2.getProcessPendingRetryCount())
    }

    @Test
    fun factories_returnSameInstanceForSameFile() {
        val context = RuntimeEnvironment.getApplication()

        assertSame(MessagingDataStore.create(context), MessagingDataStore.create(context))
        assertSame(
            SubscriptionDataStore.create(context, subId = 9),
            SubscriptionDataStore.create(context, subId = 9),
        )
    }
}
