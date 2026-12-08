package com.android.messaging

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * u12/02 hard gate: the main app must never request a privileged RCS/telephony permission.
 * The Provider APK exists precisely because AKA needs `MODIFY_PHONE_STATE` and friends;
 * leaking any of them into the main app manifest invalidates the whole split (ticket 05/08
 * rely on this gate too).
 */
class RcsPermissionGateTest {

    @Test
    fun mainManifest_requestsNoPrivilegedRcsPermissions() {
        val manifest = File("../AndroidManifest.xml").readText()

        FORBIDDEN_PERMISSIONS.forEach { permission ->
            assertFalse(
                "main-app manifest must not request $permission (Provider-only)",
                manifest.contains(permission),
            )
        }

        val rcsPermissions = manifest.lineSequence()
            .filter { it.contains("<uses-permission") }
            .filter { it.contains("rcs", ignoreCase = true) }
            .toList()
        assertTrue(
            "main-app manifest must not request RCS-specific permissions: $rcsPermissions",
            rcsPermissions.isEmpty(),
        )
    }

    private companion object {
        val FORBIDDEN_PERMISSIONS = listOf(
            "android.permission.READ_PRIVILEGED_PHONE_STATE",
            "android.permission.MODIFY_PHONE_STATE",
            "android.permission.PERFORM_IMS_SINGLE_REGISTRATION",
            "android.permission.ACCESS_RCS",
        )
    }
}
