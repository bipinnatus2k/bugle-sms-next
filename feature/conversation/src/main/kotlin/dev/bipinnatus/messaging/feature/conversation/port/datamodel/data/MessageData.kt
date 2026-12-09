package dev.bipinnatus.messaging.feature.conversation.port.datamodel.data

import dev.bipinnatus.messaging.core.domain.MessageState

/**
 * 移植兼容:上游 `MessageData.BUGLE_STATUS_*`(AOSP legacy 状态码)。
 *
 * 数值不重复定义:**直接取自本仓 `:core:domain` 的 [MessageState]**(该枚举已按 1:1
 * 收录旧码 1-9 / 100-107,来源 `MessageData.java:121-143`)。只有旧码 0(UNKNOWN,
 * 不在 MessageState 的生命周期枚举里)在本对象内定义。
 */
internal object MessageData {
    const val BUGLE_STATUS_UNKNOWN = 0

    val BUGLE_STATUS_OUTGOING_COMPLETE = MessageState.OUTGOING_COMPLETE.legacyValue
    val BUGLE_STATUS_OUTGOING_DELIVERED = MessageState.OUTGOING_DELIVERED.legacyValue
    val BUGLE_STATUS_OUTGOING_DRAFT = MessageState.OUTGOING_DRAFT.legacyValue
    val BUGLE_STATUS_OUTGOING_YET_TO_SEND = MessageState.OUTGOING_YET_TO_SEND.legacyValue
    val BUGLE_STATUS_OUTGOING_SENDING = MessageState.OUTGOING_SENDING.legacyValue
    val BUGLE_STATUS_OUTGOING_RESENDING = MessageState.OUTGOING_RESENDING.legacyValue
    val BUGLE_STATUS_OUTGOING_AWAITING_RETRY = MessageState.OUTGOING_AWAITING_RETRY.legacyValue
    val BUGLE_STATUS_OUTGOING_FAILED = MessageState.OUTGOING_FAILED.legacyValue
    val BUGLE_STATUS_OUTGOING_FAILED_EMERGENCY_NUMBER =
        MessageState.OUTGOING_FAILED_EMERGENCY_NUMBER.legacyValue

    val BUGLE_STATUS_INCOMING_COMPLETE = MessageState.INCOMING_COMPLETE.legacyValue
    val BUGLE_STATUS_INCOMING_YET_TO_MANUAL_DOWNLOAD =
        MessageState.INCOMING_YET_TO_MANUAL_DOWNLOAD.legacyValue
    val BUGLE_STATUS_INCOMING_RETRYING_MANUAL_DOWNLOAD =
        MessageState.INCOMING_RETRYING_MANUAL_DOWNLOAD.legacyValue
    val BUGLE_STATUS_INCOMING_MANUAL_DOWNLOADING =
        MessageState.INCOMING_MANUAL_DOWNLOADING.legacyValue
    val BUGLE_STATUS_INCOMING_RETRYING_AUTO_DOWNLOAD =
        MessageState.INCOMING_RETRYING_AUTO_DOWNLOAD.legacyValue
    val BUGLE_STATUS_INCOMING_AUTO_DOWNLOADING =
        MessageState.INCOMING_AUTO_DOWNLOADING.legacyValue
    val BUGLE_STATUS_INCOMING_DOWNLOAD_FAILED =
        MessageState.INCOMING_DOWNLOAD_FAILED.legacyValue
    val BUGLE_STATUS_INCOMING_EXPIRED_OR_NOT_AVAILABLE =
        MessageState.INCOMING_EXPIRED_OR_NOT_AVAILABLE.legacyValue
}
