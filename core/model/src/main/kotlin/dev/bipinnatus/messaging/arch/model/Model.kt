package dev.bipinnatus.messaging.arch.model

/** Domain model shared by storage, policy and UI. Pure Kotlin, no Android types. */
data class Participant(
    val id: Long = 0L,
    val address: String,
    val displayName: String? = null,
    val subId: Int = -1,
)

data class Conversation(
    val id: Long,
    val threadId: Long,
    val title: String,
    val snippet: String?,
    val sortTimestamp: Long,
    val archived: Boolean = false,
    val unread: Boolean = false,
)

data class Part(
    val id: Long = 0L,
    val messageId: Long = 0L,
    val text: String? = null,
    val contentType: String = "text/plain",
    val uri: String? = null,
)

enum class MessageProtocol(val code: Int) {
    SMS(0),
    MMS(1),
    ;

    companion object {
        fun fromCode(code: Int): MessageProtocol = entries.firstOrNull { it.code == code } ?: SMS
    }
}

/**
 * Lifecycle states, values kept 1:1 with the legacy Bugle status codes (1..9 / 100..107)
 * so behaviour locked by existing tests stays expressible.
 */
enum class MessageState(val code: Int) {
    OUTGOING_COMPLETE(1),
    OUTGOING_DELIVERED(2),
    OUTGOING_DRAFT(3),
    OUTGOING_YET_TO_SEND(4),
    OUTGOING_SENDING(5),
    OUTGOING_RESENDING(6),
    OUTGOING_AWAITING_RETRY(7),
    OUTGOING_FAILED(8),
    OUTGOING_FAILED_EMERGENCY_NUMBER(9),
    INCOMING_COMPLETE(100),
    INCOMING_YET_TO_MANUAL_DOWNLOAD(101),
    INCOMING_RETRYING_MANUAL_DOWNLOAD(102),
    INCOMING_MANUAL_DOWNLOADING(103),
    INCOMING_RETRYING_AUTO_DOWNLOAD(104),
    INCOMING_AUTO_DOWNLOADING(105),
    INCOMING_DOWNLOAD_FAILED(106),
    INCOMING_EXPIRED_OR_NOT_AVAILABLE(107),
    ;

    val isIncoming: Boolean get() = code >= 100
    val isOutgoing: Boolean get() = !isIncoming
    val isPending: Boolean
        get() = this == OUTGOING_YET_TO_SEND ||
            this == OUTGOING_SENDING ||
            this == OUTGOING_RESENDING ||
            this == OUTGOING_AWAITING_RETRY ||
            this == INCOMING_RETRYING_MANUAL_DOWNLOAD ||
            this == INCOMING_MANUAL_DOWNLOADING ||
            this == INCOMING_RETRYING_AUTO_DOWNLOAD ||
            this == INCOMING_AUTO_DOWNLOADING
    val isFailed: Boolean
        get() = this == OUTGOING_FAILED ||
            this == OUTGOING_FAILED_EMERGENCY_NUMBER ||
            this == INCOMING_DOWNLOAD_FAILED ||
            this == INCOMING_EXPIRED_OR_NOT_AVAILABLE
    val isSentComplete: Boolean get() = this == OUTGOING_COMPLETE || this == OUTGOING_DELIVERED

    companion object {
        fun fromCode(code: Int): MessageState? = entries.firstOrNull { it.code == code }
    }
}

/** Message projection used by UI/policy; storage entities are mapped at the data boundary. */
data class Message(
    val id: Long,
    val conversationId: Long,
    val protocol: MessageProtocol,
    val state: MessageState,
    val read: Boolean,
    val seen: Boolean,
    val receivedAt: Long,
    val sentAt: Long,
    val text: String?,
    val smsMessageUri: String? = null,
    val failureReason: FailureReason? = null,
    val epoch: Int = 0,
    val attemptId: Int = 0,
    val budgetUsed: Int = 0,
    /** Earliest time the queue may attempt this row; future value = scheduled send/backoff. */
    val nextAttemptAt: Long = 0L,
    /** Route snapshot for UI wait hints. */
    val routeSubId: Int = -1,
    val routeSimId: String = "",
) {
    val isIncoming: Boolean get() = state.isIncoming
    val isOutgoing: Boolean get() = state.isOutgoing
}
