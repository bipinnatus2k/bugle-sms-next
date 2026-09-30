package dev.bipinnatus.messaging.core.data.view

import androidx.room.ColumnInfo
import androidx.room.DatabaseView
import dev.bipinnatus.messaging.core.data.db.LegacySchemaSql

/**
 * `draft_parts_view`(phase-2 X1):草稿消息的部件视图。
 *
 * SQL 为 `DatabaseHelper.DRAFT_PARTS_VIEW_SQL`(DatabaseHelper.java:490-513)的**原文**;
 * 其中 `MessageData.BUGLE_STATUS_OUTGOING_DRAFT = 3`(MessageData.java:127)已内联。
 * 注意该视图是"messages LEFT JOIN parts ... WHERE status=3"——parts 侧一列为 NULL 的
 * 消息行同样在结果里(旧行为,原样保留)。
 */
@DatabaseView(
    viewName = "draft_parts_view",
    value = LegacySchemaSql.DRAFT_PARTS_VIEW_SELECT,
)
data class DraftPartsView(
    @ColumnInfo(name = "_id") val id: Long? = null,
    @ColumnInfo(name = "message_id") val messageId: Long? = null,
    @ColumnInfo(name = "text") val text: String? = null,
    @ColumnInfo(name = "uri") val uri: String? = null,
    @ColumnInfo(name = "content_type") val contentType: String? = null,
    @ColumnInfo(name = "width") val width: Int? = null,
    @ColumnInfo(name = "height") val height: Int? = null,
    @ColumnInfo(name = "conversation_id") val conversationId: Long? = null,
)
