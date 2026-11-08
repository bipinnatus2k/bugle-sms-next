package dev.bipinnatus.messaging.feature.search

import androidx.paging.Pager
import androidx.paging.PagingConfig
import androidx.paging.PagingData
import androidx.paging.PagingSource
import androidx.paging.PagingState
import kotlinx.coroutines.flow.Flow

/** 静态列表分页源(U7 测试替身;conversationlist 同款 helper 的模块本地副本——
 *  test 辅助面不跨 module 依赖,复制不是耦合)。单页全量,支持 Refresh/Append 切片。 */
class StaticPagingSource<T : Any>(private val items: List<T>) : PagingSource<Int, T>() {
    override suspend fun load(params: LoadParams<Int>): LoadResult<Int, T> {
        val start = params.key ?: 0
        val end = (start + params.loadSize).coerceAtMost(items.size)
        return PagingSource.LoadResult.Page(
            data = items.subList(start, end),
            prevKey = if (start == 0) null else start,
            nextKey = if (end < items.size) end else null,
        )
    }

    override fun getRefreshKey(state: PagingState<Int, T>): Int? = null
}

/** 固定 List → PagingData 流(测试替身;每次收集新代际、新源,与生产 Pager 同构)。 */
fun <T : Any> staticPagedFlow(items: List<T>, pageSize: Int = 10): Flow<PagingData<T>> =
    Pager(PagingConfig(pageSize = pageSize, enablePlaceholders = false)) {
        StaticPagingSource(items)
    }.flow
