package dev.bipinnatus.messaging.core.domain

/**
 * 会话(Conversation):与一个或多个参与者之间的消息线程,是列表与消息流的组织单元。
 *
 * Phase 1 骨架:字段取自旧列表去规范化视图 `ConversationListItemData`
 * (`src/com/android/messaging/datamodel/data/ConversationListItemData.java`,下称
 * ConversationListItemData.java)绑定的列与 `conversations` 表列
 * (DatabaseHelper.ConversationColumns);名称/头像等展示派生字段(旧 `mName`/`mIcon`,
 * 由参与者计算)不进领域实体。会话的参与者集合、消息流属于聚合其余部分,后续票再引入。
 *
 * @property id                  会话标识。旧 `mConversationId`(ConversationListItemData.java:43,
 *                               bind :78)/ 列 `conversations._id`。
 * @property threadId            Telephony Provider 的线程标识(仅指 `content://sms|mms` 的 thread id,
 *                               见 CONTEXT.md)。列 `sms_thread_id`,按需经
 *                               BugleDatabaseOperations.getThreadId(:277,查不到或列为 NULL 时返回 -1)
 *                               解析;null 表示尚未解析或不存在。
 * @property snippetText         最新一条消息的摘要文本。旧 `mSnippetText`(:48)/ 列 `snippet_text`。
 * @property previewUri          最新一条彩信附件预览地址。旧 `mPreviewUri`(:49,存字符串)/
 *                               列 `preview_uri`;此处直接以字符串承载。
 * @property previewContentType  预览附件的 MIME 类型。旧 `mPreviewContentType`(:50)/
 *                               列 `preview_content_type`。
 * @property timestamp           列表排序时刻(毫秒)。旧 `mTimestamp`(:47)/ 列 `sort_timestamp`
 *                               (INDEX_SORT_TIMESTAMP,ConversationListItemData.java:421;bind :82)。
 * @property isRead              会话内是否全部已读。旧 `mIsRead`(:46)/ 列 `read`(bind :83)。
 * @property archived            是否已归档。旧 `mIsArchived`(:63)/ 列 `archive_status`
 *                               (0/1,bind :112)。
 * @property selfId              该会话当前使用的订阅身份(Self)参与者标识。
 *                               旧 `mSelfId`(:54)/ 列 `current_self_id`。
 */
data class Conversation(
    val id: String,
    val threadId: Long? = null,
    val snippetText: String? = null,
    val previewUri: String? = null,
    val previewContentType: String? = null,
    val timestamp: Long = 0L,
    val isRead: Boolean = false,
    val archived: Boolean = false,
    val selfId: String? = null,
)
