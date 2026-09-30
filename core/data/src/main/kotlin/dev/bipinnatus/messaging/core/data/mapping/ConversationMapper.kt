package dev.bipinnatus.messaging.core.data.mapping

import dev.bipinnatus.messaging.core.data.entity.ConversationEntity
import dev.bipinnatus.messaging.core.domain.Conversation

/**
 * ConversationEntity(conversations 行)↔ core/domain [Conversation] 的映射(phase-2 X1)。
 *
 * W2 的 [Conversation] 取自**去规范化列表视图**所绑定的列;其中 `read`(isRead)只存在于
 * conversation_list_view 的 JOIN 投影(views 侧),不在 conversations 表上——因此从表行
 * 映射时 isRead 不可表达(见 toConversation 的 TODO)。归档/排序/摘要等表列按 W2 字段表
 * 直接对映。
 */

// W2 存疑点 7 同族:thread_id 的"无"哨兵(BugleDatabaseOperations.getThreadId 对
// 查不到/NULL 返回 -1;-1 亦为 ParticipantData 侧无效订阅的通用哨兵)。
private const val SMS_THREAD_ID_NONE: Long = -1L

/**
 * conversations 行 → [Conversation]。
 *
 * `isRead` 恒为 false 并带 TODO:该值来自 conversation_list_view 的 `read` 投影
 * (messages JOIN),**表行不可表达**——不引入猜测值;列表语义接入(X3 的列表 DAO)
 * 必须改走视图投影,不得沿用本映射的 false。
 */
fun ConversationEntity.toConversation(): Conversation = Conversation(
    id = id.toString(),
    // W2:旧 -1/NULL = 无 → null;DDL 的 DEFAULT(0) 占位同样视作"未解析"(0 不是合法
    // Telephony thread id),照 W2 getThreadId 锚点一并折为 null。
    threadId = smsThreadId?.takeIf { it != SMS_THREAD_ID_NONE && it != 0L },
    snippetText = snippetText,
    previewUri = previewUri,
    previewContentType = previewContentType,
    timestamp = sortTimestamp ?: 0L,
    // TODO(W2 存疑点清单/本票报告登记):isRead 依赖视图 JOIN,表行不可表达;
    // 此处 false 仅是占位,列表读路径(X3)须改用 conversation_list_view。
    isRead = false,
    // 0/1,NULL 与 0 同为未归档。
    archived = archiveStatus == 1,
    selfId = currentSelfId,
)

/**
 * [Conversation] → conversations 行(写入用)。
 *
 * 与其余写映射器一致:领域 id 无法还原为行 id 时返回 null 拒绝——不落 `0L` 兜底,
 * autoGenerate 下 0 会让更新意图静默变成新插入。
 *
 * 仅回写领域可表达列;其余列(草稿组、参与者派生组、last_read_timestamp、
 * sms_service_center 等)保持 NULL/默认,由旧语义的对应写入路径(Action)继续负责。
 * isRead 无对应表列,不可写(与 toConversation 的 TODO 对称)。
 */
fun Conversation.toConversationEntity(): ConversationEntity? {
    val rowId = id.toLongOrNull() ?: return null
    return ConversationEntity(
        id = rowId,
        // 写侧不把 null 冒充为 -1/0 哨兵:NULL 与哨兵在旧读取路径等价
        // (getThreadId 对 NULL 与查不到均返回 -1),写 NULL 不制造假 thread id。
        smsThreadId = threadId,
        snippetText = snippetText,
        previewUri = previewUri,
        previewContentType = previewContentType,
        sortTimestamp = timestamp,
        archiveStatus = if (archived) 1 else 0,
        currentSelfId = selfId,
    )
}
