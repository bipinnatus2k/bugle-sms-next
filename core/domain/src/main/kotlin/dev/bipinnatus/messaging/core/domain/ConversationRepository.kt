package dev.bipinnatus.messaging.core.domain

import kotlinx.coroutines.flow.Flow

/**
 * 会话仓库(phase-2 X3):会话列表 / 会话消息流 / 草稿的只读观察面。
 *
 * 排序与过滤语义**照旧**(语义来源,DAO 实现侧以行号标注):
 *  - 列表:`sort_timestamp DESC`(视图内建序,ConversationListItemData.java:350-351)+
 *    `sort_timestamp > 0` 隐藏空会话(MessagingContentProvider.java:264-265)+
 *    按 [ArchiveMode] 过滤 `archive_status`(ConversationListData.java:51-54)。
 *  - 消息流:`received_timestamp DESC`(ConversationMessageData.java:791-794)且剔除草稿
 *    (status <> 3,ConversationMessageData.java:770-772)。**契约输出新→旧**;旧 UI 在
 *    ConversationData 里把 DESC 游标翻转为旧→新展示(ConversationMessageData.java:789-790
 *    的注释),本仓库沿用同一分层:翻转是展示层职责。
 */
interface ConversationRepository {

    /**
     * 观察会话列表(Room 失效驱动的冷 Flow)。
     *
     * @param archiveMode ACTIVE = `archive_status = 0`(旧 WHERE_NOT_ARCHIVED);
     *                    ARCHIVED = `archive_status = 1`(旧 WHERE_ARCHIVED)。
     *                    归档语义与旧码一致:两模式都保留 `sort_timestamp > 0` 的空会话过滤。
     */
    fun observeConversations(archiveMode: ArchiveMode): Flow<List<Conversation>>

    /**
     * 观察一个会话的消息流(新→旧,见类注释)。剔除草稿(Draft 走 [observeDraft])。
     * 文本为部件级聚合(多文本部件按行拼接,对应旧 MessageData.getMessageText,
     * MessageData.java:662-673;W2 存疑点 6 的单值聚合约定)。
     */
    fun observeMessages(conversationId: String): Flow<List<Message>>

    /**
     * 观察一个会话的草稿(每会话至多一个:旧写路径先删后插,
     * BugleDatabaseOperations.java:1402-1409)。无草稿时发 [Draft] 的 null。
     */
    fun observeDraft(conversationId: String): Flow<Draft?>
}

/**
 * 会话列表的归档过滤模式(旧 ConversationListData.java:51-54 的两个 WHERE 常量的领域化)。
 */
enum class ArchiveMode {
    /** 未归档(`archive_status = 0`,旧 WHERE_NOT_ARCHIVED)。 */
    ACTIVE,

    /** 已归档(`archive_status = 1`,旧 WHERE_ARCHIVED)。 */
    ARCHIVED,
}
