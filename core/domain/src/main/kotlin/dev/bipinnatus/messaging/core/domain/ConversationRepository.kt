package dev.bipinnatus.messaging.core.domain

import androidx.paging.PagingData
import kotlinx.coroutines.flow.Flow

/**
 * 会话仓库(X3 只读观察面 + phase-5 U1 列表写操作)。
 *
 * 读路径:Room Flow(X3);写路径(S12 起 Room 直写收口——归档/删除/已读经编排器事务、
 * telephony 副作用经 TelephonySmsGateway、通知经 [MessagingNotifier],legacy 委托缝已退役)。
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
     * 观察一个会话的消息流**分页流**(S10/T10.2):与 [observeMessages] 同一行集与
     * 契约(messages 表、`message_status <> 3` 剔除草稿、`received_timestamp DESC`
     * 新→旧排序、文本部件聚合与附件归组同语义),以 PagingData 承载——长会话不再
     * 整表入内存。领域面只持有不可变的懒流描述(PagingData);页大小/占位符策略与
     * 附件装配方式(页内二次装配)是实现细节。
     */
    fun observeMessagesPaged(conversationId: String): Flow<PagingData<Message>>

    /**
     * 会话消息流的**序事实读**(U7-b 搜索跳转锚的定位输入):非草稿消息的
     * (id, 本机时刻) 全列,序 = 分页消息流([observeMessagesPaged])的同构序——
     * received_timestamp DESC 新→旧,同刻以行 id 断序(与分页查询共用同一条
     * tie-break,分隔插入的行位换算才能两侧对齐)。
     *
     * 行模型刻意薄(不带正文/附件):一次快照给足全序,展示侧(拥有日期分隔语义的
     * 模块)用它做锚消息在"消息行 + 日期分隔行"混合行序列里的 LazyColumn 索引换算。
     * 一次性读,不走失效流——锚定位是进场一次性的展示指令,后续数据变化由分页流
     * 自己承载。快照与分页装载竞态(读序后新消息落库)的落点差登记在 U7-b 票篇。
     */
    suspend fun readMessageStreamOrder(conversationId: String): List<MessageStreamOrder>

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
     * 观察会话列表的**分页流**(S10/T10.1;与 [observeConversationListItems] 同一查询
     * 语义,排序/空会话过滤/归档过滤见类注释,数据源同为 `conversation_list_view`,
     * 分页窗口由实现侧完成)。领域面只持有不可变的懒流描述(PagingData);页大小/
     * 占位符策略是实现细节。
     *
     * 全投影行语义与 [observeConversationListItems] 完全一致:行模型同为
     * [ConversationListItem],不可入域行剔除约定(X1)同样适用。
     */
    fun observeConversationListItemsPaged(archiveMode: ArchiveMode): Flow<PagingData<ConversationListItem>>

    /**
     * 归档一个会话(写路径,S12 起编排器 Room 直写)。挂起即落库完成,
     * UI 由数据库流自动刷新。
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

    /** 把一个会话的全部消息标记已读(写路径 Room 直写,同 [archiveConversation])。 */
    suspend fun markConversationRead(conversationId: String)

    /**
     * 全部消息标记已见(S13②:列表"滚到最新"的 SEEN-only 写;旧
     * BugleNotifications.markAllMessagesAsSeen → markMessagesSeenInDatabase(null),
     * BugleNotifications.kt:840-865 忠实移植,裁定 (a)):只翻 seen(`seen!=1` 谓词),
     * **read 列不动**——通知存活锚 = read(S11/T11.5"列表进入不清通知"),与
     * [markConversationRead] 的 read+seen 双置显式区分,不得混同。写后静默刷新通知
     * ([MessagingNotifier.refreshAfterMarkAllSeen],旧 :863 update(false, UPDATE_ALL) 的
     * 现代等价面)。
     */
    suspend fun markAllMessagesSeen()

    /**
     * 单会话消息标记已见(同 [markAllMessagesSeen] 的会话限定形态;旧
     * markMessagesSeenInDatabase(conversationId) 的移植形,同 BugleNotifications.kt:
     * 840-865。旧生产者(通知 deleteIntent 的 ACTION_RESET_NOTIFICATIONS)随 legacy
     * 构建链消亡后暂无生产调用点——双形保留为移植保真,消费面见票据 §②)。
     */
    suspend fun markConversationMessagesSeen(conversationId: String)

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

    /**
     * 观察一个会话的**非自身**参与者(S7a P4 People & Options 面数据源;旧
     * PeopleAndOptionsData 的 PARTICIPANT_LOADER → ConversationParticipantsData
     * .getParticipantListExcludingSelf,PeopleAndOptionsData.java:83-89/113-117——
     * 排除 self 与旧语义一致)。行含拉黑态与头像列(S7a P3/P4 的行渲染锚点)。
     */
    fun observeConversationParticipants(conversationId: String): Flow<List<Participant>>

    /**
     * 观察一个会话的**自身**参与者(S7a.5 P-C 气泡卡号数据源;旧 ConversationMessageView
     * 的 sim_name 行:messages.self_id → participants 行 → subscription_name,
     * ConversationMessageView.java:429-450)。行携带 id(selfId 外键)与
     * [Participant.subscriptionName]。
     */
    fun observeConversationSelfParticipants(conversationId: String): Flow<List<Participant>>

    /**
     * 观察拉黑参与者列表(S7a P3 BlockedParticipants 面数据源;旧 BlockedParticipantsData
     * 的 BLOCKED_PARTICIPANTS_LOADER:`participants WHERE blocked = 1`,无排序,
     * BlockedParticipantsData.java:63-66)。
     */
    fun observeBlockedParticipants(): Flow<List<Participant>>

    /**
     * 观察单会话元数据行(S7a P4 People & Options 的归档/删除入口锚点;旧
     * CONVERSATION_OPTIONS_LOADER 读会话元数据 URI = conversation_list_view 行,
     * PeopleAndOptionsData.java:76-80)。无该会话时发 null。
     */
    fun observeConversationOptions(conversationId: String): Flow<ConversationOptions?>

    /**
     * 屏蔽/解除屏蔽一个目的地(S7a P3/P4;S12 起直写——旧 UpdateDestinationBlockedAction
     * 体含"拉黑同时归档/解拉黑同时取消归档"的联动语义,零漂移保留在实现侧)。
     * [conversationId] 可空:空时按目的地反查会话
     * (UpdateDestinationBlockedAction.java:120-123,拉黑列表行就是这个形态)。
     */
    suspend fun setDestinationBlocked(destination: String, blocked: Boolean, conversationId: String?)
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
 * 一行序事实([ConversationRepository.readMessageStreamOrder] 的成员)。
 *
 * @property messageId          消息标识(行 id 的字符串化,领域 id 约定同 [Message.id])。
 * @property receivedTimestamp  消息本机时刻(排序键;行缺失哨兵 0——messages 列可空,
 *                              与分页流显示同一时刻语义)。
 */
data class MessageStreamOrder(
    val messageId: String,
    val receivedTimestamp: Long,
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

/**
 * 单会话元数据快照(S7a P4 People & Options 的操作入口锚点;
 * conversation_list_view 行投影子集,取数语义 ConversationData.java:624-632)。
 *
 * @property conversationId  会话标识。
 * @property archived        归档态(`archive_status = 1`)——归档/取消归档行的初始态。
 * @property sortTimestamp   当前 sort_timestamp(该会话最新消息时刻)——**删除入口的
 *                           cutoff**:旧 ConversationData.deleteConversation 传元数据行
 *                           的 mTimestamp(= sort_timestamp,ConversationListItemData
 *                           .java:258-260),按"用户可见的最后消息"删;行缺失时旧码回退
 *                           System.currentTimeMillis()(ConversationData.java:627-629)。
 */
data class ConversationOptions(
    val conversationId: String,
    val archived: Boolean,
    val sortTimestamp: Long,
)
