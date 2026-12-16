package dev.bipinnatus.messaging.arch.model

/** Receive routing policy derived from the user role (secondary users are notify-only). */
enum class ReceivePolicy { STORE_AND_NOTIFY, NOTIFY_ONLY }

fun PlatformSnapshot.receivePolicy(): ReceivePolicy =
    if (userRole == UserRole.SECONDARY) ReceivePolicy.NOTIFY_ONLY else ReceivePolicy.STORE_AND_NOTIFY

/** Outgoing mutations require primary user, default SMS role and SEND_SMS permission. */
fun PlatformSnapshot.canMutateMessages(): Boolean =
    isPrimaryUser && isDefaultSmsApp && permissions.smsSend

/** Incoming ingestion requires primary user and RECEIVE_SMS permission. */
fun PlatformSnapshot.canReceiveMessages(): Boolean = isPrimaryUser && permissions.smsReceive
