package dev.bipinnatus.messaging.core.data.db

/**
 * 旧库 bugle_db 的**原样** SQL 常量(phase-2 X1)。
 *
 * 全部字符串从旧 Java 源码的字符串拼接**逐字符还原**(没有运行时参数,全部常量内联;
 * 唯一的"动态"位是 `%s` 格式化的默认 self 行 INSERT,其唯一取值即
 * `ParticipantData.DEFAULT_SELF_SUB_ID = MmsManager.DEFAULT_SUB_ID = -1`,已内联)。
 * 拼接引入的空格特征(如连续两个空格)原样保留。
 *
 * **视图 SQL 的还原说明(x1-report 登记)**:旧视图全文为
 * `CREATE VIEW <名> AS <SELECT 体>`;Room 2.8 的 @DatabaseView.value 只接受 **SELECT 体**
 * (传全文会被 KSP 以 "Query for @DatabaseView must be a SELECT" 拒绝),运行时由 Room
 * 自行包裹 `CREATE VIEW IF NOT EXISTS \`<名>\` AS <value>`。因此本文件按旧文**逐字符**
 * 保存 SELECT 体(= 旧全文第一个 " AS " 之后的全部内容,别名处均为小写 `as`,不会误切),
 * 包装差异由 SchemaParityTest 按"视图名 + SELECT 体字节一致"比对。触发器/INSERT 无此限制,
 * 保留全文并由 Callback 原样 execSQL。
 *
 * 来源映射:
 *  - 三个视图:`DatabaseHelper.CREATE_VIEW_SQLS` →
 *    `ConversationListItemData.getConversationListViewSql()`(conversation_list_view)、
 *    `ConversationImagePartsView.getCreateSql()`(conversation_image_parts_view)、
 *    `DatabaseHelper.DRAFT_PARTS_VIEW_SQL`(draft_parts_view;
 *    其中 `MessageData.BUGLE_STATUS_OUTGOING_DRAFT = 3` 已内联)。
 *  - 两个触发器:`DatabaseHelper.CREATE_PARTS_TRIGGER_SQL` / `CREATE_MESSAGES_TRIGGER_SQL`。
 *  - 默认行:`DatabaseHelper.getCreateSelfParticipantSql(DEFAULT_SELF_SUB_ID)`。
 */
object LegacySchemaSql {
    // ConversationListItemData.java:337-350(CONVERSATION_LIST_VIEW_SQL)的 SELECT 体
    // (列别名经 ConversationListViewColumns,25+2 投影列;双 LEFT JOIN,ORDER BY
    // sort_timestamp DESC;"subject_text " 与 " FROM" 间的双空格为原文特征)。
    const val CONVERSATION_LIST_VIEW_SELECT: String =
        "SELECT " +
        "conversations._id as _id, " +
        "conversations.name as name, " +
        "conversations.current_self_id as current_self_id, " +
        "conversations.archive_status as archive_status, " +
        "messages.read as read, " +
        "conversations.icon as icon, " +
        "conversations.participant_contact_id as participant_contact_id, " +
        "conversations.participant_lookup_key as participant_lookup_key, " +
        "conversations.participant_normalized_destination as participant_normalized_destination, " +
        "conversations.sort_timestamp as sort_timestamp, " +
        "conversations.show_draft as show_draft, " +
        "conversations.draft_snippet_text as draft_snippet_text, " +
        "conversations.draft_preview_uri as draft_preview_uri, " +
        "conversations.draft_subject_text as draft_subject_text, " +
        "conversations.draft_preview_content_type as draft_preview_content_type, " +
        "conversations.preview_uri as preview_uri, " +
        "conversations.preview_content_type as preview_content_type, " +
        "conversations.participant_count as participant_count, " +
        "conversations.include_email_addr as include_email_addr, " +
        "messages.message_status as message_status, " +
        "messages.raw_status as raw_status, " +
        "messages._id as message_id, " +
        "participants.first_name as snippet_sender_first_name, " +
        "participants.display_destination as snippet_sender_display_destination, " +
        "conversations.IS_ENTERPRISE as IS_ENTERPRISE, " +
        "conversations.snippet_text as snippet_text, " +
        "conversations.subject_text as subject_text " +
        " FROM conversations LEFT JOIN messages ON (conversations.latest_message_id=messages._id) " +
        " LEFT JOIN participants ON (messages.sender_id=participants._id) " +
        "ORDER BY conversations.sort_timestamp DESC"

    // ConversationImagePartsView.java:37-74(CREATE_SQL)的 SELECT 体。列别名取**值**:
    // PhotoViewColumns.NAME = OpenableColumns.DISPLAY_NAME = "_display_name"、
    // URI = "uri"、CONTENT_URI = "contentUri"、THUMBNAIL_URI = "thumbnailUri"、
    // CONTENT_TYPE = "contentType"(vendor/photoviewer PhotoContract.java:30-50);
    // Columns.STATUS = MessageColumns.STATUS = "message_status"。
    // ContentType.IMAGE_PREFIX = "image/"(android.support.v7.mms.pdu.ContentType.java:52)
    // 已内联;"contentUri,  NULL" 的双空格为原文特征。
    const val CONVERSATION_IMAGE_PARTS_VIEW_SELECT: String =
        "SELECT " +
        "messages.conversation_id as conversation_id, " +
        "parts.uri as uri, " +
        "participants.full_name as _display_name, " +
        "parts.uri as contentUri, " +
        " NULL as thumbnailUri, " +
        "parts.content_type as contentType, " +
        "participants.display_destination as display_destination, " +
        "messages.received_timestamp as received_timestamp, " +
        "messages.message_status as message_status " +
        " FROM messages LEFT JOIN parts ON (messages._id=parts.message_id) " +
        " LEFT JOIN participants ON (messages.sender_id=participants._id)" +
        " WHERE parts.content_type like 'image/%'" +
        " ORDER BY messages.received_timestamp ASC, parts._id ASC"

    // DatabaseHelper.java:490-513(DRAFT_PARTS_VIEW_SQL)的 SELECT 体;
    // BUGLE_STATUS_OUTGOING_DRAFT = 3(MessageData.java:127)已内联。
    const val DRAFT_PARTS_VIEW_SELECT: String =
        "SELECT " +
        "parts._id as _id, " +
        "parts.message_id as message_id, " +
        "parts.text as text, " +
        "parts.uri as uri, " +
        "parts.content_type as content_type, " +
        "parts.width as width, " +
        "parts.height as height, " +
        "messages.conversation_id as conversation_id " +
        " FROM messages LEFT JOIN parts ON (messages._id=parts.message_id)" +
        " WHERE messages.message_status = 3"

    // DatabaseHelper.java:345-353(CREATE_PARTS_TRIGGER_SQL,全文)。
    const val CREATE_PARTS_TRIGGER_SQL: String =
        "CREATE TRIGGER parts_TRIGGER AFTER INSERT ON parts FOR EACH ROW " +
        " BEGIN UPDATE parts" +
        " SET timestamp=" +
        " (SELECT received_timestamp FROM messages" +
        " WHERE messages" +
        "._id=" +
        "NEW.message_id" +
        ")" +
        " WHERE parts" +
        "._id=" +
        "NEW._id" +
        "; END"

    // DatabaseHelper.java:355-361(CREATE_MESSAGES_TRIGGER_SQL,全文;注意原文以 "; END;" 结尾)。
    const val CREATE_MESSAGES_TRIGGER_SQL: String =
        "CREATE TRIGGER messages_TRIGGER AFTER UPDATE OF received_timestamp ON messages" +
        " FOR EACH ROW BEGIN UPDATE parts SET timestamp" +
        " = NEW.received_timestamp" +
        " WHERE parts" +
        ".message_id" +
        " = NEW._id" +
        "; END;"

    // DatabaseHelper.java:449-455 + ParticipantData.DEFAULT_SELF_SUB_ID = -1
    // (ParticipantData.java:51 → MmsManager.java:34 DEFAULT_SUB_ID = -1)。
    const val INSERT_DEFAULT_SELF_PARTICIPANT_SQL: String =
        "INSERT INTO participants ( sub_id ) VALUES ( -1 )"
}
