package dev.bipinnatus.messaging.core.rcs.contract

/** Wire constants shared by the Messaging app and the optional RCS Provider APK. */
object RcsContract {
    const val VERSION = 1

    const val ACTION_BIND_RCS_PROVIDER = "dev.bipinnatus.messaging.rcs.action.BIND_RCS_PROVIDER"
    const val PERMISSION_BIND_RCS_PROVIDER = "dev.bipinnatus.messaging.rcs.permission.BIND_RCS_PROVIDER"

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
}
