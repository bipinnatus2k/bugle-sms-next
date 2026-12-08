package dev.bipinnatus.messaging.core.rcs.contract

/** Wire constants shared by the Messaging app and the optional RCS Provider APK. */
object RcsContract {
    /**
     * Contract version this APK implements. Bumped whenever a method is **appended** to
     * [IRcsProvider] or [IRcsProviderCallback]; never for a reorder or a signature change
     * (those are breaking and are rejected at bind). Handshake capability is the
     * `min` of the two sides' versions, so an older Provider simply yields fewer features.
     */
    const val VERSION = 2

    const val ACTION_BIND_RCS_PROVIDER = "dev.bipinnatus.messaging.rcs.action.BIND_RCS_PROVIDER"
    const val PERMISSION_BIND_RCS_PROVIDER = "dev.bipinnatus.messaging.rcs.permission.BIND_RCS_PROVIDER"

    /** Restricted (signature-permission) entry point to the Provider's diagnostics screen. */
    const val ACTION_PROVIDER_SETTINGS = "dev.bipinnatus.messaging.rcs.action.PROVIDER_SETTINGS"

    /** applicationId of the one app allowed to bind the Provider (same-signature trust model). */
    const val MAIN_APP_PACKAGE = "dev.bipinnatus.messaging"

    /** applicationId of the Provider APK; the main app's package receiver filters on it. */
    const val PROVIDER_PACKAGE = "dev.bipinnatus.messaging.rcs.provider"

    /**
     * Package allowlist enforced by the Provider before a token is issued. Keep it a
     * closed set: adding a package is a trust decision, not a configuration knob.
     */
    val MAIN_APP_PACKAGES: Set<String> = setOf(MAIN_APP_PACKAGE)

    const val FEATURE_TEXT = 1

    const val LINE_INELIGIBLE = 0
    const val LINE_ELIGIBLE = 1
    const val LINE_MAYBE = 2
    const val LINE_UNKNOWN = -1

    const val REG_UNREGISTERED = 0
    const val REG_REGISTERING = 1
    const val REG_REGISTERED = 2
    const val REG_FAILED = 3

    const val PROV_NOT_PROVISIONED = 0
    const val PROV_IN_PROGRESS = 1
    const val PROV_WAITING_FOR_OTP = 2
    const val PROV_CONFIGURED = 3
    const val PROV_DISABLED_BY_CARRIER = 4

    const val STATUS_SENT = 1
    const val STATUS_DELIVERED = 2
    const val STATUS_DISPLAYED = 3
    const val STATUS_FAILED = 4

    const val REASON_OK = 0
    const val REASON_NOT_ATTACHED = 1
    const val REASON_NOT_REGISTERED = 2
    const val REASON_INTERNAL_ERROR = 3

    /** u12/04: destination-level rejection (learned capability cache). */
    const val REASON_UNSUPPORTED = 4

    /** u12/06: the Provider rejected an OTP (retryable; reason carries readable text). */
    const val REASON_INVALID_OTP = 5
}
