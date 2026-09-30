package dev.bipinnatus.messaging.core.domain

/**
 * 草稿(Draft):一个会话里"正在编辑、尚未发送"的消息(phase-2 X3 新增最小领域类型)。
 *
 * **为什么不是 [Message]**:旧草稿行以 `message_protocol = PROTOCOL_UNKNOWN(-1)` 入库
 * (MessageData.java:219,W2 存疑点 1),[Message.protocol] 的三值域无法表达;旧读路径
 * 也从不把草稿当 [Message] 读——草稿列固定走 `draft_parts_view`
 * (DatabaseHelper.java:490-513,WHERE message_status = 3),与消息流
 * (status <> 3,ConversationMessageData.java:770-772)互斥。故独立建模,字段取视图投影:
 *
 * @property conversationId 所属会话(视图列 conversation_id)。
 * @property messageId      草稿消息行 id(视图列 message_id)。null:纯无部件草稿——视图从
 *                          parts 侧投影 message_id,LEFT JOIN 零部件行时该列为 NULL
 *                          (X1 DraftPartsView KDoc 登记的原样保留行为)。
 * @property text           文本部件聚合(多部件按行拼接,同 [Message.text] 的聚合约定;
 *                          无文本部件为 null)。
 * @property attachments    附件部件(非文本部件且 uri 非空,按 uri 去重——旧读路径
 *                          以 content uri 为键收集,BugleDatabaseOperations.java:1379-1385)。
 */
data class Draft(
    val conversationId: String,
    val messageId: String?,
    val text: String? = null,
    val attachments: List<Part> = emptyList(),
)
