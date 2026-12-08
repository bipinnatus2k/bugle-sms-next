package dev.bipinnatus.messaging.core.rcs.contract

import android.content.pm.PackageInfo
import android.content.pm.Signature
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
class RcsCallerVerifierTest {

    private val application = RuntimeEnvironment.getApplication()
    private val packageManager = application.packageManager
    private val shadowPackageManager: ShadowPackageManager = shadowOf(packageManager)
    private val verifier = RcsCallerVerifier(
        packageManager = packageManager,
        ownPackageName = PROVIDER_PACKAGE,
    )

    @Test
    fun verify_allowsAllowlistedPermissionedSameSignatureCaller() {
        installPackage(PROVIDER_PACKAGE, OWN_SIGNATURE)
        installCaller(
            packageName = MAIN_APP,
            grantedPermission = true,
            signature = OWN_SIGNATURE,
        )

        assertEquals(RcsCallerVerdict.Allowed(MAIN_APP), verifier.verify(CALLER_UID))
    }

    @Test
    fun verify_deniesWhenBindPermissionIsMissing() {
        installPackage(PROVIDER_PACKAGE, OWN_SIGNATURE)
        installCaller(
            packageName = MAIN_APP,
            grantedPermission = false,
            signature = OWN_SIGNATURE,
        )

        assertEquals(
            RcsCallerVerdict.Denied(RcsCallerDenial.PERMISSION_MISSING),
            verifier.verify(CALLER_UID),
        )
    }

    @Test
    fun verify_deniesWhenPackageIsNotAllowlisted() {
        installPackage(PROVIDER_PACKAGE, OWN_SIGNATURE)
        installCaller(
            packageName = "com.example.evil",
            grantedPermission = true,
            signature = OWN_SIGNATURE,
        )

        assertEquals(
            RcsCallerVerdict.Denied(RcsCallerDenial.PACKAGE_NOT_ALLOWED),
            verifier.verify(CALLER_UID),
        )
    }

    @Test
    fun verify_deniesWhenSignatureDiffers() {
        installPackage(PROVIDER_PACKAGE, OWN_SIGNATURE)
        installCaller(
            packageName = MAIN_APP,
            grantedPermission = true,
            signature = FOREIGN_SIGNATURE,
        )

        assertEquals(
            RcsCallerVerdict.Denied(RcsCallerDenial.SIGNATURE_MISMATCH),
            verifier.verify(CALLER_UID),
        )
    }

    @Test
    fun verify_deniesUnknownUid() {
        installPackage(PROVIDER_PACKAGE, OWN_SIGNATURE)
        assertEquals(
            RcsCallerVerdict.Denied(RcsCallerDenial.PACKAGE_NOT_ALLOWED),
            verifier.verify(424242),
        )
    }

    private fun installPackage(packageName: String, signature: ByteArray) {
        shadowPackageManager.installPackage(
            PackageInfo().apply {
                this.packageName = packageName
                @Suppress("DEPRECATION")
                this.signatures = arrayOf(Signature(signature))
            },
        )
    }

    private fun installCaller(
        packageName: String,
        grantedPermission: Boolean,
        signature: ByteArray,
    ) {
        shadowPackageManager.installPackage(
            PackageInfo().apply {
                this.packageName = packageName
                @Suppress("DEPRECATION")
                this.signatures = arrayOf(Signature(signature))
                requestedPermissions = arrayOf(RcsContract.PERMISSION_BIND_RCS_PROVIDER)
                requestedPermissionsFlags = intArrayOf(
                    if (grantedPermission) PackageInfo.REQUESTED_PERMISSION_GRANTED else 0,
                )
            },
        )
        shadowPackageManager.setPackagesForUid(CALLER_UID, packageName)
    }

    private companion object {
        const val PROVIDER_PACKAGE = "dev.bipinnatus.messaging.rcs.provider"
        const val MAIN_APP = RcsContract.MAIN_APP_PACKAGE
        const val CALLER_UID = 10_123
        val OWN_SIGNATURE = "provider-signing-cert".toByteArray()
        val FOREIGN_SIGNATURE = "foreign-signing-cert".toByteArray()
    }
}
