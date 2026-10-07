package dev.bipinnatus.messaging.core.data.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * `conversation_participants` 表(phase-2 X1):与
 * `DatabaseHelper.CREATE_CONVERSATION_PARTICIPANTS_TABLE_SQL`
 * (DatabaseHelper.java:468-479)逐项对齐(会话的参与者名单,不含 self)。
 *
 * 外键(2 个,按 DDL):conversation_id → conversations._id ON DELETE CASCADE;
 * participant_id → participants._id 无 ON DELETE 子句(即 NO ACTION,Room 缺省一致)。
 *
 * **已登记的映射差异**:旧文表级 `UNIQUE (conversation_id, participant_id)
 * ON CONFLICT FAIL` → 等列唯一 @Index(同 participants 表的处理,见其类注释与 x1-report)。
 * 另有旧普通索引 index_conversation_participants_conversation_id(:483-487),沿用旧名。
 */
@Entity(
    tableName = "conversation_participants",
    // FK 列(participant_id)不建索引:旧 DDL 索引全集仅 conversation_id 索引
    // (DatabaseHelper.java:614-622)——Room KSP 的 FK-index advisory 登记不采纳
    // (schema parity 纪律,加索引 = schema 版本变更另票)。
    foreignKeys = [
        ForeignKey(
            entity = ConversationEntity::class,
            parentColumns = ["_id"],
            childColumns = ["conversation_id"],
            onDelete = ForeignKey.CASCADE,
        ),
        ForeignKey(
            entity = ParticipantEntity::class,
            parentColumns = ["_id"],
            childColumns = ["participant_id"],
            // 旧文无 ON DELETE 子句 → SQLite 缺省 NO ACTION;Room 缺省即 NO_ACTION。
        ),
    ],
    indices = [
        // 对齐旧文表级 UNIQUE (conversation_id, participant_id) ON CONFLICT FAIL。
        Index(
            name = "index_conversation_participants_conversation_id_participant_id",
            value = ["conversation_id", "participant_id"],
            unique = true,
        ),
        // DatabaseHelper.java:483-487。
        Index(
            name = "index_conversation_participants_conversation_id",
            value = ["conversation_id"],
        ),
    ],
)
data class ConversationParticipantEntity(
    @PrimaryKey(autoGenerate = true)
    @ColumnInfo(name = "_id")
    val id: Long = 0,
    @ColumnInfo(name = "conversation_id")
    val conversationId: Long? = null,
    @ColumnInfo(name = "participant_id")
    val participantId: Long? = null,
)
