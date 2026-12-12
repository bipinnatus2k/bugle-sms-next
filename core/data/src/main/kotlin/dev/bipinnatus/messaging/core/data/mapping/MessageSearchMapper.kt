package dev.bipinnatus.messaging.core.data.mapping

import dev.bipinnatus.messaging.core.data.dao.MessageSearchRow
import dev.bipinnatus.messaging.core.domain.MessageSearchDirection
import dev.bipinnatus.messaging.core.domain.MessageSearchResult
import dev.bipinnatus.messaging.core.domain.MessageSenderKind

/**
 * 搜索行 → core/domain 映射(U7 + 方向 B 扩展位)。
 *
 * 文本解包复用 [concatenatedPartsToText](与会话页消息流同一聚合解码,多文本部件按行
 * 拼接);展示文本 = 解包后的部件文本,无文本部件时回退彩信 `mms_subject`
 * (主题命中的行才以主题作展示语;对话语料与消息流口径一致)。
 *
 * 方向 B 投影(全部由 DAO 行列派生,不查表不猜值):
 *  - 方向:[MessageSearchDirection.fromStatusLegacyValue](status)(≥100 入向,
 *    其余出向;草稿在 SQL 已剔除);
 *  - 已读:`isRead` 列 = 1;
 *  - 含附件:DAO 的 EXISTS 投影位 [MessageSearchRow.hasAttachment];
 *  - 来源:`senderFullName` 非空非空白 = CONTACT,否则 SERVICE
 *    (sender_id 未解析的 LEFT JOIN 空行同归 SERVICE,口径见 SearchDao KDoc)。
 *
 * 不可入域行返回 null(X1 "不猜值、不降级" 约定):
 *  - `conversation_id` 为 null(messages 表结构可空;实测恒非空)——无所属会话的
 *    搜索行无点击落点,剔除。
 *  - 展示文本全无(无文本部件且无主题)——不该进结果集(SQL 谓词已挡),此处再兜一层。
 */
fun MessageSearchRow.toMessageSearchResult(): MessageSearchResult? {
    val conversationId = conversationId ?: return null
    val text = partsTexts?.let { concatenatedPartsToText(it) } ?: subject
    if (text.isNullOrEmpty()) return null
    val senderKind = if (senderFullName.isNullOrBlank()) {
        MessageSenderKind.SERVICE
    } else {
        MessageSenderKind.CONTACT
    }
    return MessageSearchResult(
        messageId = messageId.toString(),
        conversationId = conversationId.toString(),
        conversationTitle = conversationTitle,
        text = text,
        receivedTimestamp = receivedTimestamp ?: 0L,
        subId = selfSubId,
        isOutgoing = MessageSearchDirection.fromStatusLegacyValue(status) ==
            MessageSearchDirection.OUTGOING,
        isRead = isRead == 1,
        hasAttachment = hasAttachment,
        senderKind = senderKind,
    )
}
