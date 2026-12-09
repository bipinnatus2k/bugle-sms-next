package dev.bipinnatus.messaging.rcs.provider

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Manifest gate for the Provider APK. Implicit resolution only sees components whose
 * filter carries `android.intent.category.DEFAULT`:
 *
 * - `ProviderRegistry` queries the bind action with `MATCH_DEFAULT_ONLY`;
 * - the main app starts `ACTION_PROVIDER_SETTINGS` implicitly.
 *
 * Robolectric tests inject `ResolveInfo`/bind stubs directly, so neither failure mode is
 * visible there — this gate reads the real manifest instead.
 */
class RcsProviderManifestGateTest {

    private val manifest = File("src/main/AndroidManifest.xml").readText()

    @Test
    fun bindServiceFilter_hasDefaultCategory_forMatchDefaultOnlyDiscovery() {
        val service = manifest.substringAfter("RcsProviderService")
            .substringBefore("</service>")
        assertTrue(
            "RcsProviderService intent-filter must carry CATEGORY_DEFAULT",
            service.contains("android.intent.category.DEFAULT"),
        )
    }

    @Test
    fun providerSettingsActivity_hasDefaultCategory_forImplicitStart() {
        val activity = manifest.substringAfter("ProviderSettingsActivity")
            .substringBefore("</activity>")
        assertTrue(
            "ProviderSettingsActivity intent-filter must carry CATEGORY_DEFAULT",
            activity.contains("android.intent.category.DEFAULT"),
        )
    }
}
