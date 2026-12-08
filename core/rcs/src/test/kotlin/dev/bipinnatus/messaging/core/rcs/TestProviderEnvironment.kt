package dev.bipinnatus.messaging.core.rcs

import android.content.ComponentName
import android.content.Intent
import android.content.pm.ResolveInfo
import android.content.pm.ServiceInfo
import dev.bipinnatus.messaging.core.rcs.contract.RcsContract
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowApplication
import org.robolectric.shadows.ShadowPackageManager

/**
 * Wires Robolectric's package manager + bindService shadow so [ProviderRegistry] and
 * [ProviderTransport] can run against an in-process Provider binder without real IPC.
 */
class TestProviderEnvironment {

    val application = RuntimeEnvironment.getApplication()
    val packageManager = application.packageManager
    val shadowPackages: ShadowPackageManager = shadowOf(packageManager)
    private val shadowApplication: ShadowApplication = shadowOf(application)

    init {
        shadowApplication.setBindServiceCallsOnServiceConnectedDirectly(true)
    }

    fun install(
        provider: FakeRcsProvider,
        packageName: String = PROVIDER_PACKAGE,
    ): ComponentName {
        val component = ComponentName(packageName, "$packageName.RcsProviderService")
        installProviderAt(provider, component, priority = 0)
        return component
    }

    fun installProviderAt(
        provider: FakeRcsProvider,
        component: ComponentName,
        priority: Int,
    ) {
        shadowApplication.setComponentNameAndServiceForBindService(component, provider.asBinder())
        shadowPackages.addServiceIfNotPresent(component)
        shadowPackages.addResolveInfoForIntent(
            Intent(RcsContract.ACTION_BIND_RCS_PROVIDER),
            ResolveInfo().apply {
                serviceInfo = ServiceInfo().apply {
                    packageName = component.packageName
                    name = component.className
                }
                this.priority = priority
            },
        )
    }

    /** Simulates `adb uninstall`: discovery no longer returns the Provider. */
    fun uninstall(packageName: String = PROVIDER_PACKAGE) {
        shadowPackages.removeResolveInfosForIntent(
            Intent(RcsContract.ACTION_BIND_RCS_PROVIDER),
            packageName,
        )
    }

    companion object {
        const val PROVIDER_PACKAGE = "dev.bipinnatus.messaging.rcs.provider"
    }
}
