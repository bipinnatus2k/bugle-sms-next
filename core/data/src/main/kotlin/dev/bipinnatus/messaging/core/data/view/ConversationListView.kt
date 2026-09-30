package dev.bipinnatus.messaging.core.data.view

import androidx.room.ColumnInfo
import androidx.room.DatabaseView
import dev.bipinnatus.messaging.core.data.db.LegacySchemaSql

/**
 * `conversation_list_view`(phase-2 X1):会话列表的去规范化视图。
 *
 * SELECT 体为 `ConversationListItemData.getConversationListViewSql()`
 * (ConversationListItemData.java:337-350)的**原文**(列别名经 ConversationListViewColumns,
 * 25+2 投影列,双 LEFT JOIN,ORDER BY sort_timestamp DESC)。Room 2.8 的 @DatabaseView.value
 * 只接受 SELECT 体,运行时由 Room 包裹 `CREATE VIEW IF NOT EXISTS \`<名>\` AS ...`;
 * 与旧全文的包装差异由 SchemaParityTest 按"视图名 + SELECT 体字节一致"比对(见
 * [LegacySchemaSql] 类注释与 x1-report)。
 *
 * 字段仅为让 Room 能承载视图列(可空:JOIN 可产生 NULL),不做映射目标。
 */
@DatabaseView(
    viewName = "conversation_list_view",
    value = LegacySchemaSql.CONVERSATION_LIST_VIEW_SELECT,
)
data class ConversationListView(
    @ColumnInfo(name = "_id") val id: Long? = null,
    @ColumnInfo(name = "name") val name: String? = null,
    @ColumnInfo(name = "current_self_id") val currentSelfId: String? = null,
    @ColumnInfo(name = "archive_status") val archiveStatus: Int? = null,
    @ColumnInfo(name = "read") val read: Int? = null,
    @ColumnInfo(name = "icon") val icon: String? = null,
    @ColumnInfo(name = "participant_contact_id") val participantContactId: Long? = null,
    @ColumnInfo(name = "participant_lookup_key") val participantLookupKey: String? = null,
    @ColumnInfo(name = "participant_normalized_destination")
    val participantNormalizedDestination: String? = null,
    @ColumnInfo(name = "sort_timestamp") val sortTimestamp: Long? = null,
    @ColumnInfo(name = "show_draft") val showDraft: Int? = null,
    @ColumnInfo(name = "draft_snippet_text") val draftSnippetText: String? = null,
    @ColumnInfo(name = "draft_preview_uri") val draftPreviewUri: String? = null,
    @ColumnInfo(name = "draft_subject_text") val draftSubjectText: String? = null,
    @ColumnInfo(name = "draft_preview_content_type") val draftPreviewContentType: String? = null,
    @ColumnInfo(name = "preview_uri") val previewUri: String? = null,
    @ColumnInfo(name = "preview_content_type") val previewContentType: String? = null,
    @ColumnInfo(name = "participant_count") val participantCount: Int? = null,
    @ColumnInfo(name = "include_email_addr") val includeEmailAddress: Int? = null,
    @ColumnInfo(name = "message_status") val messageStatus: Int? = null,
    // 旧别名为 raw_status(ConversationListViewColumns.MESSAGE_RAW_TELEPHONY_STATUS 的
    // 值即 MessageColumns.RAW_TELEPHONY_STATUS = "raw_status",ConversationListItemData.java:319-320)。
    @ColumnInfo(name = "raw_status") val messageRawTelephonyStatus: Int? = null,
    @ColumnInfo(name = "message_id") val messageId: Long? = null,
    @ColumnInfo(name = "snippet_sender_first_name") val snippetSenderFirstName: String? = null,
    @ColumnInfo(name = "snippet_sender_display_destination")
    val snippetSenderDisplayDestination: String? = null,
    @ColumnInfo(name = "IS_ENTERPRISE") val isEnterprise: Int? = null,
    @ColumnInfo(name = "snippet_text") val snippetText: String? = null,
    @ColumnInfo(name = "subject_text") val subjectText: String? = null,
)
