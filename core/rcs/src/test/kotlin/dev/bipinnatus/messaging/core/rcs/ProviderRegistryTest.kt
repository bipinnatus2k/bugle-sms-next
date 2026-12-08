package dev.bipinnatus.messaging.core.rcs

import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.ResolveInfo
import android.content.pm.ServiceInfo
import android.content.pm.Signature
import dev.bipinnatus.messaging.core.rcs.contract.RcsContract
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowPackageManager

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ProviderRegistryTest {

    private val application = RuntimeEnvironment.getApplication()
    private val packageManager = application.packageManager
    private val shadowPackages: ShadowPackageManager = shadowOf(packageManager)
    private val registry = ProviderRegistry(packageManager)

    @Test
    fun discover_returnsEmptyWhenNoProviderInstalled() {
        assertEquals(emptyList<RcsProviderDescriptor>(), registry.discover())
    }

    @Test
    fun discover_deduplicatesPerPackage_andOrdersByPriority() {
        registerService("com.example.low", "LowService", priority = 1)
        registerService("com.example.high", "HighService", priority = 10)
        // Same package, lower-priority duplicate: the higher priority wins.
        registerService("com.example.high", "DuplicateService", priority = 5)

        val discovered = registry.discover()

        assertEquals(
            listOf("com.example.high", "com.example.low"),
            discovered.map { it.packageName },
        )
        assertEquals("com.example.high.HighService", discovered.first().component.className)
        assertEquals(10, discovered.first().priority)
    }

    @Test
    fun discover_marksForeignSignedProviderUntrusted() {
        shadowPackages.getInternalMutablePackageInfo(application.packageName)
            ?.signatures = arrayOf(Signature(OWN_SIGNATURE))
        registerService("com.example.evil", "EvilService", priority = 1, signature = FOREIGN_SIGNATURE)
        registerService("com.example.good", "GoodService", priority = 1, signature = OWN_SIGNATURE)

        val discovered = ProviderRegistry(packageManager, application.packageName).discover()

        assertEquals(2, discovered.size)
        assertEquals(
            setOf("com.example.evil" to false, "com.example.good" to true),
            discovered.map { it.packageName to it.trusted }.toSet(),
        )
    }

    private fun registerService(
        packageName: String,
        serviceName: String,
        priority: Int,
        signature: ByteArray? = null,
    ) {
        val component = ComponentName(packageName, "$packageName.$serviceName")
        shadowPackages.addServiceIfNotPresent(component)
        if (signature != null) {
            shadowPackages.installPackage(
                PackageInfo().apply {
                    this.packageName = packageName
                    @Suppress("DEPRECATION")
                    this.signatures = arrayOf(Signature(signature))
                },
            )
        }
        val resolveInfo = ResolveInfo().apply {
            serviceInfo = ServiceInfo().apply {
                this.packageName = packageName
                name = component.className
            }
            this.priority = priority
        }
        shadowPackages.addResolveInfoForIntent(
            Intent(RcsContract.ACTION_BIND_RCS_PROVIDER),
            resolveInfo,
        )
    }

    private companion object {
        val OWN_SIGNATURE = "own-cert".toByteArray()
        val FOREIGN_SIGNATURE = "foreign-cert".toByteArray()
    }
}
