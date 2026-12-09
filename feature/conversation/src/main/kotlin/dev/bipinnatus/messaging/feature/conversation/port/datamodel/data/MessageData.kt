package dev.bipinnatus.messaging.feature.conversation.port.datamodel.data

/**
 * 移植兼容常量:上游 `MessageData.BUGLE_STATUS_*`(AOSP legacy 状态码)。
 *
 * 数值与 `MessageData.java` 逐条对齐;上游 mapper / 委托按这些常量分支,
 * 本仓 `MessageState` 在适配层映射到同一组数值。
 */
internal object MessageData {
    const val BUGLE_STATUS_UNKNOWN = 0

    const val BUGLE_STATUS_OUTGOING_COMPLETE = 1
    const val BUGLE_STATUS_OUTGOING_DELIVERED = 2
    const val BUGLE_STATUS_OUTGOING_DRAFT = 3
    const val BUGLE_STATUS_OUTGOING_YET_TO_SEND = 4
    const val BUGLE_STATUS_OUTGOING_SENDING = 5
    const val BUGLE_STATUS_OUTGOING_RESENDING = 6
    const val BUGLE_STATUS_OUTGOING_AWAITING_RETRY = 7
    const val BUGLE_STATUS_OUTGOING_FAILED = 8
    const val BUGLE_STATUS_OUTGOING_FAILED_EMERGENCY_NUMBER = 9

    const val BUGLE_STATUS_INCOMING_COMPLETE = 100
    const val BUGLE_STATUS_INCOMING_YET_TO_MANUAL_DOWNLOAD = 101
    const val BUGLE_STATUS_INCOMING_RETRYING_MANUAL_DOWNLOAD = 102
    const val BUGLE_STATUS_INCOMING_MANUAL_DOWNLOADING = 103
    const val BUGLE_STATUS_INCOMING_RETRYING_AUTO_DOWNLOAD = 104
    const val BUGLE_STATUS_INCOMING_AUTO_DOWNLOADING = 105
    const val BUGLE_STATUS_INCOMING_DOWNLOAD_FAILED = 106
    const val BUGLE_STATUS_INCOMING_EXPIRED_OR_NOT_AVAILABLE = 107
}
