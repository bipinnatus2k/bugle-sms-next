package dev.bipinnatus.messaging.core.data

import androidx.paging.Pager
import androidx.paging.PagingConfig
import androidx.paging.PagingData
import androidx.paging.flatMap
import dev.bipinnatus.messaging.core.data.dao.SearchDao
import dev.bipinnatus.messaging.core.data.mapping.toMessageSearchResult
import dev.bipinnatus.messaging.core.domain.MessageSearchQuery
import dev.bipinnatus.messaging.core.domain.MessageSearchResult
import dev.bipinnatus.messaging.core.domain.SearchRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map

/**
 * [SearchRepository] 的 Room 实现(U7)。
 *
 * 行集/过滤/排序全在 [SearchDao.pagingSearchMessageRows] 的 SQL(契约见 DAO KDoc);
 * 本类只做三件实现细节:
 *  1. **LIKE 模式组装**:关键词 trim 首尾空白后,`\ % _` 三字符逐一转义
 *     (SQLite LIKE 的通配与转义符按字面落进模式),首尾再包 `%` 成子串匹配;
 *  2. **空维快速路**:两维全空(无 keywords 且无 subIds)= 无可检维,按契约发
 *     空流(不触 SQL);
 *  3. **卡号哨兵位绑定**:subIds 为空时 `filterBySubs = 0` 且绑一个占位元素
 *     (Room 对空集合生成的 `IN ()` 是非法 SQL;卡号维关闸时占位元素不参谓词)。
 *
 * 分页窗口(pageSize 60 / 占位符关闭)与会话列表读面同档(行模型轻、首屏
 * initialLoadSize = 3×60 有余);不可入域行剔除与 T10.1 的 flatMap 空丢同语义。
 */
class RoomSearchRepository(private val dao: SearchDao) : SearchRepository {

    override fun searchMessagesPaged(
        query: MessageSearchQuery,
    ): Flow<PagingData<MessageSearchResult>> {
        val keywords = query.keywords.trim()
        val subIds = query.subIds
        if (keywords.isEmpty() && subIds.isEmpty()) {
            // 契约项:两维全空 = 无可检维。与 observeMessagesPaged 的 id 不可解析
            // 快速路同形态(flowOf 空 PagingData)。
            return flowOf(PagingData.empty())
        }
        // SQLite 通配 → 字面量:\ 先行(倍写),再补 % 与 _(与 ESCAPE '\' 成对)。
        val pattern: String = "%" +
            keywords
                .replace("\\", "\\\\")
                .replace("%", "\\%")
                .replace("_", "\\_") +
            "%"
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
    }
}
