package dev.bipinnatus.messaging.rcs.provider

import android.app.Activity
import android.os.Bundle
import android.widget.LinearLayout
import android.widget.TextView
import dev.bipinnatus.messaging.core.rcs.contract.RcsContract

/**
 * Diagnostics/settings surface of the Provider APK (ticket 06). The main app only navigates
 * here through the restricted `ACTION_PROVIDER_SETTINGS` intent — provisioning details,
 * OTP entry and ToS live on this side of the seam. The real status/ToS/diagnostics content
 * grows in tickets 07/08; today it reports the contract version and the engine variant.
 */
class ProviderSettingsActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(PADDING, PADDING * 2, PADDING, PADDING)
        }
        content.addView(
            TextView(this).apply {
                text = getString(R.string.rcs_provider_name)
                textSize = TITLE_SP
            },
        )
        content.addView(
            TextView(this).apply {
                text = getString(R.string.provider_status_line, RcsContract.VERSION)
            },
        )
        setContentView(content)
    }

    private companion object {
        const val PADDING = 48
        const val TITLE_SP = 20f
    }
}
