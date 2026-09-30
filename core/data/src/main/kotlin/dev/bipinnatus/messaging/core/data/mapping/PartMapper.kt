package dev.bipinnatus.messaging.core.data.mapping

import dev.bipinnatus.messaging.core.data.entity.PartEntity
import dev.bipinnatus.messaging.core.domain.Part

/**
 * PartEntity(parts 行)↔ core/domain [Part] 的映射(phase-2 X1)。
 *
 * W2 存疑点 7:width/height 哨兵 UNSPECIFIED_SIZE = -1(MessagingContentProvider.java:142)
 * ↔ null 的双向改写(读侧哨兵→null,写侧 null→哨兵;旧列 DEFAULT(-1),不得直写 NULL)。
 * 消息↔部件的聚合关系(存疑点 6)不在本映射范围。
 */
private const val SIZE_UNSPECIFIED: Int = -1

/** 部件行 → [Part];行 id/message_id 不可解析时返回 null。 */
fun PartEntity.toPart(): Part? {
    val rowId = id.toString().toLongOrNull() ?: return null
    val msgId = messageId?.toString() ?: return null

    return Part(
        id = rowId.toString(),
        messageId = msgId,
        text = text,
        contentType = contentType,
        uri = uri,
        // 哨兵 -1 → null(读侧)。
        width = width?.takeUnless { it == SIZE_UNSPECIFIED },
        height = height?.takeUnless { it == SIZE_UNSPECIFIED },
    )
}

/**
 * [Part] → parts 行(写入用);id/message_id/conversationId 不可解析返回 null。
 *
 * `conversationId` 由调用方显式传入:parts.conversation_id 是全表唯一 NOT NULL 列,而
 * 领域 [Part] 按 W2 裁决不携带该冗余列(去规范化副本,由触发器/写入路径维护)——
 * 映射器绝不伪造该值,缺上下文即拒绝映射。
 */
fun Part.toPartEntity(conversationId: Long): PartEntity? {
    val rowId = id.toLongOrNull() ?: return null
    val msgId = messageId.toLongOrNull() ?: return null
    if (conversationId <= 0L) return null

    return PartEntity(
        id = rowId,
        messageId = msgId,
        text = text,
        contentType = contentType,
        uri = uri,
        // null → -1 哨兵还原(写侧)。
        width = width ?: SIZE_UNSPECIFIED,
        height = height ?: SIZE_UNSPECIFIED,
        conversationId = conversationId,
    )
}
