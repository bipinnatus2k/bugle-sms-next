package dev.bipinnatus.messaging.core.data.view

import androidx.room.ColumnInfo
import androidx.room.DatabaseView
import dev.bipinnatus.messaging.core.data.db.LegacySchemaSql

/**
 * `conversation_image_parts_view`(phase-2 X1):会话内全部图片附件视图
 * (photoviewer 分页数据源)。
 *
 * SQL 为 `ConversationImagePartsView.getCreateSql()`
 * (ConversationImagePartsView.java:37-74)的**原文**;其中
 * `ContentType.IMAGE_PREFIX = "image/"`(android.support.v7.mms.pdu.ContentType.java:52)
 * 已内联,无其他运行时参数。列别名对齐 PhotoContract.PhotoViewColumns。
 */
@DatabaseView(
    viewName = "conversation_image_parts_view",
    value = LegacySchemaSql.CONVERSATION_IMAGE_PARTS_VIEW_SELECT,
)
data class ConversationImagePartsView(
    @ColumnInfo(name = "conversation_id") val conversationId: Long? = null,
    @ColumnInfo(name = "uri") val uri: String? = null,
    /** 发送者全名(旧别名 = OpenableColumns.DISPLAY_NAME = `_display_name`)。 */
    @ColumnInfo(name = "_display_name") val senderFullName: String? = null,
    /** 本地文件地址(旧别名 `contentUri`,PhotoViewColumns.CONTENT_URI)。 */
    @ColumnInfo(name = "contentUri") val contentUri: String? = null,
    /** 旧 SQL 恒为字面量 NULL(thumbnail 未实现;旧别名 `thumbnailUri`)。 */
    @ColumnInfo(name = "thumbnailUri") val thumbnailUri: String? = null,
    /** MIME 类型(旧别名 `contentType`,PhotoViewColumns.CONTENT_TYPE)。 */
    @ColumnInfo(name = "contentType") val contentType: String? = null,
    @ColumnInfo(name = "display_destination") val displayDestination: String? = null,
    @ColumnInfo(name = "received_timestamp") val receivedTimestamp: Long? = null,
    /** 消息状态(旧别名 = MessageColumns.STATUS = `message_status`)。 */
    @ColumnInfo(name = "message_status") val status: Int? = null,
)
