package dev.bipinnatus.messaging.arch.model

/**
 * Runtime permission snapshot. Permissions are external preconditions (like SIM/radio),
 * evaluated as data instead of being discovered by catching SecurityException.
 */
data class PermissionSnapshot(
    val smsSend: Boolean = true,
    val smsReceive: Boolean = true,
    val smsRead: Boolean = true,
    val contactsRead: Boolean = true,
    val phoneStateRead: Boolean = true,
    val notifications: Boolean = true,
    val camera: Boolean = true,
    val microphone: Boolean = true,
)

/** Single injectable snapshot of every external precondition the app depends on. */
data class PlatformSnapshot(
    val userRole: UserRole = UserRole.PRIMARY,
    val smsRole: SmsRole = SmsRole.DEFAULT_APP,
    val lockState: LockState = LockState.UNLOCKED,
    val activeSims: List<SimIdentity> = emptyList(),
    val radioState: RadioState = RadioState.ON,
    val networkState: NetworkState = NetworkState.CONNECTED,
    val bootId: Long = 1L,
    val permissions: PermissionSnapshot = PermissionSnapshot(),
    /** Conversation currently displayed (used only to suppress notification alerts). */
    val focusedConversationId: Long? = null,
) {
    val isPrimaryUser: Boolean get() = userRole == UserRole.PRIMARY
    val isDefaultSmsApp: Boolean get() = smsRole == SmsRole.DEFAULT_APP
    val isUnlocked: Boolean get() = lockState == LockState.UNLOCKED

    fun simFor(subId: Int): SimIdentity? = activeSims.firstOrNull { it.subId == subId }
}

enum class UserRole { PRIMARY, SECONDARY }
enum class SmsRole { DEFAULT_APP, NOT_DEFAULT }
enum class LockState { UNLOCKED, LOCKED }
enum class RadioState { ON, OFF }
enum class NetworkState { CONNECTED, DISCONNECTED }

/**
 * @property subId system subscription id (can be recycled by the platform across SIM swaps)
 * @property simId stable-ish SIM identity snapshot (ICCID/subscriberId); compared on dispatch.
 */
data class SimIdentity(val subId: Int, val simId: String)

fun interface EngineClock {
    fun nowMillis(): Long
}
