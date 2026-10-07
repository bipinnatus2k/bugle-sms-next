package dev.bipinnatus.messaging.core.data.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * `parts` 表(phase-2 X1):与 `DatabaseHelper.CREATE_PARTS_TABLE_SQL`
 * (DatabaseHelper.java:326-343)逐项对齐。
 *
 * 外键(2 个,按 DDL,均 CASCADE):message_id → messages._id;
 * conversation_id → conversations._id。
 *
 * **全库唯一 NOT NULL 列**:conversation_id(旧文 `INT NOT NULL`)→ Kotlin 非空 Long。
 * 由 Room 生成 NOT NULL 并由 @Entity 建 `index_parts_message_id`(旧名,
 * DatabaseHelper.java:364-366)。timestamp 列由旧触发器 parts_TRIGGER 维护(BugleDatabase
 * 的 onCreate 回调原样建触发器)。
 */
@Entity(
    tableName = "parts",
    // FK 列(conversation_id)不建索引:旧 DDL 索引全集仅 index_parts_message_id
    // (DatabaseHelper.java:614-622)——Room KSP 的 FK-index advisory 登记不采纳
    // (schema parity 纪律,加索引 = schema 版本变更另票)。
    foreignKeys = [
        ForeignKey(
            entity = MessageEntity::class,
            parentColumns = ["_id"],
            childColumns = ["message_id"],
            onDelete = ForeignKey.CASCADE,
        ),
        ForeignKey(
            entity = ConversationEntity::class,
            parentColumns = ["_id"],
            childColumns = ["conversation_id"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [
        Index(name = "index_parts_message_id", value = ["message_id"]),
    ],
)
data class PartEntity(
    @PrimaryKey(autoGenerate = true)
    @ColumnInfo(name = "_id")
    val id: Long = 0,
    @ColumnInfo(name = "message_id")
    val messageId: Long? = null,
    /** 文本部件内容(与 uri 互斥:一段文本或一个附件)。 */
    @ColumnInfo(name = "text")
    val text: String? = null,
    /** 附件内容地址。旧列 `uri`。 */
    @ColumnInfo(name = "uri")
    val uri: String? = null,
    @ColumnInfo(name = "content_type")
    val contentType: String? = null,
    /** 缓存的宽/高;哨兵 -1 = 未指定(MessagingContentProvider.UNSPECIFIED_SIZE,
     *  MessagingContentProvider.java:142)。旧 `INT DEFAULT(-1)`。 */
    @ColumnInfo(name = "width", defaultValue = "-1")
    val width: Int? = null,
    @ColumnInfo(name = "height", defaultValue = "-1")
    val height: Int? = null,
    /** 由 parts_TRIGGER 在插入时从 messages.received_timestamp 反填。 */
    @ColumnInfo(name = "timestamp")
    val timestamp: Long? = null,
    /** 全库唯一 NOT NULL 列(旧文 `INT NOT NULL`)。 */
    @ColumnInfo(name = "conversation_id")
    val conversationId: Long,
)
