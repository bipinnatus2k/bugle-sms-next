package dev.bipinnatus.messaging.core.data.mapping

import dev.bipinnatus.messaging.core.data.view.ConversationListView
import dev.bipinnatus.messaging.core.domain.Conversation

/**
 * conversation_list_view 行 → core/domain [Conversation](phase-2 X3)。
 *
 * 列表读路径必须走视图(ConversationMapper.toConversation 的 TODO 正是为此):
 * `read` 列来自视图对 messages 的 JOIN 投影(ConversationListItemData.java:284-285),
 * 是 W2 存疑点清单里"表行不可表达"的正规解法。本函数是 [ConversationMapper.kt] 的
 * 补集,不改动 X1 产物(票面约束:实体/映射器只复用不修改)。
 */

/** 视图行 → [Conversation];`_id` 为 NULL 的行不可入域(理论不发生,防御性返回 null)。 */
fun ConversationListView.toConversation(): Conversation? {
    val rowId: Long = id ?: return null

    return Conversation(
        id = rowId.toString(),
        // 视图未投影 sms_thread_id(ConversationListItemData.java:337-351 的投影清单里
        // 没有该列),列表场景也用不到;需要 threadId 的调用方按需经会话详情读取。
        threadId = null,
        snippetText = snippetText,
        previewUri = previewUri,
        previewContentType = previewContentType,
        // bind :82(cursor.getLong(INDEX_SORT_TIMESTAMP));视图列可空 → 0 兜底与
        // ConversationMapper 同约定(NULL 与 DDL DEFAULT(0) 在读取路径无别)。
        timestamp = sortTimestamp ?: 0L,
        // bind :83(cursor.getInt(INDEX_READ) == 1);来源即视图 JOIN 投影的 messages.read。
        isRead = read == 1,
        // bind :112(cursor.getInt(INDEX_ARCHIVE_STATUS) == 1);0/1,NULL 与 0 同未归档。
        archived = archiveStatus == 1,
        // bind :91(cursor.getString(INDEX_SELF_ID))。
        selfId = currentSelfId,
    )
}
