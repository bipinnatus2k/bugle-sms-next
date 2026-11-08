package dev.bipinnatus.messaging.core.data.dao

import androidx.paging.PagingSource
import androidx.room.Dao
import androidx.room.Query

/**
 * 复合搜索 DAO(U7):跨会话的消息检索(关键词 × 卡号)。
 *
 * **单查询收口**:一条 SQL 同时承载"有无关键词/有无卡号"的四种复合形态——[pattern]
 * 是仓库层组装好的 LIKE 模式(含通配转义);`filterBySubs` 是卡号维的哨兵
 * (0 = 不过滤,1 = `selfParticipants.sub_id IN (:subIds)`)。卡号维为空时仓库仍绑
 * 一个占位元素(Room 生成 `IN ()` 为非法 SQL,哨兵位把它顶掉——`0 = 0` 的 OR 短路
 * 语义与集合内容无关),集合本身恒非空。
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
 *  - 排序 `received_timestamp DESC, _id DESC`:键一是契约项,键二补全序(LIMIT/OFFSET
 *    分页依赖全序防同刻跨页重排;[ConversationDao.pagingMessageRows] 无此顾虑,
 *    其会话内复合索引自带会话维度)。
 *  - 无 GROUP BY/HAVING 于外层 SELECT(聚合都在 FROM 子查询里)——room-paging 的
 *    LIMIT/OFFSET 改写只作用于外层,分页窗口化可承载。
 */
@Dao
interface SearchDao {

    /**
     * 命中消息行的分页源。失效面 = messages/parts/participants/conversation_participants
     * 四表(收发/同步/参与者刷新落库即重放,无需手动刷新)。
     *
     * @param pattern       LIKE 模式(仓库层组装:`%关键词%`,通配已转义)。
     * @param filterBySubs  卡号维哨兵:0 = 不过滤;非 0 = 按 [subIds] 过滤。
     * @param subIds        卡号 subId 集(filterBySubs = 0 时为占位元素,不参谓词)。
     */
    @Query(
        "SELECT m._id AS messageId, " +
            "m.conversation_id AS conversationId, " +
            "titles.title AS conversationTitle, " +
            "texts.parts_texts AS partsTexts, " +
            "m.mms_subject AS subject, " +
            "m.received_timestamp AS receivedTimestamp, " +
            "selfParticipants.sub_id AS selfSubId " +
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
            "ORDER BY m.received_timestamp DESC, m._id DESC",
    )
    fun pagingSearchMessageRows(
        pattern: String,
        filterBySubs: Int,
        subIds: List<Int>,
    ): PagingSource<Int, MessageSearchRow>
}

/**
 * [SearchDao.pagingSearchMessageRows] 的行载体(投影列即 KDoc 契约;
 * 可空性与实体列一致:conversation_id/received_timestamp 在 messages 表本身可空,
 * 标题/文本聚合/主题/卡号视 LEFT JOIN 而可空)。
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
)
