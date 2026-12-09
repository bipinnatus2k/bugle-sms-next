package dev.bipinnatus.messaging.core.domain

/**
 * 消息(Message):一条已收或待收/已发或待发的短信或彩信记录。
 *
 * Phase 1 骨架:仅保留领域语义必需的字段,每个字段对应旧 `MessageData`
 * (`src/com/android/messaging/datamodel/data/MessageData.java`,下称 MessageData.java)
 * 的同名内存字段与旧库 `messages` 表列(DatabaseHelper.MessageColumns,列名以 KDoc 标注)。
 * 彩信专有列(mms_subject/mms_transaction_id/mms_content_location/mms_expiry)、
 * raw_telephony_status、sms_priority/sms_message_size 等留待后续票按需补充。
 *
 * @property id                 消息标识。旧 `mMessageId`(MessageData.java:93)/ 列 `messages._id`。
 * @property conversationId     所属会话。旧 `mConversationId`(:94)/ 列 `conversation_id`。
 * @property senderParticipantId 发送方参与者(Participant)标识:收到的消息=对方,发出的消息=self。
 *                              旧 `mParticipantId`(:95)/ 列 `sender_id`(MessageColumns.SENDER_PARTICIPANT_ID)。
 * @property selfId             本机发送/接收所用的订阅身份(Self)对应的参与者标识。
 *                              旧 `mSelfId`(:96)/ 列 `self_id`(MessageColumns.SELF_PARTICIPANT_ID)。
 * @property state              消息状态,见 [MessageState]。旧 `mStatus`(:110)/ 列 `message_status`。
 * @property protocol           承载协议,见 [Protocol]。旧 `mProtocol`(:101)/ 列 `message_protocol`。
 *                              注意:旧草稿以 PROTOCOL_UNKNOWN(-1)入库(MessageData.java:219),
 *                              本骨架暂以非空表达,见迁移报告存疑点。
 * @property text               文本内容(取自文本部件[Part.text];彩信可与其他附件部件并存)。
 *                              旧实现无此列,文本存于 `parts.text`(DatabaseHelper.PartColumns.TEXT);
 *                              此处为单值实用聚合,见迁移报告存疑点。
 * @property sentTimestamp      发送方发出时刻(毫秒)。旧 `mSentTimestamp`(:97)/ 列 `sent_timestamp`。
 * @property receivedTimestamp  本机收到/创建时刻(毫秒)。旧 `mReceivedTimestamp`(:98)/ 列 `received_timestamp`。
 * @property seen               用户是否已在通知层看过。旧 `mSeen`(:99)/ 列 `seen`。
 * @property read               用户是否已在会话层读过。旧 `mRead`(:100)/ 列 `read`。
 * @property smsMessageUri      短信在 Telephony Provider(`content://sms`)的行地址,跨应用互操作锚点。
 *                              旧 `mSmsMessageUri`(:102)/ 列 `sms_message_uri`;彩信为 null。
 * @property retryStartTimestamp 进入重试等待的时刻(待处理队列退避窗口的起点)。
 *                              旧 `mRetryStartTimestamp`(:112)/ 列 `retry_start_timestamp`;
 *                              旧列以 0 表示未处于重试等待,此处以 null 表达,见迁移报告存疑点。
 */
data class Message(
    val id: String,
    val conversationId: String,
    val senderParticipantId: String?,
    val selfId: String?,
    val state: MessageState,
    val protocol: Protocol,
    val text: String?,
    val sentTimestamp: Long,
    val receivedTimestamp: Long,
    val seen: Boolean = false,
    val read: Boolean = false,
    val smsMessageUri: String? = null,
    val retryStartTimestamp: Long? = null,
    /** 媒体附件(S3a:parts 表的非文本部件;图片/视频/音频/其他 uri+类型)。 */
    val attachments: List<MessageAttachment> = emptyList(),
    /**
     * 彩信主题(旧 `messages.mms_subject`)。会话页移植(messages/metadata)读取上游
     * `mmsSubject`;SMS 为 null。
     */
    val mmsSubject: String? = null,
    /** 彩信大小字节数(旧 `messages.sms_message_size`;上游 MmsDownload 展示用)。 */
    val mmsSizeBytes: Long? = null,
    /** 彩信过期时刻(旧 `messages.mms_expiry`,0 = 无过期语义 → 此处 null)。 */
    val mmsExpiry: Long? = null,
)

/**
 * 消息媒体部件(parts 表非文本行的投影;uri 指向 MediaScratchFileProvider 或 MmsFileProvider)。
 *
 * S3a 只带 uri+类型;会话页移植(13 票)补齐上游 mapper 需要的部件标识与像素尺寸。
 */
data class MessageAttachment(
    val uri: String,
    val contentType: String,
    /** 部件行 id(旧 `parts._id`,上游 `partId`)。 */
    val partId: String? = null,
    /** 图片/视频宽度(旧 `parts.width`,-1 哨兵 → null)。 */
    val width: Int? = null,
    /** 图片/视频高度(旧 `parts.height`,-1 哨兵 → null)。 */
    val height: Int? = null,
)
