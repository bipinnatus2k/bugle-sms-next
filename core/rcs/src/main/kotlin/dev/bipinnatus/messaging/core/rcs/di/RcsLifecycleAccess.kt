package dev.bipinnatus.messaging.core.rcs.di

import android.content.Context
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import dev.bipinnatus.messaging.core.rcs.RcsProviderLifecycle
import dev.bipinnatus.messaging.core.rcs.contract.RcsContract

/**
 * Package-event entry point for the main app's `RcsProviderPackageReceiver` (u12/05).
 * The receiver cannot inject directly (it is a system component), so it goes through
 * [RcsLifecycleAccess]; tests can replace the lifecycle via [RcsLifecycleAccess.testOverride].
 */
object RcsLifecycleAccess {

    @Volatile
    var testOverride: RcsProviderLifecycle? = null

    @JvmStatic
    fun lifecycle(context: Context): RcsProviderLifecycle {
        testOverride?.let { return it }
        return EntryPointAccessors.fromApplication(
            context.applicationContext,
            RcsLifecycleEntryPoint::class.java,
        ).rcsProviderLifecycle()
    }

    /** True when [packageName] is the Provider APK (receiver-side filter). */
    @JvmStatic
    fun isProviderPackage(packageName: String?): Boolean =
        packageName == RcsContract.PROVIDER_PACKAGE

    /** `PACKAGE_REMOVED` without `EXTRA_REPLACING`: the Provider is gone. */
    @JvmStatic
    fun onProviderRemoved(context: Context) {
        lifecycle(context).onPackageRemoved()
    }

    /** `PACKAGE_ADDED` / `PACKAGE_REPLACED` / `PACKAGE_CHANGED`: re-handshake. */
    @JvmStatic
    fun onProviderChanged(context: Context) {
        lifecycle(context).onPackageInstalledOrReplaced()
    }
}

@EntryPoint
@InstallIn(SingletonComponent::class)
interface RcsLifecycleEntryPoint {
    fun rcsProviderLifecycle(): RcsProviderLifecycle
}
