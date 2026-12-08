package dev.bipinnatus.messaging.core.data.di

import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import dev.bipinnatus.messaging.core.data.BugleDatabase
import dev.bipinnatus.messaging.core.data.rcs.RcsOutboundDelivery
import dev.bipinnatus.messaging.core.data.rcs.RcsOutboundStore
import dev.bipinnatus.messaging.core.data.rcs.RcsSendCoordinator
import dev.bipinnatus.messaging.core.data.rcs.RcsStatusHandler
import dev.bipinnatus.messaging.core.data.rcs.RoomRcsOutboundDelivery
import dev.bipinnatus.messaging.core.data.rcs.RoomRcsStatusProcessor
import dev.bipinnatus.messaging.core.data.rcs.SubscriptionDataStoreRcsSwitchStore
import dev.bipinnatus.messaging.core.data.sync.SyncConversationOrchestrator
import dev.bipinnatus.messaging.core.domain.DefaultSmsAppGate
import dev.bipinnatus.messaging.core.domain.RcsClient
import dev.bipinnatus.messaging.core.domain.RcsSubscriptionSwitchStore
import dev.bipinnatus.messaging.core.domain.TelephonySmsGateway
import javax.inject.Singleton

/**
 * u12/04: outbound RCS wiring (coordinator / store / delivery / status handler). Kept in
 * its own module so `DataModule` stays under the detekt size gate.
 */
@Module
@InstallIn(SingletonComponent::class)
object RcsOutboundModule {

    /** 状态回执 → 既有 MessageState(仅仍为 RCS 协议的行)。 */
    @Provides
    @Singleton
    fun rcsStatusHandler(database: BugleDatabase): RcsStatusHandler =
        RoomRcsStatusProcessor(database)

    /** 出向 RCS 落行(DB 即队列)。 */
    @Provides
    @Singleton
    fun rcsOutboundStore(
        database: BugleDatabase,
        writeOps: SyncConversationOrchestrator,
    ): RcsOutboundStore = RcsOutboundStore(database, writeOps)

    @Provides
    @Singleton
    fun rcsSubscriptionSwitchStore(
        @ApplicationContext context: android.content.Context,
    ): RcsSubscriptionSwitchStore = SubscriptionDataStoreRcsSwitchStore(context)

    @Provides
    @Singleton
    fun rcsSendCoordinator(
        store: RcsOutboundStore,
        rcsClient: RcsClient,
        defaultSmsAppGate: DefaultSmsAppGate,
        switchStore: RcsSubscriptionSwitchStore,
    ): RcsSendCoordinator = RcsSendCoordinator(
        store = store,
        rcsClient = rcsClient,
        defaultSmsApp = defaultSmsAppGate,
        switchStore = switchStore,
    )

    @Provides
    @Singleton
    fun rcsOutboundDelivery(
        database: BugleDatabase,
        rcsClient: RcsClient,
        gateway: TelephonySmsGateway,
    ): RcsOutboundDelivery = RoomRcsOutboundDelivery(
        database = database,
        rcsClient = rcsClient,
        gateway = gateway,
    )
}
