package dev.bipinnatus.messaging.core.data

import androidx.paging.Pager
import androidx.paging.PagingConfig
import androidx.paging.PagingData
import androidx.paging.flatMap
import dev.bipinnatus.messaging.core.data.dao.SearchDao
import dev.bipinnatus.messaging.core.data.mapping.toMessageSearchResult
import dev.bipinnatus.messaging.core.domain.MessageContentKind
import dev.bipinnatus.messaging.core.domain.MessageReadState
import dev.bipinnatus.messaging.core.domain.MessageSearchDirection
import dev.bipinnatus.messaging.core.domain.MessageSearchQuery
import dev.bipinnatus.messaging.core.domain.MessageSearchResult
import dev.bipinnatus.messaging.core.domain.MessageSearchSort
import dev.bipinnatus.messaging.core.domain.MessageSenderKind
import dev.bipinnatus.messaging.core.domain.SearchRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map

/**
 * [SearchRepository] 的 Room 实现(U7 + 方向 B 六维扩展)。
 *
 * 行集/过滤/排序全在 [SearchDao.pagingSearchMessageRows] 的 SQL(契约见 DAO KDoc);
 * 本类只做实现细节:
 *  1. **LIKE 模式组装**:关键词 trim 首尾空白后,`\ % _` 三字符逐一转义
 *     (SQLite LIKE 的通配与转义符按字面落进模式),首尾再包 `%` 成子串匹配;
 *  2. **六维哨兵折算**:方向 → 模式码(0/1/2),时间范围 → 半开界哨兵
 *     (无界侧填 Long.MIN/MAX_VALUE,交叉区间恒空),类型/已读/来源多选 →
 *     各自位哨兵(1 = 该子集参与),排序 → 升序位(0/1);
 *  3. **空维快速路**:无任一可检维([MessageSearchQuery.hasAnyFacet] 为 false)
 *     = 按契约发空流(不触 SQL);
 *  4. **卡号哨兵位绑定**:subIds 为空时 `filterBySubs = 0` 且绑一个占位元素
 *     (Room 对空集合生成的 `IN ()` 是非法 SQL;卡号维关闸时占位元素不参谓词)。
 *
 * 分页窗口(pageSize 60 / 占位符关闭)与会话列表读面同档(行模型轻、首屏
 * initialLoadSize = 3×60 有余);不可入域行剔除与 T10.1 的 flatMap 空丢同语义。
 */
class RoomSearchRepository(private val dao: SearchDao) : SearchRepository {

    override fun searchMessagesPaged(
        query: MessageSearchQuery,
    ): Flow<PagingData<MessageSearchResult>> {
        if (!query.hasAnyFacet()) {
            // 契约项:无任一可检维 = 空流。与 observeMessagesPaged 的 id 不可解析
            // 快速路同形态(flowOf 空 PagingData)。
            return flowOf(PagingData.empty())
        }
        // SQLite 通配 → 字面量:\ 先行(倍写),再补 % 与 _(与 ESCAPE '\' 成对)。
        val keywords = query.keywords.trim()
        val pattern: String = "%" +
            keywords
                .replace("\\", "\\\\")
                .replace("%", "\\%")
                .replace("_", "\\_") +
            "%"
        val subIds = query.subIds
        val directionMode = when (query.direction) {
            MessageSearchDirection.ALL -> DIRECTION_ALL
            MessageSearchDirection.INCOMING -> DIRECTION_INCOMING
            MessageSearchDirection.OUTGOING -> DIRECTION_OUTGOING
        }
        val fromMillis = query.fromInclusiveMillis ?: Long.MIN_VALUE
        val untilMillis = query.untilExclusiveMillis ?: Long.MAX_VALUE
        return Pager(
            config = PagingConfig(pageSize = 60, enablePlaceholders = false),
            pagingSourceFactory = {
                dao.pagingSearchMessageRows(
                    pattern = pattern,
                    filterBySubs = if (subIds.isEmpty()) 0 else 1,
                    subIds = if (subIds.isEmpty()) {
                        listOf(UNFILTERED_SUB_ID_PLACEHOLDER)
                    } else {
                        subIds.toList()
                    },
                    directionMode = directionMode,
                    fromMillis = fromMillis,
                    untilMillis = untilMillis,
                    filterByText = if (MessageContentKind.TEXT in query.types) 1 else 0,
                    filterByAttachment =
                        if (MessageContentKind.HAS_ATTACHMENT in query.types) 1 else 0,
                    filterByUnread = if (MessageReadState.UNREAD in query.readStates) 1 else 0,
                    filterByRead = if (MessageReadState.READ in query.readStates) 1 else 0,
                    filterByContact = if (MessageSenderKind.CONTACT in query.senderKinds) 1 else 0,
                    filterByService = if (MessageSenderKind.SERVICE in query.senderKinds) 1 else 0,
                    ascending = if (query.sort == MessageSearchSort.OLDEST_FIRST) 1 else 0,
                )
            },
        ).flow.map { data ->
            // PagingData 元素非空(T : Any),mapNotNull 扩展不存在——flatMapConcat
            // 空丢弃行,与 List 版 mapNotNull 的 X1 剔除约定同语义(仓库 F 侧注释)。
            data.flatMap { row ->
                row.toMessageSearchResult()?.let { listOf(it) } ?: emptyList()
            }
        }
    }

    private companion object {
        /** 卡号维关闸(subIds 为空)时绑定的占位 subId(哨兵语义见类 KDoc)。 */
        const val UNFILTERED_SUB_ID_PLACEHOLDER: Int = -1

        /** 方向维模式码(与 SearchDao KDoc 的 directionMode 契约同值)。 */
        const val DIRECTION_ALL: Int = 0
        const val DIRECTION_INCOMING: Int = 1
        const val DIRECTION_OUTGOING: Int = 2
    }
}
