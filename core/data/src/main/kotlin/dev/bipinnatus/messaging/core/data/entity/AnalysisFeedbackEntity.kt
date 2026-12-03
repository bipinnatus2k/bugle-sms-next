package dev.bipinnatus.messaging.core.data.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * `analysis_feedback` 表(u11):误报/漏报修正事件的审计/语料账(垃圾箱翻案与
 * 会话标垃圾的动作流水;未来 T6 离线训练的样本源)。写入与翻案/标垃圾同事务。
 *
 * @property messageId       被修正的消息行 id(messages._id;正文不落表,训练时
 *                           现取 JOIN messages/parts)。
 * @property event           FLIP_TO_CLEAN(垃圾箱翻案)/ MARK_SPAM(会话标垃圾)。
 * @property previousVerdict 动作前的 verdict(翻案恒 SPAM;标垃圾可为 null/CLEAN)。
 * @property createdAt       事件时刻(epoch ms)。
 */
@Entity(tableName = "analysis_feedback")
data class AnalysisFeedbackEntity(
    @PrimaryKey(autoGenerate = true)
    @ColumnInfo(name = "_id")
    val id: Long = 0,
    @ColumnInfo(name = "message_id")
    val messageId: Long,
    @ColumnInfo(name = "event")
    val event: String,
    @ColumnInfo(name = "previous_verdict")
    val previousVerdict: String?,
    @ColumnInfo(name = "created_at")
    val createdAt: Long,
) {
    companion object {
        /** 事件字面量(u11 §1.1)。 */
        const val EVENT_FLIP_TO_CLEAN = "FLIP_TO_CLEAN"

        const val EVENT_MARK_SPAM = "MARK_SPAM"
    }
}
