package dev.bipinnatus.messaging.feature.conversation.port.datamodel.data

import android.net.Uri

/**
 * 移植兼容 DTO:上游 `ConversationMessageData` 在本仓的最小等价物。
 *
 * 上游是 AOSP legacy 行对象(1,049 行 Java,依赖 DatabaseHelper / MmsUtils /
 * MediaScratchFileProvider 等深链),不能整类搬进 feature 模块。这里只保留
 * 上游 UI / mapper 读取的成员(见 `ConversationMessageUiModelMapper` 与
 * `ConversationMessagesWindow`),由适配层从本仓 `Message` / `Participant` 装配。
 */
internal data class ConversationMessageData(
    val messageId: String,
    val conversationId: String,
    val participantId: String? = null,
    val selfParticipantId: String? = null,
    val text: String? = null,
    val parts: List<MessagePartData>? = null,
    val sentTimeStamp: Long = 0L,
    val receivedTimeStamp: Long = 0L,
    val status: Int = MessageData.BUGLE_STATUS_UNKNOWN,
    val isIncoming: Boolean = false,
    val isSms: Boolean = false,
    val isMms: Boolean = false,
    val isMmsNotification: Boolean = false,
    val senderDisplayName: String? = null,
    val senderProfilePhotoUri: Uri? = null,
    val senderContactId: Long = -1L,
    val senderContactLookupKey: String? = null,
    val senderNormalizedDestination: String? = null,
    val canClusterWithPreviousMessage: Boolean = false,
    val canClusterWithNextMessage: Boolean = false,
    val canCopyMessageToClipboard: Boolean = false,
    val canForwardMessage: Boolean = false,
    val showDownloadMessage: Boolean = false,
    val showResendMessage: Boolean = false,
    val smsMessageSize: Int = 0,
    val mmsExpiry: Long = 0L,
    val mmsSubject: String? = null,
)
