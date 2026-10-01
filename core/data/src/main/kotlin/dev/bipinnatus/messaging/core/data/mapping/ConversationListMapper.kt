package dev.bipinnatus.messaging.core.data.mapping

import dev.bipinnatus.messaging.core.data.view.ConversationListView
import dev.bipinnatus.messaging.core.domain.Conversation
import dev.bipinnatus.messaging.core.domain.ConversationListItem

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

/**
 * 视图行 → core/domain [ConversationListItem](phase-5 U1):列表全投影映射,逐列对照
 * 旧 `ConversationListItemData.bind`(ConversationListItemData.java:77-118,括号内 bind
 * 行号)。可空列按旧 `cursor.getXxx` 的 NULL 兜底(getInt→0 / getLong→0 / getString→null);
 * 布尔列 = `== 1`。派生属性(isGroup/snippetSenderName/isFailed/displaySnippet)在
 * [ConversationListItem] 内联复刻,此处不做二次加工。
 *
 * 投影里唯一不映射的列:`message_id`(INDEX_MESSAGE_ID = 20)——旧 bind 也从不读它
 * (ConversationListItemData.java:78-117 无对应字段),原样保持。
 */
fun ConversationListView.toConversationListItem(): ConversationListItem? {
    val rowId: Long = id ?: return null

    return ConversationListItem(
        id = rowId.toString(),          // bind :78
        name = name,                    // bind :79
        icon = icon,                    // bind :80
        snippetText = snippetText,      // bind :81
        timestamp = sortTimestamp ?: 0L, // bind :82
        isRead = read == 1,             // bind :83
        // bind :84-85:旧码 TextUtils.isEmpty(previewUriString) 才置 null,空串与
        // NULL 同为"无预览",等价实现。
        previewUri = previewUri?.takeIf { it.isNotEmpty() },
        previewContentType = previewContentType, // bind :86
        // bind :87:cursor.getLong 的 NULL→0 兜底照旧(遗留差异在旧码同样存在)。
        participantContactId = participantContactId ?: 0L,
        participantLookupKey = participantLookupKey, // bind :88
        // bind :89-90;视图字段名即 ConversationListView.participantNormalizedDestination。
        otherParticipantNormalizedDestination = participantNormalizedDestination,
        selfId = currentSelfId,         // bind :91
        participantCount = participantCount ?: 0, // bind :92
        includeEmailAddress = includeEmailAddress == 1, // bind :93
        messageStatus = messageStatus ?: 0,       // bind :94
        messageRawTelephonyStatus = messageRawTelephonyStatus ?: 0, // bind :95
        showDraft = showDraft == 1,     // bind :97
        draftPreviewUri = draftPreviewUri?.takeIf { it.isNotEmpty() }, // bind :98-100,同 :84
        draftPreviewContentType = draftPreviewContentType, // bind :101
        draftSnippetText = draftSnippetText, // bind :102
        draftSubject = draftSubjectText,     // bind :103
        archived = archiveStatus == 1,  // bind :112
        subject = subjectText,          // bind :113
        snippetSenderFirstName = snippetSenderFirstName, // bind :114
        snippetSenderDisplayDestination = snippetSenderDisplayDestination, // bind :115-116
        isEnterprise = isEnterprise == 1, // bind :117
    )
}
