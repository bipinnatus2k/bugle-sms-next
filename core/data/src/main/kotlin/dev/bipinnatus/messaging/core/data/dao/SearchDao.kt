package dev.bipinnatus.messaging.core.data.dao

import androidx.paging.PagingSource
import androidx.room.Dao
import androidx.room.Query

/**
 * 复合搜索 DAO(U7 + 方向 B 重设计票:六维过滤):
 * 关键词 × 卡号 × 方向 × 时间窗 × 类型 × 已读 × 来源,各维 AND 复合。
 *
 * **单查询收口**:一条 SQL 同时承载各维的有无——仓库层把每维折成哨兵参数
 * (0 = 不过滤,非 0 = 按对应集合/边界过滤);每个 IN 集合恒绑非空占位
 * (Room 生成空 `IN ()` 为非法 SQL,哨兵位把它顶掉,`0 = 0` 的 OR 短路语义与
 * 集合内容无关)。时间窗用可空下/上界哨兵(Long.MIN/MAX_VALUE = 不过滤侧)。
 *
 * SQL 语义锚点(领域契约见 :core:domain SearchRepository):
 *  - 语料 = 文本部件三 MIME(text/plain、text/html、application/vnd.wap.xhtml+xml,
 *    与 [ConversationDao.observeMessageRows] 的部件判定与聚合表达式同源)+ 彩信
 *    `mms_subject`;纯附件消息不在语料内。
 *  - 子串匹配 `LIKE :pattern ESCAPE '\'`:SQLite LIKE 原生 ASCII 大小写折叠,非 ASCII
 *    按字面;`pattern` 由仓库层完成 `\ % _` 三字符的转义(用户输入不含 SQLite 通配)。
 *  - 命中谓词里附加 `COALESCE(sp.text, '') <> ''`:排除空文本部件行——关键词非空时
 *    该谓词冗余(空串不含任何非空子串),但卡号维单独生效(关键词空 + 卡号集)时,
 *    它拦掉"空文本部件把纯附件消息顶进结果"的伪命中。
 *  - 剔除草稿 `message_status <> 3`(ConversationMessageData.java:770-772 的同谓词);
 *    归档/拉黑不剔除(归档只是列表呈现位)。
 *  - 标题 = 非自身参与者名三级回退(`IFNULL(full_name, IFNULL(display_destination,
 *    normalized_destination))`)逗号连接,按会话预聚合(标题语义与
 *    [ConversationDao.observeTitleParticipants] + RoomConversationRepository
 *    .observeConversationTitle 的运行时解析一致;group_concat 无序,几乎全为 1:1
 *    会话,群多名的字典序可能与标题流不同——展示位差,不锁序)。
 *  - `selfParticipants.sub_id` = 卡号维(messages.self_id → participants,QueueDao
 *    .findSubIdForMessage 同链);LEFT JOIN 保留 self 未解析的行,卡号维非空时被
 *    IN 谓词剔除(契约项:按卡过滤不含未解析行)。
 *  - 方向维:`message_status >= 100` = 收件(INCOMING),其余 = 发件(OUTGOING),
 *    与 MessageState.isIncoming/isOutgoing 同判定;草稿已由上行剔除不在此列。
 *  - 时间维:`received_timestamp` 落在 [fromMillis, untilMillis) 半开窗内
 *    (下/上界哨兵关闸);区间非法(start > end)时两界交叉 = 恒空,契约面不抛错。
 *  - 类型维:含附件 = 存在非文本部件(EXISTS);纯文本 = 文本语料在且无非文本部件。
 *  - 已读维:`messages.read` 列(1 = 已读)。
 *  - 来源维:发送方参与者 `full_name` 非空 = CONTACT,否则 SERVICE(号码型);
 *    sender_id 未解析(LEFT JOIN 出 null 行)时来源谓词不命中——筛选面按
 *    「服务号」收口(无联系人名条目即号码型发送方,口径一致)。
 *  - 投影四列:status(方向派生源)/read/hasAttachment(非文本部件存在位)/
 *    senderFullName(来源派生源),由映射层折成领域位,不在 SQL 里组装领域枚举。
 *  - 排序:`received_timestamp` + `_id` 双键(二级键补全序,[PagingData] 的
 *    LIMIT/OFFSET 窗口依赖全序防同刻跨页重排);升序时两键同翻 ASC。
 *  - 无 GROUP BY/HAVING 于外层 SELECT(聚合都在 FROM 子查询里)——room-paging 的
 *    LIMIT/OFFSET 改写只作用于外层,分页窗口化可承载。
 */
@Dao
interface SearchDao {

    /**
     * 命中消息行的分页源。失效面 = messages/parts/participants/conversation_participants
     * 四表(收发/同步/参与者刷新落库即重放,无需手动刷新)。
     *
     * @param pattern        LIKE 模式(仓库层组装:`%关键词%`,通配已转义)。
     * @param filterBySubs   卡号维哨兵:0 = 不过滤;非 0 = 按 [subIds] 过滤。
     * @param subIds         卡号 subId 集(filterBySubs = 0 时为占位元素,不参谓词)。
     * @param directionMode  方向维哨兵:0 = 全部;1 = 收件(status ≥100);2 = 发件(status <100)。
     * @param fromMillis     时间窗下界(含;Long.MIN_VALUE = 不过滤下界)。
     * @param untilMillis    时间窗上界(不含;Long.MAX_VALUE = 不过滤上界)。
     * @param filterByText   类型维-文本位哨兵(1 = 命中须为纯文本)。
     * @param filterByAttachment 类型维-含附件位哨兵(1 = 命中须含非文本部件)。
     * @param filterByUnread 已读维-未读位哨兵(1 = read = 0)。
     * @param filterByRead   已读维-已读位哨兵(1 = read = 1)。
     * @param filterByContact 来源维-联系人位哨兵(1 = sender full_name 非空)。
     * @param filterByService 来源维-服务号位哨兵(1 = sender full_name 为空/未解析)。
     * @param ascending      排序方向(0 = 新→旧 DESC;1 = 旧→新 ASC)。
     */
    @Query(
        "SELECT m._id AS messageId, " +
            "m.conversation_id AS conversationId, " +
            "titles.title AS conversationTitle, " +
            "texts.parts_texts AS partsTexts, " +
            "m.mms_subject AS subject, " +
            "m.received_timestamp AS receivedTimestamp, " +
            "selfParticipants.sub_id AS selfSubId, " +
            "m.message_status AS status, " +
            "m.read AS isRead, " +
            "EXISTS ( " +
            "  SELECT 1 FROM parts ap " +
            "  WHERE ap.message_id = m._id " +
            "  AND ap.content_type NOT IN ('text/plain', 'text/html', 'application/vnd.wap.xhtml+xml') " +
            ") AS hasAttachment, " +
            "sender.full_name AS senderFullName " +
            "FROM messages m " +
            "LEFT JOIN ( " +
            "  SELECT message_id, group_concat(quote(ifnull(text, '')), '|') AS parts_texts " +
            "  FROM parts " +
            "  WHERE content_type IN ('text/plain', 'text/html', 'application/vnd.wap.xhtml+xml') " +
            "  GROUP BY message_id " +
            ") AS texts ON texts.message_id = m._id " +
            "LEFT JOIN ( " +
            "  SELECT cp.conversation_id AS conversation_id, " +
            "    group_concat(IFNULL(p.full_name, IFNULL(p.display_destination, " +
            "      p.normalized_destination)), ', ') AS title " +
            "  FROM conversation_participants cp " +
            "  INNER JOIN participants p ON p._id = cp.participant_id " +
            "  WHERE p.sub_id < 0 " +
            "  GROUP BY cp.conversation_id " +
            ") AS titles ON titles.conversation_id = m.conversation_id " +
            "LEFT JOIN participants selfParticipants ON selfParticipants._id = m.self_id " +
            "LEFT JOIN participants sender ON sender._id = m.sender_id " +
            "WHERE m.message_status <> 3 " +
            "AND ( " +
            "  EXISTS ( " +
            "    SELECT 1 FROM parts sp " +
            "    WHERE sp.message_id = m._id " +
            "    AND sp.content_type IN ('text/plain', 'text/html', 'application/vnd.wap.xhtml+xml') " +
            "    AND COALESCE(sp.text, '') <> '' " +
            "    AND sp.text LIKE :pattern ESCAPE '\\'" +
            "  ) " +
            "  OR m.mms_subject LIKE :pattern ESCAPE '\\'" +
            ") " +
            "AND (:filterBySubs = 0 OR selfParticipants.sub_id IN (:subIds)) " +
            "AND (:directionMode = 0 " +
            "  OR (:directionMode = 1 AND m.message_status >= 100) " +
            "  OR (:directionMode = 2 AND m.message_status < 100)) " +
            "AND (m.received_timestamp IS NULL OR " +
            "  (m.received_timestamp >= :fromMillis AND m.received_timestamp < :untilMillis)) " +
            // 多选维(类型/已读/来源)为并集语义:任一选中子集命中即保留,
            // 全不选(两哨兵恒 0)时整个谓词放行——逐位 AND 会在全选时自相矛盾。
            "AND ( " +
            "  EXISTS ( " +
            "    SELECT 1 FROM parts tp " +
            "    WHERE tp.message_id = m._id " +
            "    AND tp.content_type NOT IN ('text/plain', 'text/html', 'application/vnd.wap.xhtml+xml') " +
            "  ) = :filterByAttachment " +
            "  OR NOT EXISTS ( " +
            "    SELECT 1 FROM parts tp2 " +
            "    WHERE tp2.message_id = m._id " +
            "    AND tp2.content_type NOT IN ('text/plain', 'text/html', 'application/vnd.wap.xhtml+xml') " +
            "  ) = :filterByText " +
            "  OR (:filterByText = 0 AND :filterByAttachment = 0) " +
            ") " +
            "AND ( " +
            "  (:filterByUnread = 1 AND COALESCE(m.read, 0) = 0) " +
            "  OR (:filterByRead = 1 AND COALESCE(m.read, 0) = 1) " +
            "  OR (:filterByUnread = 0 AND :filterByRead = 0) " +
            ") " +
            "AND ( " +
            "  (:filterByContact = 1 AND sender.full_name IS NOT NULL AND sender.full_name <> '') " +
            "  OR (:filterByService = 1 AND (sender.full_name IS NULL OR sender.full_name = '')) " +
            "  OR (:filterByContact = 0 AND :filterByService = 0) " +
            ") " +
            "ORDER BY " +
            "CASE WHEN :ascending = 1 THEN m.received_timestamp END ASC, " +
            "CASE WHEN :ascending = 0 THEN m.received_timestamp END DESC, " +
            "CASE WHEN :ascending = 1 THEN m._id END ASC, " +
            "CASE WHEN :ascending = 0 THEN m._id END DESC",
    )
    fun pagingSearchMessageRows(
        pattern: String,
        filterBySubs: Int,
        subIds: List<Int>,
        directionMode: Int = 0,
        fromMillis: Long = Long.MIN_VALUE,
        untilMillis: Long = Long.MAX_VALUE,
        filterByText: Int = 0,
        filterByAttachment: Int = 0,
        filterByUnread: Int = 0,
        filterByRead: Int = 0,
        filterByContact: Int = 0,
        filterByService: Int = 0,
        ascending: Int = 0,
    ): PagingSource<Int, MessageSearchRow>
}

/**
 * [SearchDao.pagingSearchMessageRows] 的行载体(投影列即 KDoc 契约;
 * 可空性与实体列一致:conversation_id/received_timestamp 在 messages 表本身可空,
 * 标题/文本聚合/主题/卡号视 LEFT JOIN 而可空;方向/已读/附件/来源四投影列为
 * 方向 B 重设计票新增,旧调用点(logging 式直读)不依赖)。
 */
data class MessageSearchRow(
    val messageId: Long,
    val conversationId: Long?,
    /** 非自身参与者名的三级回退聚合;会话无参与者(理论态)= null。 */
    val conversationTitle: String?,
    /** 文本部件聚合(quote('|') 编码,同 MessageRowWithTextParts.partsTexts);无文本部件 = null。 */
    val partsTexts: String?,
    /** 彩信主题;双语料全无 = null。 */
    val subject: String?,
    val receivedTimestamp: Long?,
    /** 处理本消息的 SIM(sub_id);self_id 未解析 = null。 */
    val selfSubId: Int?,
    /** 旧 `message_status` 数值(方向派生源);列可空。 */
    val status: Int? = null,
    /** `messages.read` 列(1 = 已读);列可空,映射层按 1 判真。 */
    val isRead: Int? = null,
    /** 是否存在非文本部件(EXISTS 投影);默认 false 保旧构造点。 */
    val hasAttachment: Boolean = false,
    /** 发送方参与者全名(来源派生源);非空 = 联系人,null/空 = 服务号。 */
    val senderFullName: String? = null,
)
