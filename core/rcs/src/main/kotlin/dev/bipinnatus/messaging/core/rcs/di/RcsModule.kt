package dev.bipinnatus.messaging.core.rcs.di

import android.content.Context
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import dev.bipinnatus.messaging.core.domain.RcsClient
import dev.bipinnatus.messaging.core.rcs.ProviderRegistry
import dev.bipinnatus.messaging.core.rcs.ProviderTransport
import dev.bipinnatus.messaging.core.rcs.RcsActiveSubscriptions
import dev.bipinnatus.messaging.core.rcs.RcsAvailabilityStore
import dev.bipinnatus.messaging.core.rcs.RcsCallbackRouter
import dev.bipinnatus.messaging.core.rcs.RcsCapabilityCache
import dev.bipinnatus.messaging.core.rcs.RcsClientImpl
import dev.bipinnatus.messaging.core.rcs.RcsProviderLifecycle
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import javax.inject.Qualifier
import javax.inject.Singleton

/** Scope for the app-lifetime RCS connection/event coroutines. */
@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class RcsProviderScope

/**
 * Binds the RCS seam. `:app` pulls this module in; feature modules consume
 * `:core:domain`'s [RcsClient] and never see this graph.
 */
@Module
@InstallIn(SingletonComponent::class)
object RcsModule {

    @Provides
    @Singleton
    fun providerRegistry(@ApplicationContext context: Context): ProviderRegistry =
        ProviderRegistry(context.packageManager, ownPackageName = context.packageName)

    @Provides
    @Singleton
    fun availabilityStore(): RcsAvailabilityStore = RcsAvailabilityStore()

    @Provides
    @Singleton
    @RcsProviderScope
    fun rcsCoroutineScope(): CoroutineScope =
        CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @Provides
    @Singleton
    fun callbackRouter(@RcsProviderScope scope: CoroutineScope): RcsCallbackRouter =
        RcsCallbackRouter(scope)

    @Provides
    @Singleton
    fun providerTransport(
        @ApplicationContext context: Context,
        registry: ProviderRegistry,
        availability: RcsAvailabilityStore,
        router: RcsCallbackRouter,
    ): ProviderTransport = ProviderTransport(context, registry, availability, router)

    @Provides
    @Singleton
    fun rcsProviderLifecycle(
        transport: ProviderTransport,
        availability: RcsAvailabilityStore,
        @RcsProviderScope scope: CoroutineScope,
    ): RcsProviderLifecycle = RcsProviderLifecycle(transport, availability, scope)

    @Provides
    @Singleton
    fun capabilityCache(): RcsCapabilityCache = RcsCapabilityCache()

    /** Active subscriptions for auto-start after a handshake (re-uses the queue engine's source). */
    @Provides
    @Singleton
    fun activeSubscriptions(@ApplicationContext context: Context): RcsActiveSubscriptions =
        RcsActiveSubscriptions {
            runCatching {
                context.getSystemService(android.telephony.SubscriptionManager::class.java)
                    ?.activeSubscriptionInfoList
                    ?.mapNotNull { info -> info?.subscriptionId?.takeIf { it >= 0 } }
                    ?.toSet()
                    .orEmpty()
            }.getOrDefault(emptySet())
        }

    @Provides
    @Singleton
    fun rcsClient(
        transport: ProviderTransport,
        availability: RcsAvailabilityStore,
        router: RcsCallbackRouter,
        @RcsProviderScope scope: CoroutineScope,
        capabilityCache: RcsCapabilityCache,
        activeSubscriptions: RcsActiveSubscriptions,
        switchStore: dev.bipinnatus.messaging.core.domain.RcsSubscriptionSwitchStore,
    ): RcsClient = RcsClientImpl(
        transport = transport,
        availability = availability,
        router = router,
        scope = scope,
        capabilityCache = capabilityCache,
        activeSubscriptions = activeSubscriptions,
        switchStore = switchStore,
    )
}
