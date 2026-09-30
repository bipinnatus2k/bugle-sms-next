package dev.bipinnatus.messaging.core.domain

/**
 * 部件(Part):消息的组成单元——一段文本,或一个附件(图片/视频/音频/名片)。
 * 一条消息可含多个部件。
 *
 * Phase 1 骨架:字段取自旧 `MessagePartData`
 * (`src/com/android/messaging/datamodel/data/MessagePartData.java`,下称 MessagePartData.java)
 * 的内存字段(104-110 行)与 `parts` 表列(DatabaseHelper.PartColumns)。单件限制
 * (singlePartOnly,名片部件)等留待后续票按需补充。
 *
 * @property id          部件标识。旧 `mPartId`(MessagePartData.java:104)/ 列 `parts._id`。
 * @property messageId   所属消息。旧 `mMessageId`(:105)/ 列 `message_id`。
 * @property text        文本内容(仅文本部件)。旧 `mText`(:106)/ 列 `text`。
 * @property contentType MIME 类型。旧 `mContentType`(:108)/ 列 `content_type`
 *                       (文本部件旧取 ContentType.TEXT_PLAIN,MessagePartData.java:128)。
 * @property uri         附件内容地址。旧 `mContentUri`(:107,内存态为 Uri)/ 列 `uri`;
 *                       此处直接以字符串承载,文本部件为 null。
 * @property width       附件(图片/视频)宽度,像素;null 表示未指定。旧 `mWidth`(:109)/
 *                       列 `width`;旧哨兵 UNSPECIFIED_SIZE = -1(MessagePartData.java:56,
 *                       MessagingContentProvider.java:142),此处以 null 表达,见迁移报告存疑点。
 * @property height      附件(图片/视频)高度,像素;null 表示未指定。旧 `mHeight`(:110)/
 *                       列 `height`,哨兵同 [width]。
 */
data class Part(
    val id: String,
    val messageId: String,
    val text: String? = null,
    val contentType: String? = null,
    val uri: String? = null,
    val width: Int? = null,
    val height: Int? = null,
)
