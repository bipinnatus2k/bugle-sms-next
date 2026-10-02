package dev.bipinnatus.messaging.core.domain

import kotlinx.coroutines.flow.Flow

/**
 * 会话仓库(X3 只读观察面 + phase-5 U1 列表写操作)。
 *
 * 读路径:Room Flow(X3);写路径(U1):**委托 legacy Action 入队**([LegacyConversationOperations]
 * 缝,事务/telephony 副作用/通知零漂移,Phase 7 DB 写路径统一时换实现)。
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

    /**
     * 观察会话列表**全投影行**(phase-5 U1):与 [observeConversations] 同一查询语义
     * (排序/空会话过滤/归档过滤,见类注释),但行模型换成 [ConversationListItem]——
     * `conversation_list_view` 的 27 列全量语义(草稿片段/未读/错误徽标/发件人前缀/
     * 参与者元数据),列表 UI 的行数据源。旧列表绑定同款分层:列表读
     * `ConversationListItemData`(ConversationListItemData.java:73-118 的 27 列 bind),
     * 非 `ConversationData`。
     */
    fun observeConversationListItems(archiveMode: ArchiveMode): Flow<List<ConversationListItem>>

    /**
     * 归档一个会话(写路径,委托缝,见 [LegacyConversationOperations] 类注释;
     * Phase 7 换 Room 直写实现)。挂起即完成入队,UI 由数据库流自动刷新。
     */
    suspend fun archiveConversation(conversationId: String)

    /** 取消归档一个会话(同 [archiveConversation] 的逆操作)。 */
    suspend fun unarchiveConversation(conversationId: String)

    /**
     * 批量删除会话(多选删除;单个删除 = 单元素列表)。每个条目携带自己的截止时刻——
     * 旧多选删除逐个传**选中时刻该会话的 sort_timestamp** 作为 cutoff
     * (AbstractConversationListActivity.java:132-140 循环调
     * `DeleteConversationAction.deleteConversation(conversationId, conversation.timestamp)`),
     * 不是全局值,故收编为逐条目参数。
     */
    suspend fun deleteConversations(conversations: List<ConversationDeletion>)

    /** 把一个会话的全部消息标记已读(写路径委托缝,同 [archiveConversation])。 */
    suspend fun markConversationRead(conversationId: String)

    /**
     * 聚焦会话(phase-5 U2 补齐):抑制该会话的新消息通知
     * (旧 ConversationFragment.setConversationFocus:726-729 → ConversationData.setFocus:474-476
     * → DataModel.setFocusedConversation;BugleNotifications 按聚焦会话过滤通知)。
     */
    suspend fun setConversationFocus(conversationId: String)

    /** 离开会话页解除聚焦(旧 onPause unsetFocus:973 → ConversationData:481-483)。 */
    suspend fun unsetConversationFocus()

    /**
     * 会话标题(U2 补齐):非自身参与者名(1:1 = 对方名;群发 = 名字逗号连接);
     * 名字三级回退 full_name → display_destination → normalized_destination。
     * 无参与者时发 null(UI 回退显示会话 id)。
     */
    fun observeConversationTitle(conversationId: String): Flow<String?>

    /**
     * 活动自身订阅(SIM 选择器数据源;B1 修复:全局 self 而非会话内——旧数据源为
     * PARTICIPANTS_URI + `sub_id <> -2` 的全局查询 + isActiveSubscription 过滤,
     * ConversationData.java:376-381/396)。空 = 单卡或无已解析 self,UI 隐藏选择行,
     * 发送走系统默认订阅。
     */
    fun observeActiveSelfSubscriptions(): Flow<List<SelfSubscription>>

    /**
     * 按收件人列表取/建会话(S2/U3 新建会话流;旧 GetOrCreateConversationAction:
     * sanitize → telephony getOrCreateThreadId → getOrCreateConversation,
     * GetOrCreateConversationAction.java:95-121)。已存在同参与者会话则返回其 id
     * (旧行为,幂等)。失败抛异常(旧返回 null 的分支)。
     */
    suspend fun getOrCreateConversation(recipients: List<String>): String
}

/**
 * 一张可用 SIM(SIM 选择器的一格;名称为空时 UI 回退 "SIM n")。
 *
 * @property subId         订阅 id(自身参与者行的 sub_id)。
 * @property displayName   订阅显示名(ParticipantRefresh 从 SubscriptionInfo.displayName
 *                          写入 participants.subscription_name;可空)。
 */
data class SelfSubscription(
    val subId: Int,
    val displayName: String?,
)

/**
 * 删除请求(会话 id + 截止时刻)。
 *
 * @property conversationId         会话标识。
 * @property cutoffTimestampMillis  删除截止时刻(旧 `cutoffTimestamp`,DeleteConversationAction.java:59;
 *                                  列表删除语义 = 该会话当时的 sort_timestamp,
 *                                  AbstractConversationListActivity.java:134-137)。
 */
data class ConversationDeletion(
    val conversationId: String,
    val cutoffTimestampMillis: Long,
)

/**
 * 会话列表的归档过滤模式(旧 ConversationListData.java:51-54 的两个 WHERE 常量的领域化)。
 */
enum class ArchiveMode {
    /** 未归档(`archive_status = 0`,旧 WHERE_NOT_ARCHIVED)。 */
    ACTIVE,

    /** 已归档(`archive_status = 1`,旧 WHERE_ARCHIVED)。 */
    ARCHIVED,
}
