package dev.bipinnatus.messaging.core.data.mapping

import dev.bipinnatus.messaging.core.data.entity.MessageEntity
import dev.bipinnatus.messaging.core.domain.Message
import dev.bipinnatus.messaging.core.domain.MessageState
import dev.bipinnatus.messaging.core.domain.Protocol

/**
 * MessageEntity(messages 行)↔ core/domain [Message] 的映射(phase-2 X1)。
 *
 * 仅映射 W2 已裁决的可表达子集。W2 报告(migration-notes/phase1/w2-report.md)的存疑点
 * 一律**不硬映射**:遇到不可表达的旧值时映射整体返回 null(调用方按"该行暂不可入域"处理),
 * 不猜测、不降级。X3 引入 DAO 后,DAO 层可决定对 null 结果的可见性策略。
 */

// W2 存疑点 7 的哨兵常量(与 MessageData/ParticipantData 的旧字面量一致,以字面量书写:
// 本模块可用旧常量,但保持与 W2 一致的"数值即契约"表达)。
/** 旧 `retry_start_timestamp` 的"未处于重试等待"哨兵(MessageData 侧以 0 入库)。 */
private const val RETRY_START_NOT_WAITING: Long = 0L

/**
 * messages 行 → [Message]。
 *
 * 返回 null 的情形(全部登记于 x1-report,不做兜底决策):
 *  - status 不在 MessageState 17 态内 —— **W2 存疑点 2**(旧码 0 UNKNOWN 未收编;TODO:
 *    待状态机票裁决 0 的归属后收敛);
 *  - protocol 不在 Protocol 3 值内 —— **W2 存疑点 1**(旧草稿以 PROTOCOL_UNKNOWN = -1 入库,
 *    MessageData.java:219;TODO:Draft 独立建模或 Protocol 扩值后重审);
 *  - conversation_id 或 _id 为 NULL/不可解析 —— 领域 id 非空(骨架决策),NULL 行暂不可入域。
 */
fun MessageEntity.toMessage(): Message? {
    // W2 存疑点 2:fromLegacyValue 对 0/未知返回 null(不硬映射)。
    val state: MessageState = status?.let { MessageState.fromLegacyValue(it) } ?: return null
    // W2 存疑点 1:草稿 protocol = -1 不可表达(不硬映射)。
    val resolvedProtocol: Protocol = protocol?.let { Protocol.fromLegacyValue(it) } ?: return null
    val rowId: Long = id.toString().toLongOrNull() ?: return null
    val convId: Long = conversationId ?: return null

    return Message(
        id = rowId.toString(),
        conversationId = convId.toString(),
        senderParticipantId = senderParticipantId?.toString(),
        selfId = selfParticipantId?.toString(),
        state = state,
        protocol = resolvedProtocol,
        // W2 存疑点 6:text 是 parts 的单值聚合,消息行无法表达(不硬映射,恒 null;
        // TODO:消息↔部件聚合票引入后,由部件集合派生并按多部件语义裁决)。
        text = null,
        sentTimestamp = sentTimestamp ?: 0L,
        receivedTimestamp = receivedTimestamp ?: 0L,
        // 0/1 布尔列,NULL 与 0 在领域同为 false(存疑点 7 同族:NULL 语义与 0 无别,
        // W2 表内 read/seen 即按布尔读取)。
        seen = seen == 1,
        read = read == 1,
        smsMessageUri = smsMessageUri,
        // W2 存疑点 7:旧 0 = 未在重试等待 → null(语义等价改写,读侧)。
        retryStartTimestamp = retryStartTimestamp?.takeIf { it != RETRY_START_NOT_WAITING },
        // 会话页移植 13 票:上游 MMS 展示/下载 UI 读取的主题、大小、过期时刻。
        mmsSubject = mmsSubject,
        mmsSizeBytes = smsMessageSize,
        mmsExpiry = mmsExpiry?.takeIf { it != 0L },
    )
}

/**
 * [Message] → messages 行(写入用)。
 *
 * 返回 null 的情形:id 不可解析为旧库整型(领域 id 由旧行派生,理论不发生)。
 * 注意:domain [Message] 的 protocol 恒为 3 值之一,而旧草稿行 protocol = -1
 * (**W2 存疑点 1**)——因此**草稿不可经本映射写库**,Draft 的建模(CONTEXT.md 倾向
 * 独立概念)是后续票的输入;state ∈ 17 态同理不含旧码 0(**存疑点 2**)。
 * 本映射不写 text(**存疑点 6**;文本落 parts,由部件写入路径负责)。
 */
fun Message.toMessageEntity(): MessageEntity? {
    val rowId = id.toLongOrNull() ?: return null

    return MessageEntity(
        id = rowId,
        conversationId = conversationId.toLongOrNull(),
        senderParticipantId = senderParticipantId?.toLongOrNull(),
        selfParticipantId = selfId?.toLongOrNull(),
        status = state.toLegacyValue(),
        protocol = protocol.toLegacyValue(),
        sentTimestamp = sentTimestamp,
        receivedTimestamp = receivedTimestamp,
        seen = if (seen) 1 else 0,
        read = if (read) 1 else 0,
        smsMessageUri = smsMessageUri,
        // W2 存疑点 7:null → 0 哨兵还原(写侧;旧列 DEFAULT(0),不得直写 NULL)。
        retryStartTimestamp = retryStartTimestamp ?: RETRY_START_NOT_WAITING,
    )
}
