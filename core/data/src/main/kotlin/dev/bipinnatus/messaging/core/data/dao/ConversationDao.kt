package dev.bipinnatus.messaging.core.data.dao

import androidx.paging.PagingSource
import androidx.room.Dao
import androidx.room.Embedded
import androidx.room.Query
import androidx.room.Relation
import androidx.room.Transaction
import dev.bipinnatus.messaging.core.data.entity.MessageEntity
import dev.bipinnatus.messaging.core.data.entity.PartEntity
import dev.bipinnatus.messaging.core.data.entity.ParticipantEntity
import dev.bipinnatus.messaging.core.data.view.ConversationListView
import dev.bipinnatus.messaging.core.data.view.DraftPartsView
import kotlinx.coroutines.flow.Flow

/**
 * 会话域核心 DAO(phase-2 X3):会话列表 Flow / 会话消息流 Flow / 草稿 Flow。
 *
 * 全部查询走 X1 的三张 @DatabaseView 之一或 messages 表本体,Flow 由 Room 的
 * InvalidationTracker 自动失效(无需手动 notify,取代旧 MessagingContentProvider.notify*
 * 的 ContentObserver 链)。排序/过滤语义逐条对照旧码,行号来源:
 *
 *  - 列表([observeConversationListRows]):
 *      - `sort_timestamp > 0` 隐藏空会话 —— MessagingContentProvider.java:264-265;
 *      - `archive_status` 过滤 —— ConversationListData.java:51-54(WHERE_ARCHIVED /
 *        WHERE_NOT_ARCHIVED);本 DAO 以参数收编两模式;
 *      - `ORDER BY sort_timestamp DESC` —— 视图内建序
 *        (ConversationListItemData.java:350-351 / ConversationListData.java:48-49 的
 *        SORT_ORDER 双重来源,取一致值)。
 *  - 消息流([observeMessageRows]):
 *      - `message_status <> 3` 剔除草稿 —— ConversationMessageData.java:770-772;
 *      - `conversation_id = ?` —— ConversationMessageData.java:614-620(经
 *        MessagingContentProvider.java:361-367 的 raw query 注入);
 *      - `ORDER BY received_timestamp DESC` —— ConversationMessageData.java:791-794
 *        (旧 UI 在 ConversationData 里翻转为旧→新展示,:789-790 注释;本仓库保持
 *        新→旧,翻转归展示层)。
 *      - 文本聚合:`group_concat(quote(ifnull(parts.text,'')), '|')` 复刻旧投影的
 *        parts_texts 列(ConversationMessageData.java:688-689/705-706),文本部件判定
 *        三值 = ContentType.isTextType(ContentType.java:94-96);解包与行拼接在
 *        MessageStreamMapper 完成(旧 getMessageText,MessageData.java:662-673)。
 *  - 草稿([observeDraftPartRows]):`draft_parts_view` WHERE conversation_id = ? ——
 *      旧 BugleDatabaseOperations.java:1374-1378;视图本体含 status=3 过滤
 *      (DatabaseHelper.java:490-513)与 LEFT JOIN 的零部件行(原样保留,X1 视图注释)。
 */
@Dao
interface ConversationDao {

    /**
     * 会话列表行(conversation_list_view 全投影)。
     * @param archiveStatus 0 = 未归档(ACTIVE),1 = 已归档(ARCHIVED)。
     */
    @Query(
        "SELECT * FROM conversation_list_view " +
            "WHERE sort_timestamp > 0 AND archive_status = :archiveStatus " +
            "ORDER BY sort_timestamp DESC",
    )
    fun observeConversationListRows(archiveStatus: Int): Flow<List<ConversationListView>>

    /**
     * 会话列表行的分页源(S10/T10.1):与 [observeConversationListRows] 同一 SQL
     * (排序/空会话过滤/归档过滤语义见类 KDoc),仅返回形态换成 Room 生成的
     * [PagingSource](LIMIT/OFFSET 窗口化由 room-paging 承担)。失效驱动同一条
     * InvalidationTracker 链——视图查询的表级失效追踪与 Flow 版一致。
     *
     * @param archiveStatus 0 = 未归档(ACTIVE),1 = 已归档(ARCHIVED)。
     */
    @Query(
        "SELECT * FROM conversation_list_view " +
            "WHERE sort_timestamp > 0 AND archive_status = :archiveStatus " +
            "ORDER BY sort_timestamp DESC",
    )
    fun pagingConversationListRows(archiveStatus: Int): PagingSource<Int, ConversationListView>

    /**
     * 会话消息行 + 文本部件聚合列(partsTexts,旧 parts_texts 的 quote('|') 编码;
     * 无文本部件时为 null)。Room 的 @Embedded 承载 messages 全列,映射在
     * MessageStreamMapper。
     *
     * **u9 垃圾排除**:[MESSAGE_ANALYSIS_EXCLUSION_JOIN] + [SPAM_EXCLUSION_PREDICATE]
     * ——与 [pagingMessageRows]/[readMessageStreamOrderRows] 三处同谓词(U7-b 锚
     * 定位换算与分页必须同一条全序,漏一处即锚错位,票面 §3.4)。
     */
    @Query(
        "SELECT messages.*, texts.parts_texts AS partsTexts " +
            "FROM messages " +
            "LEFT JOIN ( " +
            "  SELECT message_id, group_concat(quote(ifnull(text, '')), '|') AS parts_texts " +
            "  FROM parts " +
            "  WHERE content_type IN ('text/plain', 'text/html', 'application/vnd.wap.xhtml+xml') " +
            "  GROUP BY message_id " +
            ") AS texts ON texts.message_id = messages._id " +
            MESSAGE_ANALYSIS_EXCLUSION_JOIN + " " +
            "WHERE messages.conversation_id = :conversationId " +
            "AND messages.message_status <> 3" +
            SPAM_EXCLUSION_PREDICATE + " " +
            "ORDER BY messages.received_timestamp DESC",
    )
    fun observeMessageRows(conversationId: Long): Flow<List<MessageRowWithTextParts>>

    /**
     * 会话消息行的分页源(S10/T10.2):与 [observeMessageRows] 同一行集/过滤/排序
     * (messages 表、`message_status <> 3` 剔除草稿、`received_timestamp DESC`,
     * 见类 KDoc),仅返回形态换成 Room 生成的 [PagingSource](LIMIT/OFFSET 窗口化
     * 由 room-paging 承担,失效走同一 InvalidationTracker 链)。
     *
     * U7-b(2026-11-09)追加 `, _id DESC` 断序键:received_timestamp 同刻行在
     * LIMIT/OFFSET 窗口下原无全序保证,而搜索跳转锚([readMessageStreamOrderRows])
     * 用 count 式定位换算行位——两侧必须同一条全序,同刻行才不至于在锚/列表间错位。
     * 对异刻行零行为差(交并键不变);既有 ConversationDaoTest 分页断言全异刻,不涉。
     *
     * 部件经 [MessageRowWithParts] 的 @Relation 页内二次装配(Room 只对页内消息
     * IN 查 parts):文本/附件分类在 MessageStreamMapper,谓词与 Flow 版一致
     * (文本三 MIME / uri 与 content_type 非空)。
     */
    @Transaction
    @Query(
        "SELECT messages.* FROM messages " +
            MESSAGE_ANALYSIS_EXCLUSION_JOIN + " " +
            "WHERE messages.conversation_id = :conversationId " +
            "AND messages.message_status <> 3" +
            SPAM_EXCLUSION_PREDICATE + " " +
            "ORDER BY messages.received_timestamp DESC, messages._id DESC",
    )
    fun pagingMessageRows(conversationId: Long): PagingSource<Int, MessageRowWithParts>

    /**
     * 会话消息流的**序事实读**(U7-b:[dev.bipinnatus.messaging.core.domain
     * .ConversationRepository.readMessageStreamOrder] 的 SQL 面):非草稿消息的
     * (id, received_timestamp) 全列,DESC 含 `_, _id DESC` 断序——与
     * [pagingMessageRows] 同一条全序(锚定位换算的分页对齐前提,谓词见其 KDoc)。
     * 一次性 suspend 读(不走失效流;快照竞态语义在领域面 KDoc 登记)。
     */
    @Query(
        "SELECT messages._id AS messageId, messages.received_timestamp AS receivedTimestamp " +
            "FROM messages " +
            MESSAGE_ANALYSIS_EXCLUSION_JOIN + " " +
            "WHERE messages.conversation_id = :conversationId " +
            "AND messages.message_status <> 3" +
            SPAM_EXCLUSION_PREDICATE + " " +
            "ORDER BY messages.received_timestamp DESC, messages._id DESC",
    )
    suspend fun readMessageStreamOrderRows(conversationId: Long): List<MessageStreamOrderRow>

    /**
     * 会话页移植 14 票:窗口读的「最新 limit 条」查询(新→旧)。
     *
     * 与 [pagingMessageRows] 同一行集/过滤/断序键(U7-b 全序);调用方按 `size + 1`
     * 多取一行证明 `hasOlder`,多出的最旧行在仓库层丢弃。
     */
    @Transaction
    @Query(
        "SELECT messages.* FROM messages " +
            MESSAGE_ANALYSIS_EXCLUSION_JOIN + " " +
            "WHERE messages.conversation_id = :conversationId " +
            "AND messages.message_status <> 3" +
            SPAM_EXCLUSION_PREDICATE + " " +
            "ORDER BY messages.received_timestamp DESC, messages._id DESC LIMIT :limit",
    )
    fun observeNewestMessageRows(conversationId: Long, limit: Int): Flow<List<MessageRowWithParts>>

    /**
     * 会话页移植 14 票:Around 窗口的「锚及更早」一侧(新→旧,含锚行位)。
     *
     * 锚按 `(received_timestamp, _id)` 键位界定——锚消息被删除后窗口仍不漂移
     * (上游 `ConversationMessagesWindowRequest.Around` 的同一条纪律)。
     */
    @Transaction
    @Query(
        "SELECT messages.* FROM messages " +
            MESSAGE_ANALYSIS_EXCLUSION_JOIN + " " +
            "WHERE messages.conversation_id = :conversationId " +
            "AND messages.message_status <> 3" +
            SPAM_EXCLUSION_PREDICATE + " " +
            "AND (messages.received_timestamp < :timestamp " +
            "OR (messages.received_timestamp = :timestamp AND messages._id <= :messageRowId)) " +
            "ORDER BY messages.received_timestamp DESC, messages._id DESC LIMIT :limit",
    )
    fun observeMessageRowsUpTo(
        conversationId: Long,
        timestamp: Long,
        messageRowId: Long,
        limit: Int,
    ): Flow<List<MessageRowWithParts>>

    /** 会话页移植 14 票:Around 窗口的「锚之后」一侧(旧→新)。 */
    @Transaction
    @Query(
        "SELECT messages.* FROM messages " +
            MESSAGE_ANALYSIS_EXCLUSION_JOIN + " " +
            "WHERE messages.conversation_id = :conversationId " +
            "AND messages.message_status <> 3" +
            SPAM_EXCLUSION_PREDICATE + " " +
            "AND (messages.received_timestamp > :timestamp " +
            "OR (messages.received_timestamp = :timestamp AND messages._id > :messageRowId)) " +
            "ORDER BY messages.received_timestamp ASC, messages._id ASC LIMIT :limit",
    )
    fun observeMessageRowsNewerThan(
        conversationId: Long,
        timestamp: Long,
        messageRowId: Long,
        limit: Int,
    ): Flow<List<MessageRowWithParts>>

    /**
     * 会话页移植 13 票:一条消息的序键点查(替代 [readMessageStreamOrderRows] 全量快照,
     * 供 `MessageRepository.messageStreamIndex` 换算跳转行位)。谓词与消息流同源。
     */
    @Query(
        "SELECT messages._id AS messageId, messages.received_timestamp AS receivedTimestamp " +
            "FROM messages " +
            MESSAGE_ANALYSIS_EXCLUSION_JOIN + " " +
            "WHERE messages.conversation_id = :conversationId " +
            "AND messages._id = :messageId " +
            "AND messages.message_status <> 3" +
            SPAM_EXCLUSION_PREDICATE + " " +
            "LIMIT 1",
    )
    suspend fun readMessageStreamOrderRow(
        conversationId: Long,
        messageId: Long,
    ): MessageStreamOrderRow?

    /**
     * 会话页移植 13 票:比给定键更新的行数 = 该消息在分页序(新→旧)里的行位,
     * 0 = 最新。谓词/断序与 [pagingMessageRows] 同一条全序。
     */
    @Query(
        "SELECT COUNT(*) FROM messages " +
            MESSAGE_ANALYSIS_EXCLUSION_JOIN + " " +
            "WHERE messages.conversation_id = :conversationId " +
            "AND messages.message_status <> 3" +
            SPAM_EXCLUSION_PREDICATE + " " +
            "AND (messages.received_timestamp > :timestamp " +
            "OR (messages.received_timestamp = :timestamp AND messages._id > :messageRowId))",
    )
    suspend fun countNewerMessageRows(
        conversationId: Long,
        timestamp: Long,
        messageRowId: Long,
    ): Int

    /** 草稿的部件行(draft_parts_view 按 conversation_id 过滤;顺序不指定,与旧码一致)。 */
    @Query("SELECT * FROM draft_parts_view WHERE conversation_id = :conversationId")
    fun observeDraftPartRows(conversationId: Long): Flow<List<DraftPartsView>>

    /**
     * 会话消息的非文本部件行(S3a:气泡媒体展示)。剔除草稿(status=3,同消息流过滤
     * ConversationMessageData.java:770-772);逐行返回(不做聚合,uri 含 "|" 等字符,
     * group_concat 转义不安全),仓库层按 message_id 归组。
     */
    @Query(
        "SELECT parts.message_id AS messageId, parts.uri AS contentUri, " +
            "parts.content_type AS contentType FROM parts " +
            "INNER JOIN messages ON messages._id = parts.message_id " +
            "WHERE parts.conversation_id = :conversationId " +
            "AND parts.uri IS NOT NULL AND parts.content_type IS NOT NULL " +
            "AND messages.message_status <> 3",
    )
    fun observeAttachmentPartRows(conversationId: Long): Flow<List<AttachmentPartRow>>

    /**
     * 观察一个会话参与者的规范化目的地(U2 发送请求的收件人来源;与旧 UI 构造
     * recipients 串同源——conversation_participants JOIN participants,插入顺序即
     * 参与者建立顺序,与旧 BugleDatabaseOperations 的读取一致)。
     */
    @Query(
        "SELECT participants.normalized_destination AS normalizedDestination " +
            "FROM conversation_participants " +
            "INNER JOIN participants ON participants._id = conversation_participants.participant_id " +
            "WHERE conversation_participants.conversation_id = :conversationId",
    )
    fun observeParticipantDestinations(conversationId: String): Flow<List<String>>

    /**
     * 标题参与者行(U2 补齐:会话页顶栏名称;排除 self——sub_id >= 0 为自身参与者行)。
     */
    @Query(
        "SELECT participants.full_name AS fullName, " +
            "participants.display_destination AS displayDestination, " +
            "participants.normalized_destination AS normalizedDestination " +
            "FROM conversation_participants " +
            "INNER JOIN participants ON participants._id = conversation_participants.participant_id " +
            "WHERE conversation_participants.conversation_id = :conversationId " +
            "AND participants.sub_id < 0",
    )
    fun observeTitleParticipants(conversationId: String): Flow<List<TitleParticipantRow>>

    /**
     * 全部 SIM 自身参与者行(SIM 选择器数据源)。**不做会话内过滤**——旧选择器数据源是
     * PARTICIPANTS_URI + `sub_id <> -2` 的全局 self 查询(ConversationData.java:376-381),
     * 显示所有活动 SIM 供切换发送订阅;会话只绑一个 self,按会话过滤会让选择器永远只剩
     * 一卡。活动性过滤(旧 isActiveSubscription 语义)在仓库层经 ActiveSubscriptionsSource
     * 完成。**B1 设备反馈修复**(双卡机上按会话过滤导致选择器永不出现)。
     */
    @Query(
        "SELECT DISTINCT sub_id AS subId, subscription_name AS subscriptionName " +
            "FROM participants WHERE sub_id >= 0 ORDER BY sub_id ASC",
    )
    fun observeSelfParticipantRows(): Flow<List<SelfParticipantRow>>

    /**
     * 一个会话的非自身参与者全列(S7a P4 People & Options 面数据源;行模型 = participants
     * 表全列,头像/号码/拉黑态在列内)。语义锚:旧 PeopleAndOptionsData 的
     * PARTICIPANT_LOADER(PeopleAndOptionsData.java:83-89,
     * buildConversationParticipantsUri → participants JOIN conversation_participants)+
     * ConversationParticipantsData.getParticipantListExcludingSelf(:60-70,排除 self,
     * sub_id >= 0 为自身行,同 [observeTitleParticipants] 的判定)。无排序(旧投影无
     * ORDER BY,插入序即 JOIN 自然序)。
     */
    @Query(
        "SELECT participants.* FROM conversation_participants " +
            "INNER JOIN participants ON participants._id = conversation_participants.participant_id " +
            "WHERE conversation_participants.conversation_id = :conversationId " +
            "AND participants.sub_id < 0",
    )
    fun observeConversationParticipantRows(conversationId: String): Flow<List<ParticipantEntity>>

    /**
     * 一个会话的**自身参与者**全列(S7a.5 P-C 气泡卡号数据源):messages.self_id 是
     * participants 行外键,按会话取 self 行(sub_id >= 0 判定,同
     * [observeTitleParticipants] 的反向条件)后即可 selfId → subscription_name 解析
     * 每条消息所用的卡(旧 ConversationMessageView 的 sim_name 取数语义,
     * ConversationMessageView.java:429-450)。无排序(旧投影无 ORDER BY)。
     */
    @Query(
        "SELECT participants.* FROM conversation_participants " +
            "INNER JOIN participants ON participants._id = conversation_participants.participant_id " +
            "WHERE conversation_participants.conversation_id = :conversationId " +
            "AND participants.sub_id >= 0",
    )
    fun observeConversationSelfParticipantRows(conversationId: String): Flow<List<ParticipantEntity>>

    /**
     * 拉黑参与者全列(S7a P3 BlockedParticipants 面数据源)。语义锚:旧
     * BlockedParticipantsData 的 BLOCKED_PARTICIPANTS_LOADER——PARTICIPANTS_URI +
     * `blocked = 1`,**无 ORDER BY**(BlockedParticipantsData.java:63-66)。
     */
    @Query("SELECT * FROM participants WHERE blocked = 1")
    fun observeBlockedParticipantRows(): Flow<List<ParticipantEntity>>

    /**
     * 单会话的 conversation_list_view 行(S7a P4 People & Options 的归档/删除入口锚点)。
     * 语义锚:旧 PeopleAndOptionsData 的 CONVERSATION_OPTIONS_LOADER 读
     * buildConversationMetadataUri(conversationId) = CONVERSATIONS_URI/<id> = 同一视图行
     * (MessagingContentProvider.java:193-197);ConversationData.deleteConversation 的
     * cutoff 也取该行的 mTimestamp(ConversationData.java:624-632)。无行时发 null。
     */
    @Query("SELECT * FROM conversation_list_view WHERE _id = :conversationId")
    fun observeConversationOptionsRow(conversationId: String): Flow<ConversationListView?>

    /**
     * 设置 hub 的 self 行(S12:旧 DataStoreSettingsRepository 的 rawQuery 直读收口;
     * 投影/无 DISTINCT/`sub_id <> -2` 哨兵照旧 SettingsData.java:141-146,活动性过滤在
     * 调用方以系统订阅集完成)。
     */
    @Query(
        "SELECT sub_id AS subId, subscription_name AS subscriptionName, " +
            "display_destination AS displayDestination FROM participants " +
            "WHERE sub_id <> :otherThanSelfSubId",
    )
    suspend fun settingsSelfRows(otherThanSelfSubId: Int): List<SettingsHubSelfRow>
}

/**
 * [ConversationDao.observeAttachmentPartRows] 的行载体。
 */
data class AttachmentPartRow(
    val messageId: Long,
    val contentUri: String,
    val contentType: String,
)

/**
 * [ConversationDao.observeSelfParticipantRows] 的行载体(subscription_name 来自
 * ParticipantRefresh 写入的 SubscriptionInfo.displayName,可空)。
 */
data class SelfParticipantRow(
    val subId: Int,
    val subscriptionName: String?,
)

/**
 * [ConversationDao.observeTitleParticipants] 的行载体(标题名称解析的三级回退:
 * full_name → display_destination → normalized_destination,取自 ParticipantEntity 列)。
 */
data class TitleParticipantRow(
    val fullName: String?,
    val displayDestination: String?,
    val normalizedDestination: String?,
)

/**
 * [ConversationDao.observeMessageRows] 的行载体:messages 全列 + 聚合文本列。
 */
data class MessageRowWithTextParts(
    @Embedded val message: MessageEntity,
    /** 文本部件聚合(quote('|') 编码);无文本部件 = null。 */
    val partsTexts: String?,
)

/**
 * [ConversationDao.pagingMessageRows] 的行载体(S10/T10.2 分页流):messages 全列 +
 * 该消息的**全部**部件行(@Relation 页内 IN 二查)。不做 SQL 聚合——parts 的
 * uri 可含任意字符,group_concat 转义不安全(同 [ConversationDao.observeAttachmentPartRows]
 * KDoc 的既有结论);文本/附件分类在 MessageStreamMapper 按行判定。
 */
data class MessageRowWithParts(
    @Embedded val message: MessageEntity,
    @Relation(parentColumn = "_id", entityColumn = "message_id")
    val parts: List<PartEntity>,
)

/**
 * [ConversationDao.readMessageStreamOrderRows] 的行载体(U7-b 序事实;投影即全义,
 * receivedTimestamp 与 messages 列同可空,0L 哨兵在仓库映射层处理)。
 */
data class MessageStreamOrderRow(
    val messageId: Long,
    val receivedTimestamp: Long?,
)

/**
 * [ConversationDao.settingsSelfRows] 的行载体(S12 设置 hub;三列 = 旧 rawQuery 投影)。
 */
data class SettingsHubSelfRow(
    val subId: Int,
    val subscriptionName: String?,
    val displayDestination: String?,
)
