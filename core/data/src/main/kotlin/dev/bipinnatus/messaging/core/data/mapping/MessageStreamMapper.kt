package dev.bipinnatus.messaging.core.data.mapping

import dev.bipinnatus.messaging.core.data.dao.MessageRowWithParts
import dev.bipinnatus.messaging.core.data.dao.MessageRowWithTextParts
import dev.bipinnatus.messaging.core.data.view.DraftPartsView
import dev.bipinnatus.messaging.core.domain.Draft
import dev.bipinnatus.messaging.core.domain.Message
import dev.bipinnatus.messaging.core.domain.MessageAttachment
import dev.bipinnatus.messaging.core.domain.Part

/**
 * 消息流 / 草稿的视图投影 → core/domain 映射(phase-2 X3)。
 *
 * 复用 X1 的 [MessageEntity.toMessage] 承担消息行映射(W2 存疑点不硬映射的约定不变),
 * 本文件只补两块视图侧聚合:
 *  1. [toMessage]:DAO 聚合出的 partsTexts(quote('|') 编码)解包为 Message.text——
 *     解包语义 = 旧 splitQuotedString(ConversationMessageData.java:205-243),
 *     多文本部件按行拼接 = 旧 getMessageText(MessageData.java:662-673)。
 *  2. [toDraft]:draft_parts_view 行组 → [Draft](旧读路径只消费部件,
 *     BugleDatabaseOperations.java:1374-1385)。
 */

private const val QUOTE: Char = '\''

/** 旧 group_concat 分隔符(ConversationMessageData.java:161 DIVIDER)。 */
private const val DIVIDER: Char = '|'

/** 文本部件 MIME 三值(ContentType.isTextType,ContentType.java:94-96;与 DAO SQL 内联值一致)。 */
private val TEXT_CONTENT_TYPES: Set<String> = setOf(
    "text/plain",
    "text/html",
    "application/vnd.wap.xhtml+xml",
)

// W2 存疑点 7 同族:width/height 的"未指定"哨兵(与 PartMapper 同约定)。
private const val SIZE_UNSPECIFIED: Int = -1

/** 消息行(含聚合文本列)→ [Message];部件级映射沿用 X1,不可入域的行返回 null。 */
fun MessageRowWithTextParts.toMessage(): Message? =
    message.toMessage()?.copy(text = partsTexts?.let { concatenatedPartsToText(it) })

/**
 * 消息行(含全部件行,@Relation 页内装配)→ [Message];S10/T10.2 分页流映射,
 * 语义与 [MessageRowWithTextParts.toMessage] + 仓库层附件归组(observeMessages 的
 * combine)完全一致:
 *  - 文本 = content_type 属文本三 MIME([TEXT_CONTENT_TYPES])的部件文本,逐件过滤
 *    空串后按行拼接(等价旧 quote('|') 聚合再 splitQuotedString 的净结果);
 *  - 附件 = uri 与 content_type 均非空的部件行(observeAttachmentPartRows 的
 *    `uri IS NOT NULL AND content_type IS NOT NULL` 谓词)。
 * 不可入域的行返回 null(W2 剔除约定同上)。
 */
fun MessageRowWithParts.toMessage(): Message? {
    val base = message.toMessage() ?: return null
    val text = parts.asSequence()
        .filter { TEXT_CONTENT_TYPES.contains(it.contentType ?: "") }
        .map { it.text.orEmpty() }
        .filter { it.isNotEmpty() }
        .joinToString(System.lineSeparator())
        .ifEmpty { null }
    val attachments = parts.mapNotNull { part ->
        part.uri?.let { uri ->
            part.contentType?.let { type ->
                // 会话页移植 13 票:上游 mapper 需要部件 id 与像素尺寸(未指定 -1 → null)。
                MessageAttachment(
                    uri = uri,
                    contentType = type,
                    partId = part.id.toString(),
                    width = part.width?.takeIf { it != SIZE_UNSPECIFIED },
                    height = part.height?.takeIf { it != SIZE_UNSPECIFIED },
                )
            }
        }
    }
    return base.copy(text = text, attachments = attachments)
}

/**
 * 把 DAO 聚合列(`group_concat(quote(ifnull(text,'')), '|')`)解包并按行拼接。
 *
 * 全空聚合(所有文本部件均为空串,或本就无文本部件)返回 null——对应旧
 * getMessageText 的空串语义与 hasText() 判定(MessageData.java:662-673、:803)。
 */
fun concatenatedPartsToText(concatenated: String): String? =
    splitQuotedParts(concatenated)
        .filter { it.isNotEmpty() }
        .joinToString(System.lineSeparator())
        .ifEmpty { null }

/**
 * 旧 splitQuotedString 的等价移植(ConversationMessageData.java:205-243):
 * 输入形如 `'now is the time'|'I can''t do it'|'foo'`,段内 `''` 解包为 `'`。
 */
private fun splitQuotedParts(input: String): List<String> {
    if (input.isEmpty()) return emptyList()

    val results = ArrayList<String>()
    val builder = StringBuilder()
    var pos = -1
    while (++pos < input.length) {
        // 每段以引号开头(编码约定,对应旧循环首位的 Assert.isTrue)。
        while (++pos < input.length) {
            val current = input[pos]
            if (current == QUOTE) {
                val peekAhead = if (pos < input.length - 1) input[pos + 1] else Char(0)
                if (peekAhead == QUOTE) {
                    // 转义引号:跳过第二个引号,段内落一个 '。
                    pos += 1
                } else {
                    // 段结束:跳过分隔符,收段。
                    results.add(builder.toString())
                    builder.setLength(0)
                    pos += 1
                    break
                }
            }
            builder.append(current)
        }
    }
    return results
}

/**
 * draft_parts_view 行组 → [Draft];空列表(会话无草稿)返回 null。
 *
 * 语义对照旧 BugleDatabaseOperations.java:1374-1385:按部件行收集;文本部件聚合成单值
 * (与 [Message.text] 同约定);附件取非文本且 uri 非空的行并按 uri 去重(旧码以
 * content uri 为键的 map 天然去重)。视图的"零部件行"(全部 parts 侧列为 NULL,
 * X1 视图注释登记的原样保留行为)产出无附件草稿,messageId 为 null。
 */
fun List<DraftPartsView>.toDraft(conversationId: String): Draft? {
    if (isEmpty()) return null

    val text = filter { it.contentType in TEXT_CONTENT_TYPES }
        .mapNotNull { it.text }
        .filter { it.isNotEmpty() }
        .joinToString(System.lineSeparator())
        .ifEmpty { null }

    val attachments = asSequence()
        .filter { it.contentType !in TEXT_CONTENT_TYPES && it.uri != null }
        .distinctBy { it.uri }
        .map { row ->
            Part(
                id = row.id?.toString() ?: "",
                messageId = row.messageId?.toString() ?: "",
                text = row.text,
                contentType = row.contentType,
                uri = row.uri,
                width = row.width?.takeUnless { it == SIZE_UNSPECIFIED },
                height = row.height?.takeUnless { it == SIZE_UNSPECIFIED },
            )
        }
        .toList()

    return Draft(
        conversationId = conversationId,
        messageId = firstNotNullOfOrNull { it.messageId }?.toString(),
        text = text,
        attachments = attachments,
    )
}
