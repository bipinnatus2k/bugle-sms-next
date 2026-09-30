package dev.bipinnatus.messaging.core.data.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * `conversations` 表(phase-2 X1):列名/类型亲和/NOT NULL/DEFAULT/主键/索引与
 * `DatabaseHelper.CREATE_CONVERSATIONS_TABLE_SQL`(DatabaseHelper.java:145-174)逐项对齐。
 *
 * 对齐约定(五个 @Entity 共用):
 *  - 旧 `INT` 列 → Kotlin `Long`/`Int`(Room 生成 `INTEGER`,与 `INT` 同为 SQLite
 *    INTEGER 亲和;`_id` 旧文即 `INTEGER`);旧 `TEXT`/`STRING` → `String`(`STRING` 与
 *    `TEXT` 同为 TEXT 亲和)。
 *  - 旧列无 NOT NULL(全表唯一 NOT NULL 在 parts.conversation_id)→ 除主键外一律可空;
 *    DDL 带 DEFAULT 的列以 `@ColumnInfo(defaultValue = ...)` 带齐(Room 打开已有库时的
 *    TableInfo 校验按 defaultValue 比对,缺失即校验失败)。
 *  - 布尔语义列(`show_draft` 等)按 DDL 存储类型承载为 `Int`(0/1,可空),布尔化交给映射器。
 *
 * 索引:3 个单列索引沿用旧名(Room 生成的 SQL 与旧文仅在 IF NOT EXISTS/反引号/空白上有别,
 * 名与列完全一致,见 SchemaParityTest)。
 */
@Entity(
    tableName = "conversations",
    indices = [
        // DatabaseHelper.java:176-179。
        Index(name = "index_conversations_sms_thread_id", value = ["sms_thread_id"]),
        // DatabaseHelper.java:181-184。
        Index(name = "index_conversations_archive_status", value = ["archive_status"]),
        // DatabaseHelper.java:186-189。
        Index(name = "index_conversations_sort_timestamp", value = ["sort_timestamp"]),
    ],
)
data class ConversationEntity(
    @PrimaryKey(autoGenerate = true)
    @ColumnInfo(name = "_id")
    val id: Long = 0,
    /** Telephony Provider 线程标识。旧 `INT DEFAULT(0)`。 */
    @ColumnInfo(name = "sms_thread_id", defaultValue = "0")
    val smsThreadId: Long? = null,
    @ColumnInfo(name = "name")
    val name: String? = null,
    @ColumnInfo(name = "latest_message_id")
    val latestMessageId: Long? = null,
    @ColumnInfo(name = "snippet_text")
    val snippetText: String? = null,
    @ColumnInfo(name = "subject_text")
    val subjectText: String? = null,
    @ColumnInfo(name = "preview_uri")
    val previewUri: String? = null,
    @ColumnInfo(name = "preview_content_type")
    val previewContentType: String? = null,
    @ColumnInfo(name = "show_draft", defaultValue = "0")
    val showDraft: Int? = null,
    @ColumnInfo(name = "draft_snippet_text")
    val draftSnippetText: String? = null,
    @ColumnInfo(name = "draft_subject_text")
    val draftSubjectText: String? = null,
    @ColumnInfo(name = "draft_preview_uri")
    val draftPreviewUri: String? = null,
    @ColumnInfo(name = "draft_preview_content_type")
    val draftPreviewContentType: String? = null,
    /** 0/1。旧 `INT DEFAULT(0)`。 */
    @ColumnInfo(name = "archive_status", defaultValue = "0")
    val archiveStatus: Int? = null,
    @ColumnInfo(name = "sort_timestamp", defaultValue = "0")
    val sortTimestamp: Long? = null,
    @ColumnInfo(name = "last_read_timestamp", defaultValue = "0")
    val lastReadTimestamp: Long? = null,
    @ColumnInfo(name = "icon")
    val icon: String? = null,
    /** 单参与者会话的联系人 id,哨兵 -1(ParticipantData.PARTICIPANT_CONTACT_ID_NOT_RESOLVED)。旧 `INT DEFAULT ( -1 )`。 */
    @ColumnInfo(name = "participant_contact_id", defaultValue = "-1")
    val participantContactId: Long? = null,
    @ColumnInfo(name = "participant_lookup_key")
    val participantLookupKey: String? = null,
    @ColumnInfo(name = "participant_normalized_destination")
    val participantNormalizedDestination: String? = null,
    @ColumnInfo(name = "current_self_id")
    val currentSelfId: String? = null,
    @ColumnInfo(name = "participant_count", defaultValue = "0")
    val participantCount: Int? = null,
    @ColumnInfo(name = "include_email_addr", defaultValue = "0")
    val includeEmailAddress: Int? = null,
    @ColumnInfo(name = "sms_service_center")
    val smsServiceCenter: String? = null,
    /** 0/1;旧列名全大写 `IS_ENTERPRISE`(DatabaseHelper.java:141)。 */
    @ColumnInfo(name = "IS_ENTERPRISE", defaultValue = "0")
    val isEnterprise: Int? = null,
)
